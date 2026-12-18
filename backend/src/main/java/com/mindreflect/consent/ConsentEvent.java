package com.mindreflect.consent;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "consent_events")
class ConsentEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "consent_type", nullable = false, length = 50)
    private ConsentType type;

    @Column(name = "policy_version", nullable = false, length = 30)
    private String policyVersion;

    @Column(nullable = false)
    private boolean granted;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ConsentEvent() {
    }

    ConsentEvent(UUID userId, ConsentType type, String policyVersion, boolean granted, Instant createdAt) {
        this.userId = userId;
        this.type = type;
        this.policyVersion = policyVersion;
        this.granted = granted;
        this.createdAt = createdAt;
    }

    ConsentType type() { return type; }
    String policyVersion() { return policyVersion; }
    boolean granted() { return granted; }
    Instant createdAt() { return createdAt; }
}
