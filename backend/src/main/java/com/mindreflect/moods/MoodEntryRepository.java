package com.mindreflect.moods;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface MoodEntryRepository extends JpaRepository<MoodEntry, UUID> {

    Optional<MoodEntry> findByOwnerIdAndEntryDate(UUID ownerId, LocalDate entryDate);
    Optional<MoodEntry> findByIdAndOwnerId(UUID id, UUID ownerId);
    Page<MoodEntry> findByOwnerIdAndEntryDateBetween(UUID ownerId, LocalDate from, LocalDate to, Pageable page);

    @Query("""
            select m.entryDate as date, m.score as score from MoodEntry m
            where m.ownerId = :ownerId and m.entryDate between :from and :to
            """)
    List<RecordedDay> recordedDays(UUID ownerId, LocalDate from, LocalDate to);

    interface RecordedDay {
        LocalDate getDate();
        short getScore();
    }
}
