package com.mindreflect.insights;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ChatInsightRepository extends JpaRepository<ChatInsight, UUID> {
    Optional<ChatInsight> findByConversationIdAndSourceMessageId(UUID conversationId, UUID sourceMessageId);

    @Query(value = """
            SELECT i.* FROM chat_insights i JOIN conversations c ON c.id = i.conversation_id
            WHERE c.user_id = :owner AND i.analysis_state = 'COMPLETED'
            AND i.schema_version = :version AND i.prompt_version = :prompt AND i.model_version = :model
            AND i.source_at >= :start AND i.source_at < :end
            AND NOT EXISTS (
                SELECT 1 FROM messages m WHERE m.conversation_id = i.conversation_id AND m.sender = 'USER'
                AND (m.created_at, m.id) > (i.source_at, i.source_message_id)
            )
            ORDER BY i.source_at ASC, i.conversation_id ASC
            """, nativeQuery = true)
    List<ChatInsight> currentInPeriod(UUID owner, short version, String prompt, String model, Instant start, Instant end);
}
