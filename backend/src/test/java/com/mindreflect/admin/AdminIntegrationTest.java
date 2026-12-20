package com.mindreflect.admin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.analytics.OperationalAnalytics;
import com.mindreflect.analytics.ProductAnalytics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles({"dev","auth-test"})
@Import(AdminIntegrationTest.TestTime.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, useMainMethod=SpringBootTest.UseMainMethod.ALWAYS)
class AdminIntegrationTest {
    private static final String ROOT="/api/v1/admin";
    private static final String WINDOW="?start=2026-11-01&end=2027-01-01";
    private static final String PASSWORD="SyntheticAdminTest@123";
    @Container @ServiceConnection static final PostgreSQLContainer POSTGRES=new PostgreSQLContainer("postgres:17");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired ProductAnalytics activity;
    @Autowired OperationalAnalytics operations;
    @LocalServerPort int port;
    private final HttpClient http=HttpClient.newHttpClient();
    private String hash;

    @BeforeAll void setup() { hash=passwords.encode(PASSWORD); }

    @BeforeEach void emptyDatabase() {
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM admin_audit");
        jdbc.update("DELETE FROM analytics_operations WHERE kind<>'BASELINE'");
        jdbc.update("UPDATE analytics_operations SET occurred_at=TIMESTAMPTZ '2026-09-01T00:00:00Z' WHERE kind='BASELINE'");
    }

    @Test
    void restrictsAllAdminEndpointsAndSelfAssignmentAndDoesNotExposeWellnessDetails() throws Exception {
        var person=account("USER","Synthetic Reader");
        var admin=account("ADMIN","Synthetic Admin");
        for (var path:List.of("/overview","/users","/users/"+person.id,"/audit-history","/system-health","/analytics/engagement")) {
            call("GET",ROOT+path,null,null,401);
            call("GET",ROOT+path,person.token,null,403);
        }
        call("PATCH",ROOT+"/users/"+person.id+"/status",person.token,Map.of("active",false,"reason","SECURITY"),403);
        call("GET",ROOT+"/users/"+person.id+"/conversations",admin.token,null,404);
        var details=call("GET",ROOT+"/users/"+person.id,admin.token,null,200);
        assertThat(details.propertyNames()).containsExactlyInAnyOrder("id","name","email","createdAt","status","role");
        String email=UUID.randomUUID()+"@example.test";
        var result=request("POST","/api/v1/auth/register",null,Map.of("name","Synthetic New","email",email,"password",PASSWORD,"role","ADMIN"));
        assertThat(result.statusCode()).isIn(201,400);
        if (result.statusCode()==201) assertThat(jdbc.queryForObject("SELECT role FROM users WHERE email=?",String.class,email)).isEqualTo("USER");
    }

    @Test
    void searchesAccountsAndValidatesPaginationAndRanges() throws Exception {
        var admin=account("ADMIN","Synthetic Admin");
        account("USER","Synthetic One");
        account("USER","Synthetic Two");
        var results=call("GET",ROOT+"/users?search=Synthetic&size=1",admin.token,null,200);
        assertThat(results.path("items").size()).isEqualTo(1);
        assertThat(results.path("hasNext").asBoolean()).isTrue();
        assertThat(call("GET",ROOT+"/users?status=SUSPENDED",admin.token,null,200).path("items").isEmpty()).isTrue();
        call("GET",ROOT+"/users?size=100",admin.token,null,400);
        call("GET",ROOT+"/overview?start=2026-12-01",admin.token,null,400);
        call("GET",ROOT+"/overview?start=2026-01-01&end=2027-01-01",admin.token,null,400);
        call("GET",ROOT+"/overview?start=2026-12-01&end=2027-01-02",admin.token,null,400);
    }

