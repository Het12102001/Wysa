CREATE INDEX ix_refresh_tokens_active_family ON refresh_tokens (token_family_id, user_id, expires_at)
    WHERE revoked_at IS NULL;

CREATE TABLE email_verifications (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    email VARCHAR(255) NOT NULL,
    token_hash VARCHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > issued_at)
);

CREATE INDEX ix_email_verifications_expiry ON email_verifications (expires_at);

CREATE FUNCTION discard_email_verification() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF OLD.email IS DISTINCT FROM NEW.email THEN
        DELETE FROM email_verifications WHERE user_id = NEW.id;
        UPDATE user_preferences SET email_reminders = false WHERE user_id = NEW.id AND email_reminders;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_discard_email_verification AFTER UPDATE OF email ON users
    FOR EACH ROW EXECUTE FUNCTION discard_email_verification();
