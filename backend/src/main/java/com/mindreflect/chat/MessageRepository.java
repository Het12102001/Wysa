package com.mindreflect.chat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface MessageRepository extends Repository<Message, UUID> {

    List<Message> findByConversationIdAndIdIn(UUID conversationId, List<UUID> ids);

    @Query("select m from Message m where m.conversationId = :id order by m.createdAt desc, m.id desc")
    List<Message> recent(UUID id, Pageable size);

    @Query("""
            select m from Message m where m.conversationId = :id
            and (m.createdAt < :time or (m.createdAt = :time and m.id < :messageId))
            order by m.createdAt desc, m.id desc
            """)
    List<Message> older(UUID id, Instant time, UUID messageId, Pageable size);
}
