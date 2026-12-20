package com.mindreflect.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import com.mindreflect.chat.ChatProperties;
import com.mindreflect.notifications.NotificationEmailProvider;
import com.mindreflect.reports.ReportCapacity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class AdminHealth {
    enum State { HEALTHY, DEGRADED, UNAVAILABLE, NOT_CONFIGURED, UNKNOWN }
    record Check(String component,State state,String detail) { }
    record Failure(String feature,String category,long count) { }
    record Snapshot(Instant checkedAt,List<Check> checks,List<Failure> failures) { }

    private final JdbcClient jdbc;
    private final ChatProperties chat;
    private final NotificationEmailProvider email;
    private final ReportCapacity reports;
    private final Clock clock;
    private final boolean schedulerEnabled;
    private final Duration schedulerInterval;

    AdminHealth(JdbcClient jdbc, ChatProperties chat, NotificationEmailProvider email, ReportCapacity reports, Clock clock,
            @Value("${app.notifications.scheduler-enabled:true}") boolean schedulerEnabled,
            @Value("${app.notifications.scan-interval:PT1M}") Duration schedulerInterval) {
        this.jdbc = jdbc;
        this.chat = chat;
        this.email = email;
        this.reports = reports;
        this.clock = clock;
        this.schedulerEnabled = schedulerEnabled;
        this.schedulerInterval = schedulerInterval;
    }

    Snapshot read() {
        var now=clock.instant();
        var checks=new ArrayList<Check>();
        checks.add(new Check("Spring Boot",State.HEALTHY,"The authenticated API is responding."));
        boolean db=reachable();
        checks.add(new Check("PostgreSQL",db?State.HEALTHY:State.UNAVAILABLE,db?"A bounded connectivity query succeeded.":"A connectivity query failed."));
        boolean groq=chat.apiKey()!=null&&!chat.apiKey().isBlank();
        checks.add(provider("Groq",groq,db,"AI", "SUCCESS",now));
        checks.add(provider(email.mockMode()?"Email provider · local mock":"Email provider",email.configured(),db,"NOTIFICATION","ACCEPTED",now));
        checks.add(scheduler(db,now));
        List<Failure> failures=db?failures(now):List.of();
        boolean failedReport = failures.stream().anyMatch(failure -> failure.category().equals("PERSISTENCE_ERROR"));
        checks.add(!reports.available() ? new Check("Report generation worker",State.UNAVAILABLE,"The local worker has stopped.")
                : failedReport ? new Check("Report generation worker",State.DEGRADED,"Recent report persistence errors were recorded.")
                : new Check("Report generation worker",State.HEALTHY,"The local worker is accepting jobs."));
        return new Snapshot(now,checks,failures);
    }

    private boolean reachable() {
        try { return jdbc.sql("SELECT 1").query(Integer.class).single()==1; }
        catch (RuntimeException unavailable) { return false; }
    }

    private Check provider(String label, boolean configured, boolean database, String kind, String success, Instant now) {
        if (!configured) return new Check(label,State.NOT_CONFIGURED,"Delivery is disabled or unconfigured.");
        if (!database) return new Check(label,State.UNKNOWN,"Recent processing evidence is unavailable.");
        return jdbc.sql("""
                SELECT outcome FROM analytics_operations WHERE kind=:kind AND occurred_at>=:since
                    AND event IN ('REQUEST','RETRY','EMAIL_ACCEPTED','EMAIL_FAILED')
                ORDER BY occurred_at DESC,id DESC LIMIT 1
                """).param("kind",kind).param("since",now.minus(Duration.ofHours(24)).atOffset(ZoneOffset.UTC))
                .query(String.class).optional().map(outcome->outcome.equals(success)
                        ? new Check(label,State.HEALTHY,"The most recent recorded attempt in the last 24 hours succeeded.")
                        : new Check(label,State.DEGRADED,"The most recent recorded attempt in the last 24 hours had a failure."))
                .orElse(new Check(label,State.UNKNOWN,"Configured. No recent attempt was recorded."));
    }

    private Check scheduler(boolean database,Instant now) {
        if (!schedulerEnabled) return new Check("Notification scheduler",State.NOT_CONFIGURED,"Scheduled scanning is disabled.");
        if (!database) return new Check("Notification scheduler",State.UNKNOWN,"Heartbeat history is unavailable.");
        return jdbc.sql("SELECT occurred_at,outcome FROM analytics_operations WHERE kind='HEARTBEAT' AND scope='NOTIFICATIONS'")
                .query((row,index)->{
                    Instant last=row.getObject(1,OffsetDateTime.class).toInstant();
                    boolean fresh=last.plus(schedulerInterval.multipliedBy(3).plusMinutes(3)).isAfter(now);
                    return fresh&&row.getString(2).equals("SUCCESS")
                            ?new Check("Notification scheduler",State.HEALTHY,"A recent scheduler scan completed.")
                            :new Check("Notification scheduler",State.DEGRADED,"The last scan is stale or reported an error.");
                }).optional().orElse(new Check("Notification scheduler",State.UNKNOWN,"Waiting for the first recorded scan."));
    }

    private List<Failure> failures(Instant now) {
        return jdbc.sql("""
                SELECT scope,outcome,count(*) n FROM analytics_operations
                WHERE occurred_at>=:since AND (
                    kind='AI' AND event IN ('REQUEST','RETRY') AND outcome<>'SUCCESS' OR
                    kind='REPORT' AND event IN ('FAILED','REJECTED') OR
                    kind='NOTIFICATION' AND event='EMAIL_FAILED'
                ) GROUP BY scope,outcome ORDER BY n DESC,scope,outcome LIMIT 12
                """).param("since",now.minus(Duration.ofHours(24)).atOffset(ZoneOffset.UTC))
                .query((row,index)->new Failure(row.getString(1),row.getString(2),row.getLong(3))).list();
    }
}
