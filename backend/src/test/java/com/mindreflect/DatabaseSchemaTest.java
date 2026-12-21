package com.mindreflect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@ActiveProfiles({"dev", "auth-test"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class DatabaseSchemaTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);
    private static final String INSERT_REPORT = """
            INSERT INTO reports (user_id, report_type, period_start, period_end, timezone)
            VALUES (?, ?, ?, ?, 'UTC')
            RETURNING id
            """;
    private static final String INSERT_INSIGHT = """
            INSERT INTO chat_insights (conversation_id, source_message_id, model_version, prompt_version)
            VALUES (?, ?, 'test-model', 'test-prompt')
            RETURNING id
            """;
    private static final String INSERT_NOTIFICATION = """
            INSERT INTO notifications (user_id, report_id, type, title, message)
            VALUES (?, ?, ?, 'Reflection ready', 'Your reflection is ready.')
            RETURNING id
            """;
    private static final String INSERT_FEEDBACK = """
            INSERT INTO report_feedback (user_id, report_id, helpfulness_rating)
            VALUES (?, ?, ?)
            RETURNING id
            """;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");

    @Autowired
    private DataSource dataSource;

    private Connection connection;

    @BeforeEach
    void beginTransaction() throws SQLException {
        connection = dataSource.getConnection();
        connection.setAutoCommit(false);
    }

    @AfterEach
    void rollbackFixtures() throws SQLException {
        if (connection != null) {
            try (Connection fixtureConnection = connection) {
                fixtureConnection.rollback();
            }
        }
    }

    @Test
    void createsExactlyTheApprovedTablesAndColumns() throws SQLException {
        assertThat(query(String.class, """
                SELECT table_name || ': ' || string_agg(column_name, ' ' ORDER BY ordinal_position)
                FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name <> 'flyway_schema_history'
                GROUP BY table_name
                ORDER BY table_name
                """)).containsExactly(
                "admin_audit: id actor_id target_id action reason outcome occurred_at",
                "analytics_activity: subject day feature first_at last_at uses",
                "analytics_operations: id kind scope event outcome channel occurred_at latency_ms",
                "analytics_report_periods: subject cadence period_start observed_at opened_at engaged_at feedback_at returned_at generated_at statistics_at "
                        + "ai_eligible_at ai_requested_at ai_completed_at ai_viewed_at",
                "chat_insights: id conversation_id source_message_id emotions themes positive_moments challenges summary model_version prompt_version created_at "
                        + "analysis_state schema_version source_at input_complete coping_strategies goals evidence_quality lease_id lease_until failure_code",
                "consent_events: id user_id consent_type policy_version granted created_at",
                "conversations: id user_id title status created_at updated_at",
                "email_verifications: user_id email token_hash issued_at expires_at",
                "messages: id conversation_id sender content created_at",
                "mood_entries: id user_id mood_score mood_label note entry_date created_at updated_at",
                "notifications: id user_id report_id type title message is_read created_at read_at period_start period_end in_app email_group_id "
                        + "email_state email_attempts email_due_at email_lease email_uncertain clicked_at email_clicked_at attributed_at attributed_channel",
                "password_resets: user_id email token_hash issued_at expires_at",
                "refresh_tokens: id user_id token_hash token_family_id expires_at revoked_at replaced_by_token_id created_at",
                "report_feedback: id report_id user_id helpfulness_rating is_accurate feedback created_at updated_at",
                "reports: id user_id report_type period_start period_end timezone title summary mood_trends key_themes achievements challenges "
                        + "recommendations statistics status model_version prompt_version retry_count next_retry_at processing_started_at "
                        + "processing_token error_code generated_at opened_at completed_at created_at updated_at "
                        + "schema_version source_fingerprint includes_conversations source_conversations narrative returned_at comparison_viewed_at",
                "user_preferences: id user_id timezone weekly_report_enabled monthly_report_enabled notifications_enabled created_at updated_at "
                        + "email_reminders reminder_time quiet_start quiet_end next_reminder_check_at analytics_enabled_at",
                "users: id name email password_hash role is_active created_at updated_at email_verified_at analytics_subject sessions_invalid_before");

        assertThat(query(String.class, """
                SELECT column_name
                FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name <> 'flyway_schema_history' AND (
                    (column_name = 'id' AND
                        (data_type <> 'uuid' OR is_nullable <> 'NO' OR column_default IS DISTINCT FROM 'gen_random_uuid()'))
                    OR (column_name LIKE '%_at' AND data_type <> 'timestamp with time zone')
                    OR (column_name IN ('period_start', 'period_end', 'entry_date') AND data_type <> 'date')
                )
                """)).isEmpty();
        assertThat(value(Long.class, """
                SELECT count(*) FROM information_schema.table_constraints
                WHERE constraint_schema = current_schema() AND constraint_type = 'PRIMARY KEY'
                  AND table_name <> 'flyway_schema_history'
                """)).isEqualTo(17L);
    }

    @Test
    void createsTheLookupAndPartialUniqueIndexes() throws SQLException {
        assertThat(query(String.class, """
                SELECT indexname FROM pg_indexes
                WHERE schemaname = current_schema() AND tablename <> 'flyway_schema_history'
                """)).contains(
                "ux_users_lower_email", "ix_refresh_tokens_user", "ix_refresh_tokens_family",
                "ix_refresh_tokens_expiration", "ix_conversations_user_updated",
                "ix_messages_conversation_created", "ix_chat_insights_conversation_created",
                "ix_reports_user_type_period_start", "ix_reports_status_next_retry",
                "ix_reports_status_processing_started", "ux_notifications_report_ready",
                "ix_notifications_user_read_created", "ix_report_feedback_user", "ux_notifications_report_period",
                "ix_notification_reminder_due", "ix_notifications_email_due",
                "ix_consent_events_user_type_created");
        assertThat(query(String.class, """
                SELECT indexname FROM pg_indexes
                WHERE schemaname = current_schema() AND tablename = 'mood_entries'
                """)).containsExactlyInAnyOrder("pk_mood_entries", "uq_mood_entries_user_date");
    }

    @Test
    void rejectsDuplicateEmailsAndInvalidAccountFields() throws SQLException {
        insertUser("Account@example.test");
        reject("23505", "ux_users_lower_email", """
                INSERT INTO users (name, email, password_hash)
                VALUES ('Synthetic user', 'account@EXAMPLE.TEST', repeat('a', 64))
                """);
        reject("23514", "ck_users_name_not_blank", """
                INSERT INTO users (name, email, password_hash) VALUES (?, 'blank@example.test', repeat('a', 64))
                """, " \t\n");
        reject("23514", "ck_users_email_not_blank", """
                INSERT INTO users (name, email, password_hash) VALUES ('Synthetic user', ' ', repeat('a', 64))
                """);
        reject("23514", "ck_users_password_hash_not_blank", """
                INSERT INTO users (name, email, password_hash) VALUES ('Synthetic user', 'hash@example.test', ' ')
                """);
        reject("23514", "ck_users_role", """
                INSERT INTO users (name, email, password_hash, role)
                VALUES ('Synthetic user', 'role@example.test', repeat('a', 64), 'UNKNOWN')
                """);
    }

    @Test
    void enforcesOnePreferencesRecordForAnExistingUser() throws SQLException {
        UUID user = insertUser();
        assertThat(value(String.class, "INSERT INTO user_preferences (user_id) VALUES (?) RETURNING timezone", user))
                .isEqualTo("UTC");
        reject("23505", "uq_user_preferences_user", "INSERT INTO user_preferences (user_id) VALUES (?)", user);
        reject("23503", "fk_user_preferences_user", "INSERT INTO user_preferences (user_id) VALUES (?)", UUID.randomUUID());
    }

    @Test
    void enforcesOneMoodPerDayAndMatchingScoresAndLabels() throws SQLException {
        UUID user = insertUser();
        execute("INSERT INTO mood_entries (user_id, entry_date, mood_score, mood_label) VALUES (?, ?, 3, 'NEUTRAL')",
                user, MONDAY);
        reject("23505", "uq_mood_entries_user_date",
                "INSERT INTO mood_entries (user_id, entry_date, mood_score, mood_label) VALUES (?, ?, 4, 'GOOD')",
                user, MONDAY);
        reject("23514", null,
                "INSERT INTO mood_entries (user_id, entry_date, mood_score, mood_label) VALUES (?, ?, 6, 'GOOD')",
                user, MONDAY.plusDays(1));
        reject("23514", "ck_mood_entries_label",
                "INSERT INTO mood_entries (user_id, entry_date, mood_score, mood_label) VALUES (?, ?, 1, 'GOOD')",
                user, MONDAY.plusDays(1));
    }

    @Test
    void enforcesReportIdentityAndCalendarBoundaries() throws SQLException {
        UUID user = insertUser();
        insertReport(user);
        reject("23505", "uq_reports_user_period", INSERT_REPORT, user, "WEEKLY", MONDAY, MONDAY.plusDays(6));
        reject("23514", "ck_reports_period_order", INSERT_REPORT, user, "WEEKLY", MONDAY, MONDAY.minusDays(1));
        reject("23514", "ck_reports_weekly_period", INSERT_REPORT, user, "WEEKLY", MONDAY, MONDAY.plusDays(7));
        reject("23514", "ck_reports_weekly_period", INSERT_REPORT, user, "WEEKLY", MONDAY.plusDays(1), MONDAY.plusDays(7));
        reject("23514", "ck_reports_monthly_period", INSERT_REPORT, user, "MONTHLY",
                LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 28));
        reject("23514", "ck_reports_monthly_period", INSERT_REPORT, user, "MONTHLY",
                LocalDate.of(2028, 2, 2), LocalDate.of(2028, 2, 29));
        assertThat(value(UUID.class, INSERT_REPORT, user, "MONTHLY", LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29)))
                .isNotNull();
        reject("23514", "ck_reports_type", INSERT_REPORT, user, "DAILY", MONDAY, MONDAY);
    }

    @Test
    void requiresReportStatusMetadataAndValidCompletionTiming() throws SQLException {
        UUID report = insertReport(insertUser());
        reject("23514", "ck_reports_status", "UPDATE reports SET status = 'READY' WHERE id = ?", report);
        reject("23514", "ck_reports_retry_count", "UPDATE reports SET retry_count = -1 WHERE id = ?", report);
        reject("23514", "ck_reports_processing_claim",
                "UPDATE reports SET status = 'PROCESSING', processing_started_at = now() WHERE id = ?", report);
        reject("23514", "ck_reports_completed_payload",
                "UPDATE reports SET status = 'COMPLETED', generated_at = now() WHERE id = ?", report);
        reject("23514", "ck_reports_completion_order", "UPDATE reports SET completed_at = now() WHERE id = ?", report);
        reject("23514", "ck_reports_completion_order",
                "UPDATE reports SET opened_at = now(), completed_at = now() - INTERVAL '1 second' WHERE id = ?", report);
        assertThat(execute("""
                UPDATE reports SET status = 'PROCESSING', processing_started_at = now(), processing_token = gen_random_uuid()
                WHERE id = ?
                """, report)).isEqualTo(1);
        assertThat(execute("""
                UPDATE reports SET status = 'COMPLETED', generated_at = now(), title = 'Reflection', summary = 'Synthetic summary'
                WHERE id = ?
                """, report)).isEqualTo(1);
    }

    @Test
    void validatesReportAndInsightJsonShapes() throws SQLException {
        UUID user = insertUser();
        UUID report = insertReport(user);
        UUID conversation = insertConversation(user);
        UUID insight = value(UUID.class, INSERT_INSIGHT, conversation, insertMessage(conversation));

        for (String field : List.of("mood_trends", "key_themes", "achievements", "challenges", "recommendations")) {
            assertThat(value(String.class, "SELECT jsonb_typeof(" + field + ") FROM reports WHERE id = ?", report))
                    .isEqualTo("array");
            reject("23514", "ck_reports_json_arrays", "UPDATE reports SET " + field + " = '{}'::jsonb WHERE id = ?", report);
        }
        assertThat(value(String.class, "SELECT jsonb_typeof(statistics) FROM reports WHERE id = ?", report)).isEqualTo("object");
        reject("23514", "ck_reports_statistics_object", "UPDATE reports SET statistics = '[]'::jsonb WHERE id = ?", report);

        for (String field : List.of("emotions", "themes", "positive_moments", "challenges")) {
            assertThat(value(String.class, "SELECT jsonb_typeof(" + field + ") FROM chat_insights WHERE id = ?", insight))
                    .isEqualTo("array");
            reject("23514", "ck_chat_insights_json_arrays",
                    "UPDATE chat_insights SET " + field + " = 'null'::jsonb WHERE id = ?", insight);
        }
    }

    @Test
    void enforcesMessageAndInsightConversationOwnership() throws SQLException {
        UUID user = insertUser();
        UUID conversation = insertConversation(user);
        UUID otherConversation = insertConversation(user);
        UUID message = insertMessage(conversation);

        reject("23503", "fk_messages_conversation",
                "INSERT INTO messages (conversation_id, sender, content) VALUES (?, 'USER', 'Synthetic message')", UUID.randomUUID());
        reject("23514", "ck_messages_content_not_blank",
                "INSERT INTO messages (conversation_id, sender, content) VALUES (?, 'USER', ?)", conversation, " \t\n");
        reject("23514", "ck_messages_sender",
                "INSERT INTO messages (conversation_id, sender, content) VALUES (?, 'UNKNOWN', 'Synthetic message')", conversation);
        reject("23503", "fk_chat_insights_source_message", INSERT_INSIGHT, otherConversation, message);
        value(UUID.class, INSERT_INSIGHT, conversation, message);
        reject("23505", "uq_chat_insights_source_message", INSERT_INSIGHT, conversation, message);
    }

    @Test
    void protectsReportOwnershipAndFeedbackUniqueness() throws SQLException {
        UUID owner = insertUser();
        UUID otherUser = insertUser();
        UUID report = insertReport(owner);
        reject("23503", "fk_notifications_report", INSERT_NOTIFICATION, otherUser, report, "WEEKLY_REPORT_READY");
        reject("23503", "fk_report_feedback_report", INSERT_FEEDBACK, otherUser, report, 4);
        reject("23514", "ck_report_feedback_helpfulness", INSERT_FEEDBACK, owner, report, 0);
        reject("23514", "ck_report_feedback_helpfulness", INSERT_FEEDBACK, owner, report, 6);
        value(UUID.class, INSERT_FEEDBACK, owner, report, 4);
        reject("23505", "uq_report_feedback_report", INSERT_FEEDBACK, owner, report, 5);
    }

    @Test
    void deduplicatesReportReadyNotificationsAndValidatesReadState() throws SQLException {
        UUID owner = insertUser();
        UUID report = insertReport(owner);
        UUID notification = value(UUID.class, INSERT_NOTIFICATION, owner, report, "WEEKLY_REPORT_READY");
        reject("23505", "ux_notifications_report_ready", INSERT_NOTIFICATION, owner, report, "WEEKLY_REPORT_READY");
        reject("23514", "ck_notifications_report_required", INSERT_NOTIFICATION, owner, null, "MONTHLY_REPORT_READY");
        reject("23514", "ck_notifications_read_state", "UPDATE notifications SET is_read = TRUE WHERE id = ?", notification);
        reject("23514", "ck_notifications_read_state", "UPDATE notifications SET read_at = now() WHERE id = ?", notification);
        assertThat(execute("UPDATE notifications SET is_read = TRUE, read_at = now() WHERE id = ?", notification)).isEqualTo(1);
        value(UUID.class, INSERT_NOTIFICATION, owner, null, "GENERAL");
        value(UUID.class, INSERT_NOTIFICATION, owner, report, "GENERAL");
        value(UUID.class, INSERT_NOTIFICATION, owner, report, "GENERAL");
    }

    @Test
    void keepsTokenReplacementsWithTheSameOwnerAndFamily() throws SQLException {
        UUID user = insertUser();
        UUID otherUser = insertUser();
        UUID family = UUID.randomUUID();
        UUID token = insertToken(user, family, "a");
        UUID replacement = insertToken(user, family, "b");
        UUID otherFamilyToken = insertToken(user, UUID.randomUUID(), "c");
        UUID otherUserToken = insertToken(otherUser, family, "d");
        String replace = "UPDATE refresh_tokens SET replaced_by_token_id = ? WHERE id = ?";

        reject("23505", "uq_refresh_tokens_hash", """
                INSERT INTO refresh_tokens (user_id, token_family_id, token_hash, expires_at)
                VALUES (?, ?, repeat('a', 64), now() + INTERVAL '1 day')
                """, otherUser, family);
        reject("23514", "ck_refresh_tokens_not_self_replaced", replace, token, token);
        reject("23503", "fk_refresh_tokens_replacement", replace, otherFamilyToken, token);
        reject("23503", "fk_refresh_tokens_replacement", replace, otherUserToken, token);
        reject("23514", "ck_refresh_tokens_expiration", "UPDATE refresh_tokens SET expires_at = created_at WHERE id = ?", token);
        reject("23514", "ck_refresh_tokens_revocation",
                "UPDATE refresh_tokens SET revoked_at = created_at - INTERVAL '1 second' WHERE id = ?", token);

        execute(replace, replacement, token);
        assertThat(value(UUID.class, "SELECT replaced_by_token_id FROM refresh_tokens WHERE id = ?", token)).isEqualTo(replacement);
        execute("DELETE FROM refresh_tokens WHERE id = ?", replacement);
        assertThat(value(UUID.class, "SELECT replaced_by_token_id FROM refresh_tokens WHERE id = ?", token)).isNull();
        assertThat(value(UUID.class, "SELECT user_id FROM refresh_tokens WHERE id = ?", token)).isEqualTo(user);
        assertThat(value(UUID.class, "SELECT token_family_id FROM refresh_tokens WHERE id = ?", token)).isEqualTo(family);
    }

    @Test
    void cascadesUserDeletionAcrossAllOwnedTables() throws SQLException {
        UUID user = insertUser();
        UUID unrelatedUser = insertUser();
        UUID conversation = insertConversation(user);
        UUID message = insertMessage(conversation);
        UUID report = insertReport(user);
        UUID family = UUID.randomUUID();
        UUID firstToken = insertToken(user, family, "a");
        UUID nextToken = insertToken(user, family, "b");
        execute("UPDATE refresh_tokens SET replaced_by_token_id = ? WHERE id = ?", nextToken, firstToken);
        execute("INSERT INTO user_preferences (user_id) VALUES (?)", user);
        execute("INSERT INTO mood_entries (user_id, entry_date, mood_score, mood_label) VALUES (?, ?, 3, 'NEUTRAL')", user, MONDAY);
        value(UUID.class, INSERT_INSIGHT, conversation, message);
        value(UUID.class, INSERT_NOTIFICATION, user, report, "WEEKLY_REPORT_READY");
        value(UUID.class, INSERT_FEEDBACK, user, report, 5);
        execute("INSERT INTO consent_events (user_id, consent_type, policy_version, granted) VALUES (?, 'AI_PROCESSING', 'v1', TRUE)", user);

        execute("DELETE FROM users WHERE id = ?", user);
        for (String table : List.of("user_preferences", "refresh_tokens", "conversations", "mood_entries",
                "reports", "notifications", "report_feedback", "consent_events")) {
            assertThat(value(Long.class, "SELECT count(*) FROM " + table + " WHERE user_id = ?", user))
                    .as("remaining rows in %s", table).isZero();
        }
        assertThat(value(Long.class, "SELECT count(*) FROM messages WHERE conversation_id = ?", conversation)).isZero();
        assertThat(value(Long.class, "SELECT count(*) FROM chat_insights WHERE conversation_id = ?", conversation)).isZero();
        assertThat(value(UUID.class, "SELECT id FROM users WHERE id = ?", unrelatedUser)).isEqualTo(unrelatedUser);
    }

    @Test
    void cascadesConversationAndSourceMessageDeletion() throws SQLException {
        UUID conversation = insertConversation(insertUser());
        UUID message = insertMessage(conversation);
        value(UUID.class, INSERT_INSIGHT, conversation, message);
        execute("DELETE FROM messages WHERE id = ?", message);
        assertThat(value(Long.class, "SELECT count(*) FROM chat_insights WHERE source_message_id = ?", message)).isZero();

        value(UUID.class, INSERT_INSIGHT, conversation, insertMessage(conversation));
        execute("DELETE FROM conversations WHERE id = ?", conversation);
        assertThat(value(Long.class, "SELECT count(*) FROM messages WHERE conversation_id = ?", conversation)).isZero();
        assertThat(value(Long.class, "SELECT count(*) FROM chat_insights WHERE conversation_id = ?", conversation)).isZero();
    }

    @Test
    void cascadesReportDeletionToNotificationsAndFeedback() throws SQLException {
        UUID user = insertUser();
        UUID report = insertReport(user);
        value(UUID.class, INSERT_NOTIFICATION, user, report, "WEEKLY_REPORT_READY");
        value(UUID.class, INSERT_FEEDBACK, user, report, 5);
        UUID general = value(UUID.class, INSERT_NOTIFICATION, user, null, "GENERAL");

        execute("DELETE FROM reports WHERE id = ?", report);
        assertThat(value(Long.class, "SELECT count(*) FROM notifications WHERE report_id = ?", report)).isZero();
        assertThat(value(Long.class, "SELECT count(*) FROM report_feedback WHERE report_id = ?", report)).isZero();
        assertThat(value(UUID.class, "SELECT id FROM notifications WHERE id = ?", general)).isEqualTo(general);
    }

    @Test
    void maintainsUpdatedAtOnAllMutableTimestampedTables() throws SQLException {
        UUID user = insertUser();
        UUID report = insertReport(user);
        execute("INSERT INTO user_preferences (user_id) VALUES (?)", user);
        insertConversation(user);
        execute("INSERT INTO mood_entries (user_id, entry_date, mood_score, mood_label) VALUES (?, ?, 3, 'NEUTRAL')", user, MONDAY);
        value(UUID.class, INSERT_FEEDBACK, user, report, 5);
        OffsetDateTime requestedTime = OffsetDateTime.parse("2000-01-01T00:00:00Z");

        assertUpdatedAt("users", "id", user, requestedTime);
        for (String table : List.of("user_preferences", "conversations", "mood_entries", "reports", "report_feedback")) {
            assertUpdatedAt(table, "user_id", user, requestedTime);
        }
    }

    @Test
    void runtimeConsentGrantsAllowAppendAndAccountCascadeWithoutEditingHistory() throws SQLException {
        UUID user = insertUser();
        execute("CREATE ROLE consent_test_runtime NOLOGIN");
        execute("GRANT USAGE ON SCHEMA public TO consent_test_runtime");
        execute("GRANT SELECT, INSERT ON consent_events TO consent_test_runtime");
        execute("GRANT SELECT (id), DELETE ON users TO consent_test_runtime");
        execute("SET LOCAL ROLE consent_test_runtime");
        execute("""
                INSERT INTO consent_events (user_id, consent_type, policy_version, granted)
                VALUES (?, 'AI_PROCESSING', 'v1', TRUE), (?, 'AI_PROCESSING', 'v1', FALSE)
                """, user, user);
        reject("42501", null, "UPDATE consent_events SET granted = FALSE WHERE user_id = ?", user);
        reject("42501", null, "DELETE FROM consent_events WHERE user_id = ?", user);
        execute("DELETE FROM users WHERE id = ?", user);
        assertThat(value(Long.class, "SELECT count(*) FROM consent_events WHERE user_id = ?", user)).isZero();
    }

    @Test
    void validatesFlywayHistoryAfterApplicationRestarts() throws SQLException {
        String history = "SELECT version || ':' || success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank";
        assertThat(query(String.class, history)).containsExactly("1:true", "2:true", "3:true", "4:true", "5:true", "6:true", "7:true", "8:true");
        Long originalTable = value(Long.class, "SELECT 'users'::regclass::oid::bigint");

        try (var restarted = new SpringApplicationBuilder(MindReflectApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("dev", "auth-test")
                .run("--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword())) {
            assertThat(restarted.getBean(Flyway.class).validateWithResult().validationSuccessful).isTrue();
        }
        assertThat(query(String.class, history)).containsExactly("1:true", "2:true", "3:true", "4:true", "5:true", "6:true", "7:true", "8:true");
        assertThat(value(Long.class, "SELECT 'users'::regclass::oid::bigint")).isEqualTo(originalTable);
    }

    @Test
    void runsFlywayWithAPreprovisionedPrivateSchema() throws SQLException {
        try (var admin = dataSource.getConnection(); var statement = admin.createStatement()) {
            statement.execute("CREATE SCHEMA mindreflect");
        }
        Flyway privateSchema = Flyway.configure()
                .dataSource(dataSource)
                .defaultSchema("mindreflect")
                .createSchemas(false)
                .cleanDisabled(true)
                .load();

        assertThat(privateSchema.migrate().migrationsExecuted).isEqualTo(8);
        assertThat(privateSchema.validateWithResult().validationSuccessful).isTrue();
        assertThat(privateSchema.migrate().migrationsExecuted).isZero();
        assertThat(value(Long.class, """
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'mindreflect' AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history'
                """)).isEqualTo(17L);
        UUID user = value(UUID.class, """
                INSERT INTO mindreflect.users (name, email, password_hash)
                VALUES ('Synthetic user', 'private@example.test', repeat('a', 64))
                RETURNING id
                """);
        assertThat(execute("UPDATE mindreflect.users SET name = 'Updated synthetic user' WHERE id = ?", user)).isEqualTo(1);
    }

    @Test
    void upgradesV6AfterARolledBackMigrationAndStartsWithExistingData() throws SQLException {
        String schema = "hardening_upgrade";
        var previous = Flyway.configure().dataSource(dataSource).defaultSchema(schema).target("6").load();
        assertThat(previous.migrate().migrationsExecuted).isEqualTo(6);
        UUID owner;
        try (var admin = dataSource.getConnection(); var sql = admin.createStatement()) {
            try (var row = sql.executeQuery("""
                    INSERT INTO hardening_upgrade.users (name, email, password_hash, email_verified_at)
                    VALUES ('Synthetic Previous Account', 'upgrade@example.test', repeat('a', 60), now()) RETURNING id
                    """)) {
                assertThat(row.next()).isTrue();
                owner = row.getObject(1, UUID.class);
            }
            sql.execute("CREATE TABLE hardening_upgrade.email_verifications (migration_test boolean)");
        }
        var latest = Flyway.configure().dataSource(dataSource).defaultSchema(schema).load();
        assertThatThrownBy(latest::migrate).isInstanceOf(org.flywaydb.core.api.FlywayException.class);
        assertThat(value(String.class, "SELECT to_regclass('hardening_upgrade.ix_refresh_tokens_active_family')::text")).isNull();
        assertThat(value(Long.class, "SELECT count(*) FROM hardening_upgrade.flyway_schema_history WHERE version = '7'")).isZero();

        try (var admin = dataSource.getConnection(); var sql = admin.createStatement()) {
            sql.execute("DROP TABLE hardening_upgrade.email_verifications");
        }
        try (var restarted = new SpringApplicationBuilder(MindReflectApplication.class)
                .web(WebApplicationType.NONE).profiles("dev", "auth-test")
                .run("--spring.datasource.url=" + postgres.getJdbcUrl() + "&currentSchema=" + schema,
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--spring.flyway.default-schema=" + schema,
                        "--spring.jpa.properties.hibernate.default_schema=" + schema)) {
            assertThat(restarted.getBean(Flyway.class).validateWithResult().validationSuccessful).isTrue();
        }
        assertThat(value(String.class, "SELECT email FROM hardening_upgrade.users WHERE id = ? AND email_verified_at IS NOT NULL", owner))
                .isEqualTo("upgrade@example.test");
        assertThat(value(Long.class, "SELECT count(*) FROM hardening_upgrade.flyway_schema_history WHERE version = '7' AND success")).isEqualTo(1L);
    }

    private UUID insertUser() throws SQLException {
        return insertUser(UUID.randomUUID() + "@example.test");
    }

    private UUID insertUser(String email) throws SQLException {
        return value(UUID.class, """
                INSERT INTO users (name, email, password_hash) VALUES ('Synthetic user', ?, repeat('a', 64)) RETURNING id
                """, email);
    }

    private UUID insertConversation(UUID user) throws SQLException {
        return value(UUID.class, "INSERT INTO conversations (user_id) VALUES (?) RETURNING id", user);
    }

    private UUID insertMessage(UUID conversation) throws SQLException {
        return value(UUID.class, """
                INSERT INTO messages (conversation_id, sender, content) VALUES (?, 'USER', 'Synthetic message') RETURNING id
                """, conversation);
    }

    private UUID insertReport(UUID user) throws SQLException {
        return value(UUID.class, INSERT_REPORT, user, "WEEKLY", MONDAY, MONDAY.plusDays(6));
    }

    private UUID insertToken(UUID user, UUID family, String hashCharacter) throws SQLException {
        return value(UUID.class, """
                INSERT INTO refresh_tokens (user_id, token_family_id, token_hash, expires_at)
                VALUES (?, ?, repeat(?, 64), now() + INTERVAL '1 day')
                RETURNING id
                """, user, family, hashCharacter);
    }

    private void assertUpdatedAt(String table, String key, UUID id, OffsetDateTime requestedTime) throws SQLException {
        OffsetDateTime updatedAt = value(OffsetDateTime.class,
                "UPDATE " + table + " SET updated_at = ? WHERE " + key + " = ? RETURNING updated_at", requestedTime, id);
        assertThat(updatedAt).as("%s updated_at", table).isAfter(requestedTime);
    }

    private void reject(String sqlState, String constraint, String sql, Object... arguments) throws SQLException {
        var savepoint = connection.setSavepoint();
        try {
            assertThatThrownBy(() -> execute(sql, arguments))
                    .isInstanceOfSatisfying(PSQLException.class, error -> {
                        assertThat(error.getSQLState()).isEqualTo(sqlState);
                        if (constraint != null) {
                            assertThat(error.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
                        }
                    });
        } finally {
            connection.rollback(savepoint);
            connection.releaseSavepoint(savepoint);
        }
    }

    private int execute(String sql, Object... arguments) throws SQLException {
        try (var statement = prepare(sql, arguments)) {
            statement.execute();
            return statement.getUpdateCount();
        }
    }

    private <T> T value(Class<T> type, String sql, Object... arguments) throws SQLException {
        List<T> rows = query(type, sql, arguments);
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }

    private <T> List<T> query(Class<T> type, String sql, Object... arguments) throws SQLException {
        try (var statement = prepare(sql, arguments); var result = statement.executeQuery()) {
            List<T> rows = new ArrayList<>();
            while (result.next()) {
                rows.add(result.getObject(1, type));
            }
            return rows;
        }
    }

    private PreparedStatement prepare(String sql, Object[] arguments) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        for (int index = 0; index < arguments.length; index++) {
            statement.setObject(index + 1, arguments[index]);
        }
        return statement;
    }
}
