\set ON_ERROR_STOP on
BEGIN;
SET LOCAL TIME ZONE 'UTC';

CREATE TEMP TABLE bench_members ON COMMIT DROP AS
SELECT gen_random_uuid() subject, current_date - (90 - index % 75) registered
FROM generate_series(1,5000) index;
CREATE TEMP TABLE bench_activity (LIKE analytics_activity INCLUDING ALL) ON COMMIT DROP;

INSERT INTO bench_activity(subject,day,feature,first_at,last_at,uses)
SELECT subject,day,'CHAT',day+TIME '09:00',day+TIME '15:00',1
FROM bench_members CROSS JOIN LATERAL (
    SELECT current_date-index AS day FROM generate_series(1,90) index
    WHERE (index + extract(day FROM registered)::int) % 3=0
) t;
ANALYZE bench_members;
ANALYZE bench_activity;

SELECT 'synthetic people' dataset,count(*) rows FROM bench_members
UNION ALL SELECT 'synthetic activity-day records',count(*) FROM bench_activity;

EXPLAIN (ANALYZE, BUFFERS)
SELECT count(DISTINCT subject) FILTER (WHERE day=current_date-1) dau,
       count(DISTINCT subject) FILTER (WHERE day>=current_date-7) wau,
       count(DISTINCT subject) mau
FROM bench_activity WHERE day>=current_date-30 AND day<current_date;

EXPLAIN (ANALYZE, BUFFERS)
SELECT date_trunc('week',registered::timestamp)::date week,label,
       count(*) FILTER (WHERE registered+last_day<current_date) eligible,
       count(*) FILTER (WHERE registered+last_day<current_date AND EXISTS (
           SELECT 1 FROM bench_activity a WHERE a.subject=bench_members.subject
               AND a.day BETWEEN registered+first_day AND registered+last_day
       )) AS returning_count
FROM bench_members CROSS JOIN (VALUES ('D1',1,1),('D7',7,7),('D30',30,30),('W1',7,13),('W4',28,34)) offsets(label,first_day,last_day)
WHERE registered>=current_date-90
GROUP BY 1,2 ORDER BY 1 DESC,2;

ROLLBACK;
