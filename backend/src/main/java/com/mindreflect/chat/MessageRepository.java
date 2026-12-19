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
            select m from Message m where m.conversationId = :id and m.sender = :sender
            and exists (select 1 from Conversation c where c.id = :id and c.ownerId = :owner)
            order by m.createdAt desc, m.id desc
            """)
    List<Message> analysisMessages(UUID owner, UUID id, MessageSender sender, Pageable size);

    @Query("""
            select m.id from Message m where m.conversationId = :id and m.sender = :sender
            and exists (select 1 from Conversation c where c.id = :id and c.ownerId = :owner)
            order by m.createdAt desc, m.id desc
            """)
    List<UUID> latestIds(UUID owner, UUID id, MessageSender sender, Pageable size);

    @Query("""
            select m from Message m where m.conversationId = :id
            and (m.createdAt < :time or (m.createdAt = :time and m.id < :messageId))
            order by m.createdAt desc, m.id desc
            """)
    List<Message> older(UUID id, Instant time, UUID messageId, Pageable size);
}
