package com.mindreflect.users;

import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    @Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
    boolean existsByNormalizedEmail(@Param("email") String email);

    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findByNormalizedEmail(@Param("email") String email);

    Optional<User> findByIdAndActiveTrue(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> lockById(@Param("id") UUID id);
}
