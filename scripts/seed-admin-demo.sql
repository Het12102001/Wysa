\if :{?mindreflect_demo_confirm}
\else
    \echo 'Pass -v mindreflect_demo_confirm=on to seed the disposable demo database.'
    \quit
\endif
\if :mindreflect_demo_confirm
\else
    \echo 'Explicit demo confirmation is required.'
    \quit
\endif
\set ON_ERROR_STOP on

BEGIN;
DO $$
BEGIN
    IF current_database() <> 'mindreflect_admin_demo' OR current_user <> 'admin_demo_runner' THEN
        RAISE EXCEPTION 'This fixture requires the disposable admin demo database and its dedicated local role.';
    END IF;
    IF EXISTS (SELECT 1 FROM users WHERE email NOT LIKE 'synthetic-admin-demo-%@example.test'
               AND email NOT LIKE 'browser-admin-%@example.test') THEN
        RAISE EXCEPTION 'The demo database contains an unexpected account.';
    END IF;
END $$;
SET LOCAL TIME ZONE 'UTC';

CREATE TEMP TABLE demo_anchor ON COMMIT DROP AS SELECT current_date AS day;
CREATE TEMP TABLE demo_people ON COMMIT DROP AS
SELECT index AS n, 'synthetic-admin-demo-' || lpad(index::text,3,'0') || '@example.test' AS email,
       day - (ARRAY[65,51,37,23,15,8])[1+(index-1)/12] AS registered
FROM generate_series(1,72) index CROSS JOIN demo_anchor;

INSERT INTO users(name,email,password_hash,created_at)
SELECT 'Synthetic Participant ' || lpad(n::text,3,'0'),email,'!synthetic-demo-no-sign-in!',registered+TIME '08:00'
FROM demo_people ON CONFLICT (lower(email)) DO NOTHING;

CREATE TEMP VIEW demo_accounts AS
SELECT demo.*,u.id,u.analytics_subject FROM demo_people demo JOIN users u USING(email)
WHERE u.password_hash='!synthetic-demo-no-sign-in!' AND u.role='USER';

INSERT INTO user_preferences(user_id,analytics_enabled_at,next_reminder_check_at)
SELECT id,registered+TIME '08:00','infinity' FROM demo_accounts ON CONFLICT (user_id) DO NOTHING;

INSERT INTO consent_events(user_id,consent_type,policy_version,granted,created_at)
SELECT id,kind,'1.0',true,registered+TIME '08:05' FROM demo_accounts
CROSS JOIN (VALUES ('PRIVACY_POLICY'),('AI_PROCESSING'),('CONVERSATION_ANALYSIS')) type(kind)
WHERE NOT EXISTS (SELECT 1 FROM consent_events e WHERE e.user_id=demo_accounts.id AND e.consent_type=kind);

INSERT INTO analytics_activity(subject,day,feature,first_at,last_at,uses)
SELECT analytics_subject,activity_day,feature,activity_day+TIME '12:00',activity_day+TIME '16:00',uses
FROM (
    SELECT analytics_subject,registered+offset_days activity_day,feature,uses
    FROM demo_accounts CROSS JOIN (VALUES (1,'MOOD',1),(7,'CHAT',2),(30,'INSIGHTS',1),(34,'CHAT',3)) events(offset_days,feature,uses)
    WHERE n%12<6
    UNION ALL
    SELECT analytics_subject,day-offset_days,feature,uses FROM demo_accounts CROSS JOIN demo_anchor
    CROSS JOIN (VALUES (1,'MOOD',1),(3,'CHAT',2),(8,'INSIGHTS',1),(2,'WEEKLY',1),(4,'MONTHLY',1),
                       (5,'NOTIFICATIONS',1),(6,'FEEDBACK',1)) events(offset_days,feature,uses)
    WHERE n%3=0
) actions CROSS JOIN demo_anchor WHERE activity_day<day
ON CONFLICT DO NOTHING;

CREATE TEMP VIEW demo_reports AS
SELECT demo.*,day AS anchor, 'WEEKLY' cadence,date_trunc('week', (day-16)::timestamp)::date period_start,
       date_trunc('week',(day-16)::timestamp)::date+6 period_end FROM demo_accounts demo CROSS JOIN demo_anchor
UNION ALL
SELECT demo.*,day,'MONTHLY', date_trunc('month',day-interval '1 month')::date,
       date_trunc('month',day)::date-1 FROM demo_accounts demo CROSS JOIN demo_anchor;

INSERT INTO analytics_report_periods(subject,cadence,period_start,observed_at,opened_at,engaged_at,feedback_at,returned_at,
                                   generated_at,statistics_at,ai_eligible_at,ai_requested_at,ai_completed_at,ai_viewed_at)
