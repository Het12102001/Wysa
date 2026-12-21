package com.mindreflect.notifications;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mindreflect.reports.ReportDeliveryAccess.Cadence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class NotificationEmailProvider {
    enum Outcome { ACCEPTED, RETRYABLE, FAILED, UNCERTAIN }

    record Item(UUID id, Cadence cadence) { }

    record Message(UUID key, String recipient, List<Item> items) {
        @Override public String toString() { return "NotificationEmail[redacted]"; }
    }

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json;
    private final URI endpoint;
    private final String publicOrigin;
    private final String key;
    private final String from;
    private final boolean mock;

    NotificationEmailProvider(ObjectMapper json, Environment environment,
            @Value("${app.notifications.email-mode}") String mode,
            @Value("${app.notifications.email-key}") String key,
            @Value("${app.notifications.email-from}") String from,
            @Value("${app.notifications.mock-endpoint}") String mockEndpoint,
            @Value("${app.notifications.public-origin}") String origin) {
        this.json = json;
        this.key = key;
        this.from = from;
        this.mock = mode.equals("mock") && environment.acceptsProfiles(Profiles.of("dev | auth-test"))
                && !environment.acceptsProfiles(Profiles.of("prod"));
        var web = uri(origin);
        boolean validOrigin = web != null && web.getPath() != null
                && (web.getPath().isEmpty() || web.getPath().equals("/"))
                && web.getQuery() == null && web.getFragment() == null && web.getUserInfo() == null;
        this.publicOrigin = validOrigin ? web.getScheme() + "://" + web.getAuthority() : "";
        if (mock && validOrigin && local(web) && local(uri(mockEndpoint))) {
            endpoint = uri(mockEndpoint);
        } else if (mode.equals("resend") && validOrigin && "https".equals(web.getScheme())
                && !local(web) && !key.isBlank() && !from.isBlank()) {
            endpoint = URI.create("https://api.resend.com/emails");
        } else {
            endpoint = null;
        }
    }

    public boolean configured() { return endpoint != null; }
    public boolean mockMode() { return mock; }
    boolean accepts(String address) { return configured() && (!mock || address.toLowerCase(java.util.Locale.ROOT).endsWith(".test")); }

    Outcome send(Message email) {
        String subject = email.items().size() == 1 ? Notification.title(email.items().getFirst().cadence())
                : "Your wellness reflections are available";
        var body = new StringBuilder(subject).append("\n\nTake a moment to reflect whenever you’re ready.\n");
        for (var item : email.items()) {
            body.append("\n").append(item.cadence() == Cadence.WEEKLY ? "View weekly reflection: " : "View monthly reflection: ")
                    .append(publicOrigin).append("/notifications?open=").append(item.id()).append("&channel=email\n");
        }
        body.append("\nManage or turn off report emails: ").append(publicOrigin).append("/settings#notification-preferences");
        return sendEmail(email.recipient(), "report-reminder/" + email.key(), subject, body.toString());
    }

    public boolean sendVerification(String recipient, UUID deliveryId, String token) {
        String link = publicOrigin + "/verify-email#token=" + token;
        return sendEmail(recipient, "verify-email/" + deliveryId, "Verify your MindReflect email",
                "Confirm your email address using this link within 24 hours:\n\n" + link
                        + "\n\nYou can ignore this email if you did not request it.") == Outcome.ACCEPTED;
    }

    public boolean sendPasswordReset(String recipient, UUID deliveryId, String token) {
        String link = publicOrigin + "/reset-password#token=" + token;
        return sendEmail(recipient, "password-reset/" + deliveryId, "Reset your MindReflect password",
                "Choose a new password using this link within 30 minutes:\n\n" + link
                        + "\n\nYou can ignore this email if you did not request it.") == Outcome.ACCEPTED;
    }

    private Outcome sendEmail(String recipient, String idempotencyKey, String subject, String body) {
        if (!accepts(recipient)) return Outcome.FAILED;
        var builder = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json").header("Idempotency-Key", idempotencyKey);
        if (!mock) builder.header("Authorization", "Bearer " + key);
        var data = Map.of("from", mock ? "reminders@example.test" : from,
                "to", List.of(recipient), "subject", subject, "text", body);
        try {
            var request = builder.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(data))).build();
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status >= 200 && status < 300) return Outcome.ACCEPTED;
            if (status >= 500) return Outcome.UNCERTAIN;
            if (status == 408 || status == 429) return Outcome.RETRYABLE;
            if (status == 409) return Outcome.UNCERTAIN;
            return Outcome.FAILED;
        } catch (IOException failure) {
            return Outcome.UNCERTAIN;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Outcome.UNCERTAIN;
        }
    }

    private static URI uri(String text) {
        try {
            var value = URI.create(text);
            return value.getHost() == null ? null : value;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static boolean local(URI uri) {
        return uri != null && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                && List.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost());
    }
}
