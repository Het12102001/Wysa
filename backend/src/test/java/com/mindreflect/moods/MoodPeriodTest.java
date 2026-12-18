package com.mindreflect.moods;

import java.time.LocalDate;

import com.mindreflect.web.ApiRequestException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoodPeriodTest {

    @Test
    void anchorsAnOmittedBoundaryToTheSelectedEndOrLocalToday() {
        LocalDate today = LocalDate.of(2028, 3, 3);
        assertThat(MoodPeriod.resolve(null, null, today, 7))
                .isEqualTo(new MoodPeriod(LocalDate.of(2028, 2, 26), today));
        assertThat(MoodPeriod.resolve(null, "2028-02-29", today, 7))
                .isEqualTo(new MoodPeriod(LocalDate.of(2028, 2, 23), LocalDate.of(2028, 2, 29)));
        assertThat(MoodPeriod.resolve("2028-02-29", null, today, 30).days()).isEqualTo(4);
    }

    @Test
    void validatesLeapDaysAndCountsBothBoundariesWithinTheLimit() {
        LocalDate today = LocalDate.of(2028, 12, 31);
        assertThat(MoodPeriod.resolve("2028-01-01", "2028-12-31", today, 30).days()).isEqualTo(366);
        for (String from : new String[]{"2027-12-31", "2027-02-29", "0000-01-01", "2028-1-01"}) {
            assertThatThrownBy(() -> MoodPeriod.resolve(from, "2028-12-31", today, 30))
                    .isInstanceOf(ApiRequestException.class);
        }
    }
}