SELECT analytics_subject,cadence,period_start,(anchor-10)+TIME '09:00',
       CASE WHEN n<=36 THEN (anchor-7)+TIME '09:00' END,
       CASE WHEN n<=24 THEN (anchor-6)+TIME '09:00' END,
       CASE WHEN n<=12 THEN (anchor-5)+TIME '09:00' END,
       CASE WHEN n<=18 THEN (anchor-4)+TIME '09:00' END,
       CASE WHEN n<=48 THEN (anchor-9)+TIME '09:00' END,
       CASE WHEN n BETWEEN 37 AND 48 THEN (anchor-9)+TIME '09:00' END,
       CASE WHEN n<=36 THEN (anchor-10)+TIME '10:00' END,
       CASE WHEN n<=30 THEN (anchor-10)+TIME '11:00' END,
       CASE WHEN n<=24 THEN (anchor-9)+TIME '09:00' END,
       CASE WHEN n<=18 THEN (anchor-7)+TIME '09:00' END
FROM demo_reports ON CONFLICT DO NOTHING;

INSERT INTO reports(user_id,report_type,period_start,period_end,timezone,status,title,summary,generated_at)
SELECT id,cadence,period_start,period_end,'UTC','COMPLETED','Synthetic report','Synthetic demo placeholder',(anchor-9)+TIME '09:00'
FROM demo_reports WHERE n<=36 AND registered<anchor-9 ON CONFLICT (user_id,report_type,period_start,period_end) DO NOTHING;

INSERT INTO report_feedback(report_id,user_id,helpfulness_rating)
SELECT r.id,r.user_id,CASE WHEN demo.n<=6 THEN 5 ELSE 1 END FROM reports r
JOIN demo_reports demo ON r.user_id=demo.id AND r.report_type=demo.cadence AND r.period_start=demo.period_start
WHERE demo.n<=12 ON CONFLICT (report_id) DO NOTHING;

INSERT INTO notifications(user_id,type,period_start,period_end,title,message,created_at,read_at,is_read,clicked_at,attributed_at,attributed_channel)
SELECT id,cadence||'_REPORT_AVAILABLE',period_start,period_end,'Synthetic reflection reminder','A sample reminder from the demo.',
       (anchor-8)+TIME '09:00',CASE WHEN n<=24 THEN (anchor-7)+TIME '09:00' END,n<=24,
       CASE WHEN n<=18 THEN (anchor-7)+TIME '10:00' END,
       CASE WHEN n<=12 THEN (anchor-7)+TIME '11:00' END,CASE WHEN n<=12 THEN 'IN_APP' END
FROM demo_reports WHERE n<=36 ON CONFLICT (user_id,type,period_start) WHERE period_start IS NOT NULL DO NOTHING;

INSERT INTO analytics_operations(id,kind,scope,event,outcome,channel,occurred_at,latency_ms)
SELECT ('fd120000-0000-4000-8000-'||lpad((scope_index*100+n)::text,12,'0'))::UUID,
       'AI',scope,CASE WHEN n%5=0 THEN 'RETRY' ELSE 'REQUEST' END,
       CASE WHEN n%11=0 THEN 'TIMEOUT' WHEN n%13=0 THEN 'RATE_LIMIT' WHEN n%9=0 THEN 'VALIDATION' ELSE 'SUCCESS' END,
       'AI',(day-1-n%12)+TIME '10:00',240+n*27+scope_index*90
FROM demo_anchor CROSS JOIN (VALUES (1,'CHAT'),(2,'INSIGHTS'),(3,'WEEKLY'),(4,'MONTHLY')) scopes(scope_index,scope)
CROSS JOIN generate_series(1,32) n ON CONFLICT DO NOTHING;

INSERT INTO analytics_operations(id,kind,scope,event,outcome,channel,occurred_at)
SELECT ('fd121000-0000-4000-8000-'||lpad((slot*1000+scope_index*100+n)::text,12,'0'))::UUID,
       kind,scope,event,outcome,channel,(day-7)+TIME '09:00'
FROM demo_anchor CROSS JOIN (VALUES (1,'WEEKLY'),(2,'MONTHLY')) scopes(scope_index,scope)
CROSS JOIN (VALUES (1,'REPORT','REQUESTED','ACCEPTED','ALL',36),(2,'REPORT','COMPLETED','PERSONALIZED','ALL',24),
     (3,'REPORT','COMPLETED','STATISTICS_ONLY','ALL',12),(4,'REPORT','CANCELLED','STALE_SOURCE','ALL',8),
     (5,'REPORT','CANCELLED','CONSENT_OR_ACCOUNT','ALL',6),(6,'NOTIFICATION','ELIGIBLE','ELIGIBLE','IN_APP',54),
     (7,'NOTIFICATION','ELIGIBLE','ELIGIBLE','ALL',54),(8,'NOTIFICATION','SUPPRESSED','UNAVAILABLE','ALL',12),
     (9,'NOTIFICATION','EMAIL_ATTEMPTED','DISPATCHED','EMAIL',12),(10,'NOTIFICATION','EMAIL_ACCEPTED','ACCEPTED','EMAIL',8),
     (11,'NOTIFICATION','EMAIL_FAILED','RETRYABLE','EMAIL',4)) kinds(slot,kind,event,outcome,channel,amount)
CROSS JOIN LATERAL generate_series(1,amount) n ON CONFLICT DO NOTHING;

UPDATE analytics_operations SET occurred_at=(SELECT day-100 FROM demo_anchor)
WHERE kind='BASELINE';

DROP VIEW demo_reports;
DROP VIEW demo_accounts;
COMMIT;
