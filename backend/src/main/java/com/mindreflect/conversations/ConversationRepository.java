package com.mindreflect.conversations;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface ConversationRepository extends JpaRepository<Conversation, UUID> {

    Optional<Conversation> findByIdAndOwnerId(UUID id, UUID ownerId);

    Page<Conversation> findByOwnerId(UUID ownerId, Pageable page);

    Page<Conversation> findByOwnerIdAndStatus(UUID ownerId, ConversationStatus status, Pageable page);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Conversation c set c.title = :title, c.status = :status where c.id = :id and c.ownerId = :ownerId")
    int revise(UUID id, UUID ownerId, String title, ConversationStatus status);
}
