package com.mindreflect.notifications;

import java.time.LocalTime;

import com.mindreflect.notifications.NotificationSchedule.Settings;
import jakarta.validation.constraints.NotNull;

record NotificationPreferences(String timezone, boolean weekly, boolean monthly, boolean inApp, boolean email,
                               LocalTime deliveryTime, LocalTime quietStart, LocalTime quietEnd,
                               boolean emailVerified, boolean emailConfigured) {
    static NotificationPreferences view(Settings settings, boolean emailConfigured) {
        return new NotificationPreferences(settings.timezone(), settings.weekly(), settings.monthly(), settings.inApp(),
                settings.email(), settings.deliveryTime(), settings.quietStart(), settings.quietEnd(),
                settings.emailVerified(), emailConfigured);
    }

    record Change(@NotNull Boolean weekly, @NotNull Boolean monthly, @NotNull Boolean inApp, @NotNull Boolean email,
                  @NotNull LocalTime deliveryTime, @NotNull LocalTime quietStart, @NotNull LocalTime quietEnd) { }
}
