package com.mindreflect.auth.session;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    @Query("select t.user.id from RefreshToken t where t.hash = :hash")
    Optional<UUID> findOwnerId(@Param("hash") String hash);

    Optional<RefreshToken> findByHash(String hash);

    @Modifying
    @Query("""
            update RefreshToken t set t.revokedAt = :now
            where t.user.id = :userId and t.familyId = :familyId and t.revokedAt is null
            """)
    int revokeFamily(@Param("userId") UUID userId, @Param("familyId") UUID familyId, @Param("now") Instant now);
}
