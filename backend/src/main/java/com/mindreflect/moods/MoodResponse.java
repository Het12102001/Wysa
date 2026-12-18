package com.mindreflect.moods;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

record MoodResponse(UUID id, int moodScore, MoodLabel moodLabel, String note, LocalDate entryDate,
        Instant createdAt, Instant updatedAt) {

    @Override
    public String toString() {
        return "MoodResponse[redacted]";
    }
}