    @Test
    void suspendsRevokesReactivatesAndAuditsWithoutRevivingOldTokens() throws Exception {
        var admin=account("ADMIN","Actor");
        var target=account("USER","Target");
        call("PATCH",ROOT+"/users/"+admin.id+"/status",admin.token,Map.of("active",false,"reason","SECURITY"),409);
        call("DELETE","/api/v1/users/me",admin.token,Map.of("password",PASSWORD,"confirmation","DELETE"),409);
        call("PATCH",ROOT+"/users/"+target.id+"/status",admin.token,Map.of("active",false),400);
        var suspended=call("PATCH",ROOT+"/users/"+target.id+"/status",admin.token,Map.of("active",false,"reason","SECURITY"),200);
        assertThat(suspended.path("status").asString()).isEqualTo("SUSPENDED");
        call("GET","/api/v1/users/me",target.token,null,401);
        call("POST","/api/v1/auth/login",null,Map.of("email",target.email,"password",PASSWORD),401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id=? AND revoked_at IS NULL",Long.class,target.id)).isZero();
        call("PATCH",ROOT+"/users/"+target.id+"/status",admin.token,Map.of("active",true,"reason","ACCOUNT_RESTORED"),200);
        call("GET","/api/v1/users/me",target.token,null,401);
        Thread.sleep(1100);
        var newSession=call("POST","/api/v1/auth/login",null,Map.of("email",target.email,"password",PASSWORD),200);
        call("GET","/api/v1/users/me",newSession.path("accessToken").asString(),null,200);
        var records=call("GET",ROOT+"/audit-history",admin.token,null,200).path("items");
        assertThat(records.size()).isEqualTo(3);
        assertThat(records.get(0).path("action").asString()).isEqualTo("REACTIVATE");
        assertThat(records.get(2).path("outcome").asString()).isEqualTo("SELF_PROTECTED");
        jdbc.update("DELETE FROM users WHERE id=?",target.id);
        assertThat(call("GET",ROOT+"/audit-history",admin.token,null,200).path("items").get(0).path("targetId").isNull()).isTrue();
    }

    @Test
    void measuresActivationRollingActionsRetentionAndSuppressesIncompleteAndSmallCohorts() throws Exception {
        var admin=account("ADMIN","Actor");
        var group=cohort(12);
        for (int i=0;i<6;i++) {
            for (String day:List.of("2026-11-03","2026-11-09","2026-12-02","2026-12-31")) {
                fixtureAction(group.get(i),day,"MOOD");
            }
        }
        UUID emerging=fixtureUser("2026-12-31T08:00:00Z");
        fixtureAction(emerging,"2026-12-31","CHAT");
        var activation=call("GET",ROOT+"/analytics/activation"+WINDOW,admin.token,null,200);
        assertMetric(activation,"New registrations",13);
        assertMetric(activation,"Mature participants",12);
        assertMetric(activation,"Activation rate",50);
        var engagement=call("GET",ROOT+"/analytics/engagement"+WINDOW,admin.token,null,200);
        assertMetric(engagement,"DAU",7);
        assertMetric(engagement,"WAU",7);
        assertMetric(engagement,"MAU",7);
        assertMetric(engagement,"DAU / MAU",100);
        var retention=call("GET",ROOT+"/analytics/retention"+WINDOW,admin.token,null,200);
        assertMetric(retention,"Day 7 retention",50);
        assertMetric(retention,"Day 30 retention",50);
        assertThat(retention.path("tables").get(0).path("rows").get(0).get(1).path("value").path("state").asString()).isEqualTo("INSUFFICIENT");
        var features=call("GET",ROOT+"/analytics/features"+WINDOW,admin.token,null,200);
        assertThat(features.path("tables").get(0).path("rows").get(1).get(1).path("value").path("value").asLong()).isEqualTo(6);
        assertThat(features.path("tables").get(0).path("rows").get(0).get(1).path("value").path("state").asString()).isIn("AVAILABLE","SUPPRESSED");
    }

    @Test
    void correlatesWeeklyAndMonthlyFunnelsAndCountsCurrentFeedbackOnce() throws Exception {
        var admin=account("ADMIN","Actor");
        var people=cohort(12);
        for (var cadence:List.of("WEEKLY","MONTHLY")) {
            String period=cadence.equals("WEEKLY")?"2026-12-07":"2026-11-01";
            String end=cadence.equals("WEEKLY")?"2026-12-13":"2026-11-30";
            for (int index=0;index<people.size();index++) {
                UUID owner=people.get(index);
                jdbc.update("""
                        INSERT INTO analytics_report_periods(subject,cadence,period_start,observed_at,opened_at,engaged_at,
                            feedback_at,generated_at,ai_eligible_at,ai_requested_at,ai_completed_at,ai_viewed_at)
                        SELECT analytics_subject,?,?::date,TIMESTAMPTZ '2026-12-14 09:00+00',
                            CASE WHEN ? THEN TIMESTAMPTZ '2026-12-15 09:00+00' END,
                            CASE WHEN ? THEN TIMESTAMPTZ '2026-12-16 09:00+00' END,
                            CASE WHEN ? THEN TIMESTAMPTZ '2026-12-17 09:00+00' END,
                            TIMESTAMPTZ '2026-12-14 12:00+00',
                            TIMESTAMPTZ '2026-12-14 10:00+00',TIMESTAMPTZ '2026-12-14 10:01+00',
                            CASE WHEN ? THEN TIMESTAMPTZ '2026-12-14 12:00+00' END,
                            CASE WHEN ? THEN TIMESTAMPTZ '2026-12-15 10:00+00' END FROM users WHERE id=?
                        """,cadence,period,index<6,index<6,index<6,index<6,index<6,owner);
                UUID report=jdbc.queryForObject("""
                        INSERT INTO reports(user_id,report_type,period_start,period_end,timezone,status,title,summary,generated_at)
                        VALUES (?,?,?::date,?::date,'UTC','COMPLETED','SYNTHETIC_PRIVATE_TITLE','SYNTHETIC_PRIVATE_TEXT',
                            TIMESTAMPTZ '2026-12-14 12:00+00') RETURNING id
                        """,UUID.class,owner,cadence,period,end);
                jdbc.update("INSERT INTO report_feedback(report_id,user_id,helpfulness_rating,feedback) VALUES (?,?,?,?)",
                        report,owner,index<6?5:1,"SYNTHETIC_PRIVATE_FEEDBACK");
                jdbc.update("UPDATE report_feedback SET helpfulness_rating=? WHERE report_id=?",index<6?4:2,report);
            }
            var view=call("GET",ROOT+"/analytics/reports"+WINDOW+"&cadence="+cadence,admin.token,null,200);
            assertMetric(view,"Observed adoption",50);
            assertMetric(view,"Feedback received",12);
            assertMetric(view,"Helpfulness rate",50);
            assertThat(view.path("funnels").get(0).path("steps").get(3).path("count").path("value").asLong()).isEqualTo(6);
            assertThat(view.path("funnels").get(1).path("steps").get(3).path("count").path("value").asLong()).isEqualTo(6);
            assertThat(view.toString()).doesNotContain("SYNTHETIC_PRIVATE","sourceConversations","analytics_subject");
        }
    }

    @Test
    void verifiesNotificationConversionAndRecordedAiLatencyAndFailures() throws Exception {
        var admin=account("ADMIN","Actor");
        for (var owner:cohort(6)) {
            jdbc.update("""
                    INSERT INTO notifications(user_id,type,title,message,period_start,period_end,is_read,read_at,created_at,clicked_at,attributed_at,attributed_channel)
                    VALUES (?,'WEEKLY_REPORT_AVAILABLE','Synthetic','SYNTHETIC_PRIVATE',DATE '2026-12-07',DATE '2026-12-13',true,
                            TIMESTAMPTZ '2026-12-16T00:00Z',TIMESTAMPTZ '2026-12-15T00:00Z',TIMESTAMPTZ '2026-12-16T00:00Z',
                            TIMESTAMPTZ '2026-12-16T01:00Z','IN_APP')
                    """,owner);
        }
        fixtureOps("NOTIFICATION","WEEKLY","ELIGIBLE","ELIGIBLE","IN_APP",6);
        fixtureOps("NOTIFICATION","WEEKLY","EMAIL_ATTEMPTED","DISPATCHED","EMAIL",10);
        fixtureOps("NOTIFICATION","WEEKLY","EMAIL_ACCEPTED","ACCEPTED","EMAIL",6);
        fixtureOps("NOTIFICATION","WEEKLY","EMAIL_FAILED","RETRYABLE","EMAIL",4);
        var notifications=call("GET",ROOT+"/analytics/notifications"+WINDOW+"&cadence=WEEKLY",admin.token,null,200);
        assertMetric(notifications,"Click-through rate",100);
        assertMetric(notifications,"Report conversion rate",100);
        assertMetric(notifications,"Email provider acceptance rate",60);
        assertThat(notifications.toString()).doesNotContain("SYNTHETIC_PRIVATE");
        jdbc.update("""
                INSERT INTO analytics_operations(kind,scope,event,outcome,channel,occurred_at,latency_ms)
                SELECT 'AI','CHAT',CASE WHEN n=5 THEN 'RETRY' ELSE 'REQUEST' END,
                    CASE n WHEN 5 THEN 'TIMEOUT' WHEN 6 THEN 'VALIDATION' ELSE 'SUCCESS' END,'AI',
                    TIMESTAMPTZ '2026-12-20T10:00Z',n*100 FROM generate_series(1,6) n
                """);
        var ai=call("GET",ROOT+"/analytics/ai-performance"+WINDOW,admin.token,null,200);
        assertMetric(ai,"Measured AI requests",6);
        assertMetric(ai,"Median latency",350);
        assertMetric(ai,"P95 latency",575);
        assertThat(ai.path("tables").get(0).path("rows").get(0).get(9).path("value").path("value").asInt()).isOne();
        var health=call("GET",ROOT+"/system-health",admin.token,null,200);
        assertThat(health.toString()).contains("PostgreSQL").doesNotContain("jdbc:postgresql","apiKey","SYNTHETIC_PRIVATE");
    }

    @Test
    void collectsConfirmedActionsOnceAndClearsMeasurementWhenConsentOrAccountIsRemoved() throws Exception {
        var person=account("USER","Measured participant");
        call("PUT","/api/v1/users/me/analytics-preference",person.token,Map.of("enabled",true),403);
        call("POST","/api/v1/users/me/consents",person.token,
                Map.of("consentType","PRIVACY_POLICY","policyVersion","1.0","granted",true),200);
        activity.action(person.id, ProductAnalytics.Feature.CHAT);
        assertThat(activityCount(person.id)).isZero();
        call("PUT","/api/v1/users/me/analytics-preference",person.token,Map.of("enabled",true),200);
        call("PUT","/api/v1/moods/today",person.token,Map.of("moodScore",4,"note","SYNTHETIC_PRIVATE"),201);
        call("PUT","/api/v1/moods/today",person.token,Map.of("moodScore",3,"note","SYNTHETIC_PRIVATE"),200);
        assertThat(activityCount(person.id)).isOne();
        activity.actionOncePerDay(person.id,ProductAnalytics.Feature.MOOD);
        assertThat(activityCount(person.id)).isOne();
        call("PUT","/api/v1/users/me/analytics-preference",person.token,Map.of("enabled",false),200);
        assertThat(activityCount(person.id)).isZero();
        call("PUT","/api/v1/users/me/analytics-preference",person.token,Map.of("enabled",true),200);
        activity.action(person.id,ProductAnalytics.Feature.CHAT);
        activity.observe(person.id,"WEEKLY",LocalDate.parse("2026-12-21"));
        assertThat(activityCount(person.id)).isOne();
        call("POST","/api/v1/users/me/consents",person.token,
                Map.of("consentType","PRIVACY_POLICY","policyVersion","1.0","granted",false),200);
        assertThat(activityCount(person.id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM analytics_report_periods",Long.class)).isZero();

        UUID deleted=fixtureUser("2026-11-02T08:00:00Z");
        fixtureAction(deleted,"2026-11-03","MOOD");
        jdbc.update("DELETE FROM users WHERE id=?",deleted);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM analytics_activity",Long.class)).isZero();
    }

    @Test
    void labelsEmptyAndUninstrumentedHistoricalMeasurements() throws Exception {
        var admin=account("ADMIN","Actor");
        var zero=call("GET",ROOT+"/overview"+WINDOW,admin.token,null,200);
        assertMetric(zero,"New registrations",0);
        assertMetric(zero,"Daily active users",0);
        assertThat(metric(zero,"Activation rate").path("current").path("state").asString()).isEqualTo("INSUFFICIENT");
        var historical=call("GET",ROOT+"/overview?start=2026-07-01&end=2026-08-01",admin.token,null,200);
        assertThat(metric(historical,"Daily active users").path("current").path("state").asString()).isEqualTo("NOT_TRACKED");
    }

    private void fixtureOps(String kind,String scope,String event,String outcome,String channel,int count) {
        jdbc.update("""
                INSERT INTO analytics_operations(kind,scope,event,outcome,channel,occurred_at)
                SELECT ?,?,?,?,?,TIMESTAMPTZ '2026-12-17T00:00:00Z' FROM generate_series(1,?)
                """,kind,scope,event,outcome,channel,count);
    }

    private List<UUID> cohort(int size) {
        var results=new ArrayList<UUID>();
        for (int index=0;index<size;index++) results.add(fixtureUser("2026-11-02T08:00:00Z"));
        return results;
    }

    private UUID fixtureUser(String date) {
        var created=OffsetDateTime.parse(date);
        UUID id=jdbc.queryForObject("""
                INSERT INTO users(name,email,password_hash,created_at) VALUES ('Synthetic participant',?,?,?) RETURNING id
                """,UUID.class,UUID.randomUUID()+"@example.test",hash,created);
        jdbc.update("INSERT INTO user_preferences(user_id,analytics_enabled_at) VALUES (?,?)",id,created);
        jdbc.update("""
                INSERT INTO consent_events(user_id,consent_type,policy_version,granted,created_at)
                SELECT ?,type,'1.0',true,? FROM unnest(ARRAY['PRIVACY_POLICY','AI_PROCESSING','CONVERSATION_ANALYSIS']) types(type)
                """,id,created);
        return id;
    }

    private void fixtureAction(UUID id,String date,String feature) {
        var at=OffsetDateTime.parse(date+"T12:00:00Z");
        jdbc.update("""
                INSERT INTO analytics_activity(subject,day,feature,first_at,last_at,uses)
                SELECT analytics_subject,?,?,?, ?,1 FROM users WHERE id=?
                ON CONFLICT DO NOTHING
                """,LocalDate.parse(date),feature,at,at,id);
    }

    private long activityCount(UUID id) {
        return jdbc.queryForObject("""
                SELECT COALESCE(sum(uses),0) FROM analytics_activity a JOIN users u ON a.subject=u.analytics_subject WHERE u.id=?
                """,Long.class,id);
    }

    private static JsonNode metric(JsonNode response,String label) {
        for (var metric:response.path("metrics")) if (metric.path("label").asString().equals(label)) return metric;
        throw new AssertionError("Missing metric: "+label);
    }

    private static void assertMetric(JsonNode response,String name,double value) {
        assertThat(metric(response,name).path("current").path("value").asDouble(-1)).as(name).isEqualTo(value);
    }

    private Account account(String role,String name) throws Exception {
        String email=UUID.randomUUID()+"@example.test";
        UUID id=jdbc.queryForObject("INSERT INTO users(name,email,password_hash,role) VALUES (?,?,?,?) RETURNING id",UUID.class,
                name,email,hash,role);
        jdbc.update("INSERT INTO user_preferences(user_id) VALUES (?)",id);
        String token=call("POST","/api/v1/auth/login",null,Map.of("email",email,"password",PASSWORD),200).path("accessToken").asString();
        return new Account(id,email,token);
    }

    private JsonNode call(String method,String path,String token,Map<String,?> request,int status) throws Exception {
        var response=request(method,path,token,request);
        assertThat(response.statusCode()).as("%s %s, %s",method,path,response.statusCode()>=400 && response.statusCode()!=401
                ?json.readTree(response.body()).path("code").asString():"").isEqualTo(status);
        return response.body().isBlank()?json.createObjectNode():json.readTree(response.body());
    }

    private HttpResponse<String> request(String method,String path,String token,Map<String,?> body) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://localhost:"+port+path)).timeout(Duration.ofSeconds(25))
                .header("Origin","http://localhost:5173").header("X-MindReflect-CSRF","1");
        if (token!=null) builder.header("Authorization","Bearer "+token);
        if (body!=null) builder.header("Content-Type","application/json");
        return http.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():
                HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }

    record Account(UUID id,String email,String token) { }

    @TestConfiguration static class TestTime {
        @Bean @Primary Clock adminClock() { return Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"),ZoneOffset.UTC); }
    }
}
