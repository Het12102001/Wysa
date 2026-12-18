package com.mindreflect.moods;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.*;
import org.hibernate.annotations.Generated;

import static org.hibernate.generator.EventType.INSERT;
import static org.hibernate.generator.EventType.UPDATE;

@Entity
@Table(name = "mood_entries")
class MoodEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "mood_score", nullable = false)
    private short score;

    @Enumerated(EnumType.STRING)
    @Column(name = "mood_label", nullable = false, length = 30)
    private MoodLabel label;

    @Column(columnDefinition = "text")
    private String note;

    @Column(name = "entry_date", nullable = false, updatable = false)
    private LocalDate entryDate;

    @Generated(event = INSERT)
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Generated(event = {INSERT, UPDATE})
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MoodEntry() {
    }

    MoodEntry(UUID ownerId, LocalDate entryDate) {
        this.ownerId = ownerId;
        this.entryDate = entryDate;
    }

    void update(int score, String note) {
        this.score = (short) score;
        this.label = MoodLabel.fromScore(score);
        this.note = note;
    }

    MoodResponse view() {
        return new MoodResponse(id, score, label, note, entryDate, createdAt, updatedAt);
    }
}
