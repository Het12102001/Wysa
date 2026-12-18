package com.mindreflect.consent;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface ConsentEventRepository extends Repository<ConsentEvent, UUID> {

    ConsentEvent save(ConsentEvent event);

    @Query(value = """
            SELECT DISTINCT ON (consent_type) *
            FROM consent_events
            WHERE user_id = :userId
            ORDER BY consent_type, created_at DESC, id
            """, nativeQuery = true)
    List<ConsentEvent> findLatestByType(@Param("userId") UUID userId);
}
