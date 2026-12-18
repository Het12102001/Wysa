CREATE TABLE users (
    id UUID DEFAULT gen_random_uuid(),
    name VARCHAR(100) NOT NULL,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'USER',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT ck_users_name_not_blank CHECK (name ~ '[^[:space:]]'),
    CONSTRAINT ck_users_email_not_blank CHECK (email ~ '[^[:space:]]'),
    CONSTRAINT ck_users_password_hash_not_blank CHECK (password_hash ~ '[^[:space:]]'),
    CONSTRAINT ck_users_role CHECK (role IN ('USER', 'ADMIN'))
);

CREATE UNIQUE INDEX ux_users_lower_email ON users (LOWER(email));

CREATE TABLE user_preferences (
    id UUID DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    timezone VARCHAR(64) NOT NULL DEFAULT 'UTC',
    weekly_report_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    monthly_report_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    notifications_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_user_preferences PRIMARY KEY (id),
    CONSTRAINT uq_user_preferences_user UNIQUE (user_id),
    CONSTRAINT fk_user_preferences_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

CREATE TABLE refresh_tokens (
    id UUID DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    token_hash VARCHAR(128) NOT NULL,
    token_family_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    replaced_by_token_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_refresh_tokens PRIMARY KEY (id),
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT uq_refresh_tokens_identity UNIQUE (id, user_id, token_family_id),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_refresh_tokens_replacement
        FOREIGN KEY (replaced_by_token_id, user_id, token_family_id)
        REFERENCES refresh_tokens (id, user_id, token_family_id)
        ON DELETE SET NULL (replaced_by_token_id),
    CONSTRAINT ck_refresh_tokens_expiration CHECK (expires_at > created_at),
    CONSTRAINT ck_refresh_tokens_revocation CHECK (revoked_at IS NULL OR revoked_at >= created_at),
    CONSTRAINT ck_refresh_tokens_not_self_replaced CHECK (replaced_by_token_id IS DISTINCT FROM id)
);

CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens (token_family_id);
CREATE INDEX ix_refresh_tokens_expiration ON refresh_tokens (expires_at);

CREATE TABLE conversations (
    id UUID DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    title VARCHAR(200) NOT NULL DEFAULT 'New conversation',
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_conversations PRIMARY KEY (id),
    CONSTRAINT fk_conversations_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_conversations_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE INDEX ix_conversations_user_updated ON conversations (user_id, updated_at DESC);

CREATE TABLE messages (
    id UUID DEFAULT gen_random_uuid(),
    conversation_id UUID NOT NULL,
    sender VARCHAR(20) NOT NULL,
    content TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_messages PRIMARY KEY (id),
    CONSTRAINT uq_messages_conversation_id UNIQUE (conversation_id, id),
    CONSTRAINT fk_messages_conversation
        FOREIGN KEY (conversation_id) REFERENCES conversations (id) ON DELETE CASCADE,
    CONSTRAINT ck_messages_sender CHECK (sender IN ('USER', 'ASSISTANT')),
    CONSTRAINT ck_messages_content_not_blank CHECK (content ~ '[^[:space:]]')
);

CREATE INDEX ix_messages_conversation_created ON messages (conversation_id, created_at, id);

CREATE TABLE mood_entries (
    id UUID DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    mood_score SMALLINT NOT NULL,
    mood_label VARCHAR(30) NOT NULL,
    note TEXT,
    entry_date DATE NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_mood_entries PRIMARY KEY (id),
    CONSTRAINT uq_mood_entries_user_date UNIQUE (user_id, entry_date),
    CONSTRAINT fk_mood_entries_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_mood_entries_score CHECK (mood_score BETWEEN 1 AND 5),
    CONSTRAINT ck_mood_entries_label CHECK (
        (mood_score, mood_label) IN ((1, 'VERY_LOW'), (2, 'LOW'), (3, 'NEUTRAL'), (4, 'GOOD'), (5, 'VERY_GOOD'))
    )
);

CREATE TABLE chat_insights (
    id UUID DEFAULT gen_random_uuid(),
    conversation_id UUID NOT NULL,
    source_message_id UUID NOT NULL,
    emotions JSONB NOT NULL DEFAULT '[]'::JSONB,
    themes JSONB NOT NULL DEFAULT '[]'::JSONB,
    positive_moments JSONB NOT NULL DEFAULT '[]'::JSONB,
    challenges JSONB NOT NULL DEFAULT '[]'::JSONB,
    summary TEXT,
    model_version VARCHAR(100) NOT NULL,
    prompt_version VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_chat_insights PRIMARY KEY (id),
    CONSTRAINT uq_chat_insights_source_message UNIQUE (source_message_id),
    CONSTRAINT fk_chat_insights_conversation
        FOREIGN KEY (conversation_id) REFERENCES conversations (id) ON DELETE CASCADE,
    CONSTRAINT fk_chat_insights_source_message
        FOREIGN KEY (conversation_id, source_message_id) REFERENCES messages (conversation_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_chat_insights_json_arrays CHECK (
        jsonb_typeof(emotions) = 'array'
        AND jsonb_typeof(themes) = 'array'
        AND jsonb_typeof(positive_moments) = 'array'
        AND jsonb_typeof(challenges) = 'array'
    )
);

CREATE INDEX ix_chat_insights_conversation_created ON chat_insights (conversation_id, created_at);

CREATE TABLE reports (
    id UUID DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    report_type VARCHAR(20) NOT NULL,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    timezone VARCHAR(64) NOT NULL,
    title VARCHAR(200),
    summary TEXT,
    mood_trends JSONB NOT NULL DEFAULT '[]'::JSONB,
    key_themes JSONB NOT NULL DEFAULT '[]'::JSONB,
    achievements JSONB NOT NULL DEFAULT '[]'::JSONB,
    challenges JSONB NOT NULL DEFAULT '[]'::JSONB,
    recommendations JSONB NOT NULL DEFAULT '[]'::JSONB,
    statistics JSONB NOT NULL DEFAULT '{}'::JSONB,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    model_version VARCHAR(100),
    prompt_version VARCHAR(30),
    retry_count INTEGER NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMPTZ,
    processing_started_at TIMESTAMPTZ,
    processing_token UUID,
    error_code VARCHAR(100),
    generated_at TIMESTAMPTZ,
    opened_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_reports PRIMARY KEY (id),
    CONSTRAINT uq_reports_user_period UNIQUE (user_id, report_type, period_start, period_end),
    CONSTRAINT uq_reports_user_id UNIQUE (user_id, id),
    CONSTRAINT fk_reports_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_reports_type CHECK (report_type IN ('WEEKLY', 'MONTHLY')),
    CONSTRAINT ck_reports_period_order CHECK (period_end >= period_start),
    CONSTRAINT ck_reports_weekly_period CHECK (
        report_type <> 'WEEKLY' OR (EXTRACT(ISODOW FROM period_start) = 1 AND period_end - period_start = 6)
    ),
    CONSTRAINT ck_reports_monthly_period CHECK (
        report_type <> 'MONTHLY'
        OR (EXTRACT(DAY FROM period_start) = 1 AND period_end = (period_start + INTERVAL '1 month')::DATE - 1)
    ),
    CONSTRAINT ck_reports_status CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED', 'INSUFFICIENT_DATA')),
    CONSTRAINT ck_reports_retry_count CHECK (retry_count >= 0),
    CONSTRAINT ck_reports_json_arrays CHECK (
        jsonb_typeof(mood_trends) = 'array'
        AND jsonb_typeof(key_themes) = 'array'
        AND jsonb_typeof(achievements) = 'array'
        AND jsonb_typeof(challenges) = 'array'
        AND jsonb_typeof(recommendations) = 'array'
    ),
    CONSTRAINT ck_reports_statistics_object CHECK (jsonb_typeof(statistics) = 'object'),
    CONSTRAINT ck_reports_completed_payload CHECK (
        status <> 'COMPLETED' OR (generated_at IS NOT NULL AND title IS NOT NULL AND summary IS NOT NULL)
    ),
    CONSTRAINT ck_reports_processing_claim CHECK (
        status <> 'PROCESSING' OR (processing_started_at IS NOT NULL AND processing_token IS NOT NULL)
    ),
    CONSTRAINT ck_reports_completion_order CHECK (
        completed_at IS NULL OR (opened_at IS NOT NULL AND completed_at >= opened_at)
    )
);

CREATE INDEX ix_reports_user_type_period_start ON reports (user_id, report_type, period_start DESC);
CREATE INDEX ix_reports_status_next_retry ON reports (status, next_retry_at);
CREATE INDEX ix_reports_status_processing_started ON reports (status, processing_started_at);

CREATE TABLE notifications (
    id UUID DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    report_id UUID,
    type VARCHAR(30) NOT NULL,
    title VARCHAR(200) NOT NULL,
    message TEXT NOT NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    read_at TIMESTAMPTZ,
    CONSTRAINT pk_notifications PRIMARY KEY (id),
    CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_notifications_report
        FOREIGN KEY (user_id, report_id) REFERENCES reports (user_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_notifications_type CHECK (type IN ('WEEKLY_REPORT_READY', 'MONTHLY_REPORT_READY', 'GENERAL')),
    CONSTRAINT ck_notifications_report_required CHECK (type = 'GENERAL' OR report_id IS NOT NULL),
    CONSTRAINT ck_notifications_read_state CHECK (is_read = (read_at IS NOT NULL))
);

CREATE UNIQUE INDEX ux_notifications_report_ready ON notifications (report_id, type)
    WHERE type IN ('WEEKLY_REPORT_READY', 'MONTHLY_REPORT_READY');
CREATE INDEX ix_notifications_user_read_created ON notifications (user_id, is_read, created_at DESC);

CREATE TABLE report_feedback (
    id UUID DEFAULT gen_random_uuid(),
    report_id UUID NOT NULL,
    user_id UUID NOT NULL,
    helpfulness_rating SMALLINT NOT NULL,
    is_accurate BOOLEAN,
    feedback TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_report_feedback PRIMARY KEY (id),
    CONSTRAINT uq_report_feedback_report UNIQUE (report_id),
    CONSTRAINT fk_report_feedback_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_report_feedback_report
        FOREIGN KEY (user_id, report_id) REFERENCES reports (user_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_report_feedback_helpfulness CHECK (helpfulness_rating BETWEEN 1 AND 5)
);

CREATE INDEX ix_report_feedback_user ON report_feedback (user_id);

CREATE TABLE consent_events (
    id UUID DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    consent_type VARCHAR(50) NOT NULL,
    policy_version VARCHAR(30) NOT NULL,
    granted BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_consent_events PRIMARY KEY (id),
    CONSTRAINT fk_consent_events_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_consent_events_type CHECK (
        consent_type IN ('PRIVACY_POLICY', 'AI_PROCESSING', 'CONVERSATION_ANALYSIS', 'REPORT_GENERATION')
    )
);

CREATE INDEX ix_consent_events_user_type_created ON consent_events (user_id, consent_type, created_at DESC, id);

CREATE FUNCTION set_updated_at() RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.updated_at := statement_timestamp();
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_users_updated_at BEFORE UPDATE ON users
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_user_preferences_updated_at BEFORE UPDATE ON user_preferences
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_conversations_updated_at BEFORE UPDATE ON conversations
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_mood_entries_updated_at BEFORE UPDATE ON mood_entries
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_reports_updated_at BEFORE UPDATE ON reports
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE TRIGGER trg_report_feedback_updated_at BEFORE UPDATE ON report_feedback
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
