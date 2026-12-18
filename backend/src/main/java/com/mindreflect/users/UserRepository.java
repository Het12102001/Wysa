package com.mindreflect.users;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    @Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
    boolean existsByNormalizedEmail(@Param("email") String email);
}
