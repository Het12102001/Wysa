package com.mindreflect.browser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.TimeZone;

import com.mindreflect.MindReflectApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

public final class NotificationBrowserFixture {
    private NotificationBrowserFixture() { }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        new SpringApplicationBuilder(MindReflectApplication.class, BrowserTime.class).run(args);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class BrowserTime {
        @Bean @Primary Clock fixtureClock() {
            Path source = Path.of(System.getenv("NOTIFICATION_BROWSER_CLOCK_FILE"));
            return new FileClock(source, ZoneOffset.UTC);
        }
    }

    private static final class FileClock extends Clock {
        private final Path source;
        private final ZoneId zone;

        private FileClock(Path source, ZoneId zone) {
            this.source = source;
            this.zone = zone;
        }

        @Override public Instant instant() {
            try {
                return Instant.parse(Files.readString(source).strip());
            } catch (IOException failure) {
                throw new IllegalStateException("Notification browser clock is unavailable.", failure);
            }
        }

        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return new FileClock(source, zone); }
    }
}
