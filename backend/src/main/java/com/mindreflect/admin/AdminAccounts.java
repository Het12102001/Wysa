package com.mindreflect.admin;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.mindreflect.web.ApiRequestException;
import com.mindreflect.users.AdminContinuity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AdminAccounts {
    enum Status { ALL, ACTIVE, SUSPENDED }
    enum Reason { SECURITY, USER_REQUEST, POLICY, ACCOUNT_RESTORED, OTHER }
    enum Outcome { CHANGED, UNCHANGED, SELF_PROTECTED, LAST_ADMIN, NOT_FOUND, ACTOR_UNAVAILABLE }

    record Account(UUID id, String name, String email, Instant createdAt, String status, String role) { }
    record Page(List<Account> items, int page, boolean hasNext) { }
    record Change(Outcome outcome, Account account) { }
    record Entry(UUID id, UUID actorId, UUID targetId, String action, Reason reason, Outcome outcome, Instant occurredAt) { }
    record AuditPage(List<Entry> items, int page, boolean hasNext) { }

    private final JdbcClient jdbc;
    private final AdminContinuity continuity;

    AdminAccounts(JdbcClient jdbc, AdminContinuity continuity) {
        this.jdbc = jdbc;
        this.continuity = continuity;
    }

    Page list(String search, Status status, int page, int size) {
        pagination(page, size);
        String term = search.strip();
        if (term.length() > 120) throw invalid("Search can contain up to 120 characters.");
        var list = jdbc.sql("""
                SELECT id,name,email,created_at,is_active,role FROM users
                WHERE (:status='ALL' OR is_active=(:status='ACTIVE'))
                  AND (:term='' OR strpos(lower(name),lower(:term))>0 OR strpos(lower(email),lower(:term))>0
                       OR id::text=:term)
                ORDER BY created_at DESC,id DESC LIMIT :limit OFFSET :offset
                """).param("status", status.name()).param("term", term).param("limit", size+1).param("offset", page*size)
                .query(AdminAccounts::account).list();
        return new Page(list.subList(0, Math.min(size,list.size())), page, list.size()>size);
    }

    Account detail(UUID id) {
        return account(id,false).orElseThrow(AdminAccounts::missing);
    }

    @Transactional
    Change change(UUID actor, UUID target, boolean active, Reason reason) {
        continuity.lock();
        var admin = account(actor,true).orElse(null);
        var current = actor.equals(target) ? admin : account(target,true).orElse(null);
        Outcome outcome;
        if (admin == null || !admin.status().equals("ACTIVE") || !admin.role().equals("ADMIN")) {
            outcome = Outcome.ACTOR_UNAVAILABLE;
        } else if (current == null) {
            outcome = Outcome.NOT_FOUND;
        } else if (!active && actor.equals(target)) {
            outcome = Outcome.SELF_PROTECTED;
        } else if (current.status().equals(active ? "ACTIVE" : "SUSPENDED")) {
            outcome = Outcome.UNCHANGED;
        } else if (!active && current.role().equals("ADMIN") && continuity.lastActive()) {
            outcome = Outcome.LAST_ADMIN;
        } else {
            jdbc.sql("""
                    UPDATE users SET is_active=:active,
                        sessions_invalid_before=CASE WHEN :active THEN sessions_invalid_before
                            ELSE date_trunc('second',statement_timestamp())+interval '1 second' END
                    WHERE id=:id
                    """).param("id", target).param("active",active).update();
            if (!active) jdbc.sql("""
                    UPDATE refresh_tokens SET revoked_at=GREATEST(created_at,statement_timestamp()) WHERE user_id=:id AND revoked_at IS NULL
                    """).param("id",target).update();
            current = account(target,false).orElseThrow();
            outcome = Outcome.CHANGED;
        }
        jdbc.sql("""
                INSERT INTO admin_audit (actor_id,target_id,action,reason,outcome)
                VALUES (:actor,:target,:action,:reason,:outcome)
                """).param("actor",admin==null? null:actor).param("target",current==null? null:target)
                .param("action",active?"REACTIVATE":"SUSPEND").param("reason",reason.name()).param("outcome",outcome.name()).update();
        return new Change(outcome,current);
    }

    AuditPage audit(int page, int size) {
        pagination(page,size);
        var list = jdbc.sql("""
                SELECT id,actor_id,target_id,action,reason,outcome,occurred_at FROM admin_audit
                WHERE occurred_at >= statement_timestamp()-interval '365 days'
                ORDER BY occurred_at DESC,id DESC LIMIT :limit OFFSET :offset
                """).param("limit",size+1).param("offset",page*size).query((row,index)->new Entry(
                row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getObject(3,UUID.class),row.getString(4),
                Reason.valueOf(row.getString(5)),Outcome.valueOf(row.getString(6)),row.getObject(7,OffsetDateTime.class).toInstant())).list();
        return new AuditPage(list.subList(0,Math.min(size,list.size())),page,list.size()>size);
    }

    private static Account account(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Account(row.getObject(1,UUID.class),row.getString(2),row.getString(3),row.getObject(4,OffsetDateTime.class)
                .withOffsetSameInstant(ZoneOffset.UTC).toInstant(),row.getBoolean(5)?"ACTIVE":"SUSPENDED",row.getString(6));
    }

    private java.util.Optional<Account> account(UUID id, boolean lock) {
        return jdbc.sql("SELECT id,name,email,created_at,is_active,role FROM users WHERE id=:id"+(lock?" FOR UPDATE":""))
                .param("id",id).query(AdminAccounts::account).optional();
    }

    private static void pagination(int page, int size) {
        if (page<0 || page>250 || size<1 || size>50) throw invalid("Choose a valid page and a page size between 1 and 50.");
    }

    static ApiRequestException invalid(String message) { return new ApiRequestException(400,"INVALID_ADMIN_QUERY",message); }
    static ApiRequestException missing() { return new ApiRequestException(404,"ADMIN_ACCOUNT_NOT_FOUND","Account not found."); }
}
