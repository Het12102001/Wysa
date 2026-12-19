package com.mindreflect.reports;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface WeeklyReportRepository extends JpaRepository<WeeklyReport, UUID> {
    Optional<WeeklyReport> findByOwnerAndTypeAndStartAndSchemaVersion(UUID owner, String type, LocalDate start, short version);
    Optional<WeeklyReport> findByOwnerAndTypeAndIdAndSchemaVersion(UUID owner, String type, UUID id, short version);
    Page<WeeklyReport> findByOwnerAndTypeAndSchemaVersion(UUID owner, String type, short version, Pageable page);
}
