package com.mindreflect.notifications;

import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mindreflect.notifications.NotificationSchedule.Period;
import com.mindreflect.notifications.NotificationSchedule.Settings;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class NotificationRepository {
    private final JdbcClient jdbc;
    private final EntityManager entities;

    NotificationRepository(JdbcClient jdbc, EntityManager entities) {
        this.jdbc = jdbc;
        this.entities = entities;
    }

    List<UUID> dueOwners(Instant now, int limit) {
        return jdbc.sql("""
                SELECT p.user_id FROM user_preferences p JOIN users u ON u.id = p.user_id
                WHERE (p.weekly_report_enabled OR p.monthly_report_enabled) AND (p.notifications_enabled OR p.email_reminders)
                  AND u.is_active AND p.next_reminder_check_at <= :now
                ORDER BY p.next_reminder_check_at, p.user_id LIMIT :limit
                """).param("now", time(now)).param("limit", limit).query(UUID.class).list();
    }

    boolean tryLock(UUID owner) {
        return jdbc.sql("SELECT id FROM users WHERE id = :owner AND is_active FOR UPDATE SKIP LOCKED")
                .param("owner", owner).query(UUID.class).optional().isPresent();
    }

    boolean due(UUID owner, Instant now) {
        return jdbc.sql("SELECT next_reminder_check_at <= :now FROM user_preferences WHERE user_id = :owner")
                .param("now", time(now)).param("owner", owner).query(Boolean.class).optional().orElse(false);
    }

    void next(UUID owner, Instant next) {
        jdbc.sql("UPDATE user_preferences SET next_reminder_check_at = :next WHERE user_id = :owner")
                .param("next", time(next)).param("owner", owner).update();
    }

    Optional<Settings> settings(UUID owner) {
        return jdbc.sql("""
                SELECT p.timezone, p.weekly_report_enabled, p.monthly_report_enabled, p.notifications_enabled,
                       p.email_reminders, p.reminder_time, p.quiet_start, p.quiet_end, u.email_verified_at IS NOT NULL AS verified
                FROM user_preferences p JOIN users u ON u.id = p.user_id WHERE u.id = :owner AND u.is_active
                """).param("owner", owner).query((row, index) -> new Settings(row.getString("timezone"),
                row.getBoolean("weekly_report_enabled"), row.getBoolean("monthly_report_enabled"),
                row.getBoolean("notifications_enabled"), row.getBoolean("email_reminders"),
                row.getObject("reminder_time", LocalTime.class), row.getObject("quiet_start", LocalTime.class),
                row.getObject("quiet_end", LocalTime.class), row.getBoolean("verified"))).optional();
    }

    void updateSettings(UUID owner, NotificationPreferences.Change request, boolean email) {
        jdbc.sql("""
                UPDATE user_preferences SET weekly_report_enabled=:weekly, monthly_report_enabled=:monthly,
                    notifications_enabled=:inApp, email_reminders=:email, reminder_time=:delivery,
                    quiet_start=:quietStart, quiet_end=:quietEnd WHERE user_id=:owner
                """).param("weekly", request.weekly()).param("monthly", request.monthly()).param("inApp", request.inApp())
                .param("email", email).param("delivery", request.deliveryTime()).param("quietStart", request.quietStart())
                .param("quietEnd", request.quietEnd()).param("owner", owner).update();
    }

    boolean insert(UUID owner, UUID id, Period period, Instant now, boolean inApp, UUID group, boolean leader) {
        return jdbc.sql("""
                INSERT INTO notifications (id, user_id, type, title, message, period_start, period_end, created_at,
                                           in_app, email_group_id, email_state, email_due_at)
                VALUES (:id, :owner, :type, :title, :message, :start, :end, :now, :inApp, :group, :state, :due)
                ON CONFLICT (user_id, type, period_start) WHERE period_start IS NOT NULL DO NOTHING
                """).param("id", id).param("owner", owner).param("type", period.cadence().name() + "_REPORT_AVAILABLE")
                .param("title", Notification.title(period.cadence())).param("message", Notification.message(period.cadence()))
                .param("start", period.start()).param("end", period.end()).param("now", time(now)).param("inApp", inApp)
                .param("group", group).param("state", leader ? "PENDING" : "NONE")
                .param("due", leader ? time(now) : null).update() == 1;
    }

    boolean exists(UUID owner, Period period) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM notifications WHERE user_id=:owner AND type=:type AND period_start=:start)
                """).param("owner", owner).param("type", period.cadence().name() + "_REPORT_AVAILABLE")
                .param("start", period.start()).query(Boolean.class).single();
    }

    List<Notification> recent(UUID owner, Instant cutoff) {
        return entities.createQuery("""
                select n from Notification n where n.owner = :owner and n.inApp and n.start is not null and n.created >= :cutoff
                order by n.created desc, n.id desc
                """, Notification.class).setParameter("owner", owner).setParameter("cutoff", cutoff).getResultList();
    }

    Optional<Notification> owned(UUID owner, UUID id, Instant cutoff) {
        return entities.createQuery("""
                select n from Notification n where n.id = :id and n.owner = :owner and n.start is not null and n.created >= :cutoff
                """, Notification.class).setParameter("id", id).setParameter("owner", owner).setParameter("cutoff", cutoff)
                .getResultStream().findFirst();
    }

    Optional<UUID> markRead(UUID owner, UUID id, Instant now) {
        return jdbc.sql("""
                UPDATE notifications SET read_at=:now, is_read=TRUE
                WHERE user_id=:owner AND id=:id AND read_at IS NULL RETURNING id
                """).param("owner", owner).param("id", id).param("now", time(now)).query(UUID.class).optional();
    }

    boolean click(UUID owner, UUID id, Instant now, boolean email) {
        String column = email ? "email_clicked_at" : "clicked_at";
        return jdbc.sql("UPDATE notifications SET " + column + "=:now WHERE user_id=:owner AND id=:id AND " + column + " IS NULL")
                .param("now", time(now)).param("owner", owner).param("id", id).update() == 1;
    }

    boolean attribute(UUID owner, UUID id, Instant now, String channel) {
        return jdbc.sql("UPDATE notifications SET attributed_at=:now, attributed_channel=:channel WHERE user_id=:owner AND id=:id AND attributed_at IS NULL")
                .param("channel", channel)
                .param("now", time(now)).param("owner", owner).param("id", id).update() == 1;
    }

    List<EmailCandidate> dueEmail(Instant now, int limit) {
        return jdbc.sql("""
                SELECT user_id, id FROM notifications WHERE email_due_at <= :now ORDER BY email_due_at, id LIMIT :limit
                """).param("now", time(now)).param("limit", limit)
                .query((row, index) -> new EmailCandidate(row.getObject(1, UUID.class), row.getObject(2, UUID.class))).list();
    }

    List<Notification> emailMembers(UUID owner, UUID group) {
        return entities.createQuery("""
                select n from Notification n where n.owner = :owner and n.emailGroup = :group order by n.type
                """, Notification.class).setParameter("owner", owner).setParameter("group", group).getResultList();
    }

    boolean emailDue(UUID id, Instant now) {
        return jdbc.sql("SELECT email_due_at <= :now FROM notifications WHERE id=:id AND email_due_at IS NOT NULL")
                .param("now", time(now)).param("id", id).query(Boolean.class).optional().orElse(false);
    }

    String address(UUID owner) {
        return jdbc.sql("SELECT email FROM users WHERE id=:owner AND is_active AND email_verified_at IS NOT NULL")
                .param("owner", owner).query(String.class).single();
    }

    UUID claimEmail(UUID id, Instant leaseEnd, boolean uncertain) {
        UUID token = UUID.randomUUID();
        jdbc.sql("""
                UPDATE notifications SET email_state='PROCESSING', email_attempts=email_attempts+1,
                    email_lease=:token, email_due_at=:due, email_uncertain=:uncertain WHERE id=:id
                """).param("id", id).param("token", token).param("due", time(leaseEnd)).param("uncertain", uncertain).update();
        return token;
    }

    void updateEmail(UUID id, String state, Instant next, boolean uncertain) {
        jdbc.sql("""
                UPDATE notifications SET email_state=:state, email_due_at=:next, email_lease=NULL, email_uncertain=:uncertain WHERE id=:id
                """).param("id", id).param("state", state).param("next", time(next)).param("uncertain", uncertain).update();
    }

    boolean finishEmail(UUID id, UUID token, String state, Instant next, boolean uncertain) {
        return jdbc.sql("""
                UPDATE notifications SET email_state=:state, email_due_at=:next, email_lease=NULL, email_uncertain=:uncertain
                WHERE id=:id AND email_state='PROCESSING' AND email_lease=:token
                """).param("id", id).param("token", token).param("state", state).param("next", time(next))
                .param("uncertain", uncertain).update() == 1;
    }

    boolean holdsEmail(UUID id, UUID token, Instant now) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM notifications WHERE id=:id AND email_state='PROCESSING'
                    AND email_lease=:token AND email_due_at > :now)
                """).param("id", id).param("token", token).param("now", time(now)).query(Boolean.class).single();
    }

    void purge(Instant cutoff) {
        jdbc.sql("""
                DELETE FROM notifications WHERE id IN (
                    SELECT id FROM notifications WHERE period_start IS NOT NULL AND created_at < :cutoff
                    ORDER BY created_at, id LIMIT 200 FOR UPDATE SKIP LOCKED
                )
                """).param("cutoff", time(cutoff)).update();
    }

    private static OffsetDateTime time(Instant value) { return value == null ? null : value.atOffset(ZoneOffset.UTC); }

    record EmailCandidate(UUID owner, UUID id) { }
}
