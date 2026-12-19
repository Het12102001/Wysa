ALTER TABLE reports
    DROP CONSTRAINT ck_reports_status,
    ADD CONSTRAINT ck_reports_status CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'PARTIAL', 'FAILED', 'INSUFFICIENT_DATA', 'STALE')),
    ADD COLUMN schema_version SMALLINT,
    ADD COLUMN source_fingerprint VARCHAR(64),
    ADD COLUMN includes_conversations BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN source_conversations JSONB NOT NULL DEFAULT '[]'::JSONB,
    ADD COLUMN narrative JSONB,
    ADD COLUMN returned_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_reports_weekly_metadata CHECK (
        (schema_version IS NULL OR (schema_version > 0 AND report_type = 'WEEKLY'))
        AND (source_fingerprint IS NULL OR source_fingerprint ~ '^[a-f0-9]{64}$')
        AND jsonb_typeof(source_conversations) = 'array'
        AND (narrative IS NULL OR jsonb_typeof(narrative) = 'object')
        AND (schema_version IS NULL OR status NOT IN ('PARTIAL', 'COMPLETED')
             OR (generated_at IS NOT NULL AND source_fingerprint IS NOT NULL AND statistics <> '{}'::JSONB))
        AND (schema_version IS NULL OR status <> 'COMPLETED' OR narrative IS NOT NULL)
    );

-- Invalidate immediately in the source mutation transaction, including cascades.
CREATE FUNCTION invalidate_weekly_sources(owner UUID, mood_day DATE, message_time TIMESTAMPTZ, source_conversation UUID)
RETURNS VOID LANGUAGE SQL SET search_path FROM CURRENT AS $$
    UPDATE reports
    SET status = 'STALE', statistics = '{}'::JSONB, narrative = NULL, summary = NULL, title = NULL,
        source_fingerprint = NULL, source_conversations = '[]'::JSONB, processing_token = NULL,
        processing_started_at = NULL, next_retry_at = NULL, error_code = NULL
    WHERE user_id = owner AND report_type = 'WEEKLY' AND schema_version IS NOT NULL
      AND EXISTS (SELECT 1 FROM users WHERE id = owner)
      AND status IN ('PROCESSING', 'COMPLETED', 'PARTIAL', 'FAILED')
      AND (mood_day BETWEEN period_start - 7 AND period_end OR (
        includes_conversations AND (
            (message_time >= ((period_start - 7)::TIMESTAMP AT TIME ZONE timezone)
             AND message_time < ((period_end + 1)::TIMESTAMP AT TIME ZONE timezone))
            OR source_conversations ? source_conversation::TEXT
        )
      ));
$$;

CREATE FUNCTION invalidate_weekly_on_mood() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND (OLD.user_id, OLD.entry_date, OLD.mood_score) = (NEW.user_id, NEW.entry_date, NEW.mood_score) THEN
        RETURN NULL;
    END IF;
    IF TG_OP <> 'INSERT' THEN
        PERFORM invalidate_weekly_sources(OLD.user_id, OLD.entry_date, NULL, NULL);
    END IF;
    IF TG_OP <> 'DELETE' THEN
        PERFORM invalidate_weekly_sources(NEW.user_id, NEW.entry_date, NULL, NULL);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_mood_entries_invalidate_weekly
AFTER INSERT OR DELETE OR UPDATE OF user_id, entry_date, mood_score ON mood_entries
FOR EACH ROW EXECUTE FUNCTION invalidate_weekly_on_mood();

CREATE FUNCTION invalidate_weekly_on_message() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.sender = 'USER' THEN
        PERFORM invalidate_weekly_sources(c.user_id, NULL, OLD.created_at, OLD.conversation_id)
        FROM conversations c WHERE c.id = OLD.conversation_id;
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.sender = 'USER' THEN
        PERFORM invalidate_weekly_sources(c.user_id, NULL, NEW.created_at, NEW.conversation_id)
        FROM conversations c WHERE c.id = NEW.conversation_id;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_messages_invalidate_weekly
AFTER INSERT OR DELETE OR UPDATE OF sender, content, created_at, conversation_id ON messages
FOR EACH ROW EXECUTE FUNCTION invalidate_weekly_on_message();

CREATE FUNCTION invalidate_weekly_on_conversation() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    PERFORM invalidate_weekly_sources(OLD.user_id, NULL, NULL, OLD.id);
    UPDATE reports
    SET status = 'STALE', statistics = '{}'::JSONB, narrative = NULL, summary = NULL, title = NULL,
        source_fingerprint = NULL, source_conversations = '[]'::JSONB, processing_token = NULL,
        processing_started_at = NULL, next_retry_at = NULL, error_code = NULL
    WHERE user_id = OLD.user_id AND report_type = 'WEEKLY' AND schema_version IS NOT NULL
      AND EXISTS (SELECT 1 FROM users WHERE id = OLD.user_id)
      AND includes_conversations AND status IN ('PROCESSING', 'COMPLETED', 'PARTIAL', 'FAILED')
      AND EXISTS (
        SELECT 1 FROM messages m WHERE m.conversation_id = OLD.id AND m.sender = 'USER'
        AND m.created_at >= ((period_start - 7)::TIMESTAMP AT TIME ZONE timezone)
        AND m.created_at < ((period_end + 1)::TIMESTAMP AT TIME ZONE timezone)
      );
    RETURN OLD;
END;
$$;

CREATE TRIGGER trg_conversations_invalidate_weekly
BEFORE DELETE ON conversations FOR EACH ROW EXECUTE FUNCTION invalidate_weekly_on_conversation();

CREATE FUNCTION invalidate_weekly_on_insight() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.analysis_state = 'COMPLETED' THEN
        PERFORM invalidate_weekly_sources(c.user_id, NULL, OLD.source_at, OLD.conversation_id)
        FROM conversations c WHERE c.id = OLD.conversation_id;
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.analysis_state = 'COMPLETED' THEN
        PERFORM invalidate_weekly_sources(c.user_id, NULL, NEW.source_at, NEW.conversation_id)
        FROM conversations c WHERE c.id = NEW.conversation_id;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_chat_insights_invalidate_weekly
AFTER INSERT OR UPDATE OR DELETE ON chat_insights
FOR EACH ROW EXECUTE FUNCTION invalidate_weekly_on_insight();
