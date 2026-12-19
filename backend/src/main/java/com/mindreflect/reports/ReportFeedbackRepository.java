package com.mindreflect.reports;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface ReportFeedbackRepository extends JpaRepository<ReportFeedback, UUID> {
    Optional<ReportFeedback> findByReportIdAndOwnerId(UUID report, UUID owner);
    void deleteByReportIdAndOwnerId(UUID report, UUID owner);
}
