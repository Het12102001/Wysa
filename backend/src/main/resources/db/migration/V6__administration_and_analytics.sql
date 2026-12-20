ALTER TABLE users
    ADD COLUMN analytics_subject UUID NOT NULL DEFAULT gen_random_uuid(),
    ADD COLUMN sessions_invalid_before TIMESTAMPTZ,
    ADD CONSTRAINT uq_users_analytics_subject UNIQUE (analytics_subject);

ALTER TABLE user_preferences ADD COLUMN analytics_enabled_at TIMESTAMPTZ;
ALTER TABLE notifications ADD COLUMN attributed_channel VARCHAR(8)
    CHECK (attributed_channel IS NULL OR (attributed_channel IN ('IN_APP','EMAIL') AND attributed_at IS NOT NULL));

CREATE TABLE admin_audit (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id UUID REFERENCES users(id) ON DELETE SET NULL,
    target_id UUID REFERENCES users(id) ON DELETE SET NULL,
    action VARCHAR(20) NOT NULL CHECK (action IN ('SUSPEND','REACTIVATE')),
    reason VARCHAR(24) NOT NULL CHECK (reason IN ('SECURITY','USER_REQUEST','POLICY','ACCOUNT_RESTORED','OTHER')),
    outcome VARCHAR(24) NOT NULL CHECK (outcome IN ('CHANGED','UNCHANGED','SELF_PROTECTED','LAST_ADMIN','NOT_FOUND','ACTOR_UNAVAILABLE')),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp()
);
CREATE INDEX ix_admin_audit_recent ON admin_audit (occurred_at DESC, id DESC);
CREATE INDEX ix_admin_audit_actor ON admin_audit (actor_id);
CREATE INDEX ix_admin_audit_target ON admin_audit (target_id);

CREATE TABLE analytics_activity (
    subject UUID NOT NULL REFERENCES users(analytics_subject) ON DELETE CASCADE,
    day DATE NOT NULL,
    feature VARCHAR(20) NOT NULL CHECK (feature IN ('CHAT','MOOD','INSIGHTS','WEEKLY','MONTHLY','NOTIFICATIONS','FEEDBACK')),
    first_at TIMESTAMPTZ NOT NULL,
    last_at TIMESTAMPTZ NOT NULL,
    uses INTEGER NOT NULL CHECK (uses > 0),
    PRIMARY KEY (subject, day, feature),
    CHECK (day = (first_at AT TIME ZONE 'UTC')::DATE AND day = (last_at AT TIME ZONE 'UTC')::DATE AND first_at <= last_at)
);
CREATE INDEX ix_analytics_activity_day ON analytics_activity (day, feature, subject);

CREATE TABLE analytics_report_periods (
    subject UUID NOT NULL REFERENCES users(analytics_subject) ON DELETE CASCADE,
    cadence VARCHAR(8) NOT NULL CHECK (cadence IN ('WEEKLY','MONTHLY')),
    period_start DATE NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    opened_at TIMESTAMPTZ,
    engaged_at TIMESTAMPTZ,
    feedback_at TIMESTAMPTZ,
    returned_at TIMESTAMPTZ,
    generated_at TIMESTAMPTZ,
    statistics_at TIMESTAMPTZ,
    ai_eligible_at TIMESTAMPTZ,
    ai_requested_at TIMESTAMPTZ,
    ai_completed_at TIMESTAMPTZ,
    ai_viewed_at TIMESTAMPTZ,
    PRIMARY KEY (subject, cadence, period_start)
);
CREATE INDEX ix_analytics_report_observed ON analytics_report_periods (observed_at, cadence);

CREATE TABLE analytics_operations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('BASELINE','HEARTBEAT','AI','REPORT','NOTIFICATION')),
    scope VARCHAR(16) NOT NULL CHECK (scope IN ('ALL','CHAT','INSIGHTS','WEEKLY','MONTHLY','BOTH','REPORTS','NOTIFICATIONS')),
    event VARCHAR(32) NOT NULL CHECK (event ~ '^[A-Z_]+$'),
    outcome VARCHAR(32) NOT NULL CHECK (outcome ~ '^[A-Z_]+$'),
    channel VARCHAR(14) NOT NULL CHECK (channel IN ('ALL','AI','EMAIL','IN_APP','PREFERENCES')),
    occurred_at TIMESTAMPTZ NOT NULL,
    latency_ms INTEGER CHECK (latency_ms IS NULL OR (latency_ms >= 0 AND kind = 'AI'))
);
CREATE INDEX ix_analytics_operations_window ON analytics_operations (kind, occurred_at, scope);
CREATE UNIQUE INDEX ux_analytics_operations_heartbeat ON analytics_operations (scope) WHERE kind = 'HEARTBEAT';
CREATE INDEX ix_users_acquisition ON users (created_at) WHERE role = 'USER';

INSERT INTO analytics_operations (kind, scope, event, outcome, channel, occurred_at)
VALUES ('BASELINE','ALL','STARTED','RECORDED','ALL',statement_timestamp());
