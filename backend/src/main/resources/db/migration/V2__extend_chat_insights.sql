ALTER TABLE chat_insights
    ADD COLUMN analysis_state VARCHAR(16),
    ADD COLUMN schema_version SMALLINT,
    ADD COLUMN source_at TIMESTAMPTZ,
    ADD COLUMN input_complete BOOLEAN,
    ADD COLUMN coping_strategies JSONB NOT NULL DEFAULT '[]'::JSONB,
    ADD COLUMN goals JSONB NOT NULL DEFAULT '[]'::JSONB,
    ADD COLUMN evidence_quality VARCHAR(12),
    ADD COLUMN lease_id UUID,
    ADD COLUMN lease_until TIMESTAMPTZ,
    ADD COLUMN failure_code VARCHAR(32),
    ADD CONSTRAINT ck_chat_insights_analysis_arrays CHECK (
        jsonb_typeof(coping_strategies) = 'array' AND jsonb_typeof(goals) = 'array'
    ),
    ADD CONSTRAINT ck_chat_insights_analysis_metadata CHECK (
        (analysis_state IS NULL AND schema_version IS NULL AND source_at IS NULL AND input_complete IS NULL
            AND evidence_quality IS NULL AND lease_id IS NULL AND lease_until IS NULL AND failure_code IS NULL)
        OR
        (analysis_state IS NOT NULL AND schema_version IS NOT NULL AND schema_version > 0
            AND source_at IS NOT NULL AND input_complete IS NOT NULL AND (
            (analysis_state = 'PROCESSING' AND lease_id IS NOT NULL AND lease_until IS NOT NULL
                AND failure_code IS NULL AND evidence_quality IS NULL AND summary IS NULL)
            OR (analysis_state = 'COMPLETED' AND lease_id IS NULL AND lease_until IS NULL
                AND failure_code IS NULL AND evidence_quality IS NOT NULL
                AND evidence_quality IN ('LIMITED', 'MODERATE', 'STRONG') AND summary IS NOT NULL AND length(trim(summary)) > 0)
            OR (analysis_state = 'FAILED' AND lease_id IS NULL AND lease_until IS NULL
                AND failure_code IS NOT NULL AND evidence_quality IS NULL AND summary IS NULL)
        ))
    );

CREATE INDEX ix_chat_insights_completed_source ON chat_insights (conversation_id, source_at, source_message_id)
    WHERE analysis_state = 'COMPLETED';

CREATE INDEX ix_messages_user_revision ON messages (conversation_id, created_at DESC, id DESC)
    WHERE sender = 'USER';
