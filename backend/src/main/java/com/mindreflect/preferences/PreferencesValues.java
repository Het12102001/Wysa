package com.mindreflect.preferences;

import com.mindreflect.users.UserPreferences;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record PreferencesValues(
        @NotBlank(message = "Choose a timezone.")
        @Size(max = 64, message = "Choose a valid IANA timezone.")
        String timezone,
        @NotNull(message = "Specify the weekly report preference.")
        Boolean weeklyReportEnabled,
        @NotNull(message = "Specify the monthly report preference.")
        Boolean monthlyReportEnabled,
        @NotNull(message = "Specify the notification preference.")
        Boolean notificationsEnabled
) {
    static PreferencesValues of(UserPreferences preferences) {
        return new PreferencesValues(preferences.getTimezone(), preferences.isWeeklyReportEnabled(),
                preferences.isMonthlyReportEnabled(), preferences.isNotificationsEnabled());
    }
}
