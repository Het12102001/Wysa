ALTER TABLE users ADD COLUMN email_verified_at TIMESTAMPTZ;

ALTER TABLE user_preferences
    ADD COLUMN email_reminders BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN reminder_time TIME(0) NOT NULL DEFAULT '09:00',
    ADD COLUMN quiet_start TIME(0) NOT NULL DEFAULT '22:00',
    ADD COLUMN quiet_end TIME(0) NOT NULL DEFAULT '08:00',
    ADD COLUMN next_reminder_check_at TIMESTAMPTZ NOT NULL DEFAULT '-infinity',
    ADD CONSTRAINT ck_reminder_times CHECK (
        reminder_time < '24:00' AND quiet_start < '24:00' AND quiet_end < '24:00'
        AND EXTRACT(SECOND FROM reminder_time) = 0 AND EXTRACT(SECOND FROM quiet_start) = 0
        AND EXTRACT(SECOND FROM quiet_end) = 0
    );

ALTER TABLE notifications
    ADD COLUMN period_start DATE,
    ADD COLUMN period_end DATE,
    ADD COLUMN in_app BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN email_group_id UUID,
    ADD COLUMN email_state VARCHAR(20) NOT NULL DEFAULT 'NONE',
    ADD COLUMN email_attempts SMALLINT NOT NULL DEFAULT 0,
    ADD COLUMN email_due_at TIMESTAMPTZ,
    ADD COLUMN email_lease UUID,
    ADD COLUMN email_uncertain BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN clicked_at TIMESTAMPTZ,
    ADD COLUMN email_clicked_at TIMESTAMPTZ,
    ADD COLUMN attributed_at TIMESTAMPTZ,
    DROP CONSTRAINT ck_notifications_type,
    ADD CONSTRAINT ck_notifications_type CHECK (type IN (
        'WEEKLY_REPORT_READY','MONTHLY_REPORT_READY','GENERAL','WEEKLY_REPORT_AVAILABLE','MONTHLY_REPORT_AVAILABLE'
    )),
    DROP CONSTRAINT ck_notifications_report_required,
    ADD CONSTRAINT ck_notifications_report_required CHECK (
        type NOT IN ('WEEKLY_REPORT_READY','MONTHLY_REPORT_READY') OR report_id IS NOT NULL
    ),
    ADD CONSTRAINT ck_notifications_period CHECK (
        CASE type
            WHEN 'WEEKLY_REPORT_AVAILABLE' THEN period_start IS NOT NULL AND period_end IS NOT NULL
                AND EXTRACT(ISODOW FROM period_start) = 1 AND period_end = period_start + 6
            WHEN 'MONTHLY_REPORT_AVAILABLE' THEN period_start IS NOT NULL AND period_end IS NOT NULL
                AND EXTRACT(DAY FROM period_start) = 1
                AND period_end = (period_start + INTERVAL '1 month' - INTERVAL '1 day')::DATE
            ELSE period_start IS NULL AND period_end IS NULL
        END
    ),
    ADD CONSTRAINT ck_notifications_email CHECK (
        email_attempts BETWEEN 0 AND 3
        AND email_state IN ('NONE','PENDING','PROCESSING','ACCEPTED','RETRYABLE','FAILED','UNCERTAIN','SUPPRESSED')
        AND (email_state = 'PROCESSING') = (email_lease IS NOT NULL)
        AND (email_state IN ('PENDING','PROCESSING','RETRYABLE')) = (email_due_at IS NOT NULL)
        AND (email_state = 'NONE' OR email_group_id IS NOT NULL AND email_group_id = id)
    );

CREATE UNIQUE INDEX ux_notifications_report_period ON notifications (user_id, type, period_start) WHERE period_start IS NOT NULL;
CREATE INDEX ix_notifications_owner_recent ON notifications (user_id, created_at DESC, id DESC) WHERE period_start IS NOT NULL;
CREATE INDEX ix_notifications_email_due ON notifications (email_due_at, id) WHERE email_due_at IS NOT NULL;
CREATE INDEX ix_notifications_expiry ON notifications (created_at, id) WHERE period_start IS NOT NULL;
CREATE INDEX ix_notification_reminder_due ON user_preferences (next_reminder_check_at, user_id)
    WHERE (weekly_report_enabled OR monthly_report_enabled) AND (notifications_enabled OR email_reminders);

CREATE FUNCTION reset_notification_schedule() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF ROW(OLD.timezone, OLD.weekly_report_enabled, OLD.monthly_report_enabled, OLD.notifications_enabled,
           OLD.email_reminders, OLD.reminder_time, OLD.quiet_start, OLD.quiet_end)
       IS DISTINCT FROM
       ROW(NEW.timezone, NEW.weekly_report_enabled, NEW.monthly_report_enabled, NEW.notifications_enabled,
           NEW.email_reminders, NEW.reminder_time, NEW.quiet_start, NEW.quiet_end) THEN
        NEW.next_reminder_check_at := '-infinity';
    END IF;

    IF (OLD.email_reminders AND NOT NEW.email_reminders)
       OR (OLD.weekly_report_enabled AND NOT NEW.weekly_report_enabled)
       OR (OLD.monthly_report_enabled AND NOT NEW.monthly_report_enabled) THEN
        UPDATE notifications n SET email_state = CASE WHEN email_uncertain OR email_state = 'PROCESSING' THEN 'UNCERTAIN' ELSE 'SUPPRESSED' END,
            email_uncertain = email_uncertain OR email_state = 'PROCESSING', email_due_at = NULL, email_lease = NULL
        WHERE n.user_id = NEW.user_id AND n.email_state IN ('PENDING','RETRYABLE','PROCESSING')
          AND (NOT NEW.email_reminders OR EXISTS (
              SELECT 1 FROM notifications member WHERE member.user_id = n.user_id AND member.email_group_id = n.id
              AND ((NOT NEW.weekly_report_enabled AND member.type = 'WEEKLY_REPORT_AVAILABLE')
                OR (NOT NEW.monthly_report_enabled AND member.type = 'MONTHLY_REPORT_AVAILABLE'))
          ));
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_notification_preferences BEFORE UPDATE ON user_preferences
    FOR EACH ROW EXECUTE FUNCTION reset_notification_schedule();

CREATE FUNCTION clear_email_verification() RETURNS TRIGGER LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF NEW.email IS DISTINCT FROM OLD.email THEN
        NEW.email_verified_at := NULL;
        UPDATE notifications SET email_state = CASE WHEN email_uncertain OR email_state = 'PROCESSING' THEN 'UNCERTAIN' ELSE 'SUPPRESSED' END,
            email_uncertain = email_uncertain OR email_state = 'PROCESSING', email_due_at = NULL, email_lease = NULL
        WHERE user_id = NEW.id AND email_state IN ('PENDING','RETRYABLE','PROCESSING');
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_clear_email_verification BEFORE UPDATE OF email ON users
    FOR EACH ROW EXECUTE FUNCTION clear_email_verification();
