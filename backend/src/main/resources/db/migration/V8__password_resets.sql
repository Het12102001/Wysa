CREATE TABLE password_resets (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    email VARCHAR(255) NOT NULL,
    token_hash VARCHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > issued_at)
);

CREATE INDEX ix_password_resets_expiry ON password_resets (expires_at);

CREATE FUNCTION discard_password_reset() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF OLD.email IS DISTINCT FROM NEW.email OR (OLD.is_active AND NOT NEW.is_active) THEN
        DELETE FROM password_resets WHERE user_id = NEW.id;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_discard_password_reset AFTER UPDATE OF email, is_active ON users
    FOR EACH ROW EXECUTE FUNCTION discard_password_reset();
