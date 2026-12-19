ALTER TABLE reports
    DROP CONSTRAINT ck_reports_weekly_metadata,
    ADD COLUMN comparison_viewed_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_reports_snapshot_metadata CHECK (
        (schema_version IS NULL OR schema_version > 0)
        AND (source_fingerprint IS NULL OR source_fingerprint ~ '^[a-f0-9]{64}$')
        AND jsonb_typeof(source_conversations) = 'array'
        AND (narrative IS NULL OR jsonb_typeof(narrative) = 'object')
        AND (schema_version IS NULL OR status NOT IN ('PARTIAL', 'COMPLETED')
             OR (generated_at IS NOT NULL AND source_fingerprint IS NOT NULL AND statistics <> '{}'::JSONB))
        AND (schema_version IS NULL OR status <> 'COMPLETED' OR narrative IS NOT NULL)
    );

CREATE FUNCTION invalidate_report_sources(owner UUID, mood_day DATE, message_time TIMESTAMPTZ, source_conversation UUID)
RETURNS VOID LANGUAGE SQL SET search_path FROM CURRENT AS $$
    WITH windows AS (
        SELECT id, period_end, timezone, source_conversations, includes_conversations,
            CASE report_type WHEN 'MONTHLY' THEN (period_start - INTERVAL '1 month')::DATE
                ELSE period_start - 7 END AS comparison_start
        FROM reports
        WHERE user_id = owner AND schema_version IS NOT NULL
          AND EXISTS (SELECT 1 FROM users WHERE id = owner)
          AND status IN ('PROCESSING', 'COMPLETED', 'PARTIAL', 'FAILED')
    )
    UPDATE reports r
    SET status = 'STALE', statistics = '{}'::JSONB, narrative = NULL, summary = NULL, title = NULL,
        source_fingerprint = NULL, source_conversations = '[]'::JSONB, processing_token = NULL,
        processing_started_at = NULL, next_retry_at = NULL, error_code = NULL
    FROM windows b
    WHERE r.id = b.id AND r.status IN ('PROCESSING', 'COMPLETED', 'PARTIAL', 'FAILED')
      AND (mood_day BETWEEN b.comparison_start AND b.period_end OR (
        b.includes_conversations AND (
            ((message_time AT TIME ZONE b.timezone)::DATE BETWEEN b.comparison_start AND b.period_end)
            OR b.source_conversations ? source_conversation::TEXT
            OR (message_time IS NULL AND source_conversation IS NOT NULL AND EXISTS (
                SELECT 1 FROM messages m WHERE m.conversation_id = source_conversation
                  AND m.sender = 'USER'
                  AND (m.created_at AT TIME ZONE b.timezone)::DATE BETWEEN b.comparison_start AND b.period_end
            ))
        )
      ));
$$;

-- The existing mood, message and insight triggers call this function.
CREATE OR REPLACE FUNCTION invalidate_weekly_sources(owner UUID, mood_day DATE, message_time TIMESTAMPTZ, source_conversation UUID)
RETURNS VOID LANGUAGE SQL SET search_path FROM CURRENT AS $$
    SELECT invalidate_report_sources(owner, mood_day, message_time, source_conversation);
$$;

CREATE OR REPLACE FUNCTION invalidate_weekly_on_conversation() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    PERFORM invalidate_report_sources(OLD.user_id, NULL, NULL, OLD.id);
    RETURN OLD;
END;
$$;
