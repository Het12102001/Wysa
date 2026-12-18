package com.mindreflect.moods;

import java.util.Map;
import java.util.regex.Pattern;

import com.mindreflect.web.ApiRequestException;
import org.hibernate.validator.constraints.CodePointLength;
import tools.jackson.databind.JsonNode;

record MoodRequest(JsonNode moodScore, @CodePointLength(max = 1000, message = "Use no more than 1,000 characters.") String note) {

    private static final Pattern INVALID_TEXT = Pattern.compile("[\\p{Cc}&&[^\\n\\r\\t]]|\\p{Cs}");

    int score() {
        if (moodScore == null || !moodScore.isIntegralNumber() || !moodScore.canConvertToInt()
                || moodScore.asInt() < 1 || moodScore.asInt() > 5) {
            throw new ApiRequestException(Map.of("moodScore", "Choose a whole-number mood score from 1 to 5."));
        }
        return moodScore.asInt();
    }

    String cleanedNote() {
        if (note == null) {
            return null;
        }
        if (INVALID_TEXT.matcher(note).find()) {
            throw new ApiRequestException(Map.of("note", "Enter a valid text note."));
        }
        return note.codePoints().allMatch(value -> Character.isWhitespace(value) || Character.isSpaceChar(value)) ? null : note;
    }

    @Override
    public String toString() {
        return "MoodRequest[redacted]";
    }
}
