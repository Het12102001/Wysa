package com.mindreflect.reports;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface WeeklyFeedbackRepository extends JpaRepository<WeeklyFeedback, UUID> {
    Optional<WeeklyFeedback> findByReportIdAndOwnerId(UUID report, UUID owner);
    void deleteByReportIdAndOwnerId(UUID report, UUID owner);
}
