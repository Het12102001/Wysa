package com.mindreflect.preferences;

import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mindreflect.users.User;
import com.mindreflect.users.UserPreferences;
import com.mindreflect.users.UserPreferencesRepository;
import com.mindreflect.users.UserRepository;
import com.mindreflect.web.ApiRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PreferencesService {

    private static final Set<String> TIMEZONES = ZoneId.getAvailableZoneIds();
    private static final PreferencesValues DEFAULTS = new PreferencesValues("UTC", true, true, true);

    private final UserRepository users;
    private final UserPreferencesRepository preferences;

    PreferencesService(UserRepository users, UserPreferencesRepository preferences) {
        this.users = users;
        this.preferences = preferences;
    }

    @Transactional(readOnly = true)
    public PreferencesValues get(UUID userId) {
        User user = users.findByIdAndActiveTrue(userId).orElseThrow(ApiRequestException::authenticationRequired);
        return preferences.findByUserId(user.getId()).map(PreferencesValues::of).orElse(DEFAULTS);
    }

    @Transactional
    public PreferencesValues update(UUID userId, PreferencesValues request) {
        validateTimezone(request.timezone());
        UserPreferences values = lockPreferences(userId);
        values.update(request.timezone(), request.weeklyReportEnabled(),
                request.monthlyReportEnabled(), request.notificationsEnabled());
        return PreferencesValues.of(values);
    }

    @Transactional
    PreferencesValues updateTimezone(UUID userId, String timezone) {
        validateTimezone(timezone);
        UserPreferences values = lockPreferences(userId);
        values.update(timezone, values.isWeeklyReportEnabled(), values.isMonthlyReportEnabled(), values.isNotificationsEnabled());
        return PreferencesValues.of(values);
    }

    private static void validateTimezone(String timezone) {
        if (!TIMEZONES.contains(timezone)) {
            throw new ApiRequestException(Map.of("timezone", "Choose a valid IANA timezone."));
        }
    }

    private UserPreferences lockPreferences(UUID userId) {
        User user = users.lockById(userId).filter(User::isActive).orElseThrow(ApiRequestException::authenticationRequired);
        return preferences.findByUserId(userId)
                .orElseGet(() -> preferences.saveAndFlush(new UserPreferences(user)));
    }

    public boolean allowsOptionalNotifications(UUID userId) {
        return get(userId).notificationsEnabled();
    }
}
