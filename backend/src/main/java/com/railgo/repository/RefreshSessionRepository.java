package com.railgo.repository;

import com.railgo.entity.RefreshSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface RefreshSessionRepository extends JpaRepository<RefreshSession, Long> {

    Optional<RefreshSession> findByTokenHash(String tokenHash);

    boolean existsByFamilyIdAndRevokedFalseAndExpiresAtAfter(String familyId, LocalDateTime now);

    @Modifying
    @Query("UPDATE RefreshSession r SET r.revoked = true, r.revokedAt = :now, r.revokedReason = :reason WHERE r.familyId = :familyId AND r.revoked = false")
    int revokeFamily(@Param("familyId") String familyId, @Param("now") LocalDateTime now, @Param("reason") String reason);

    @Modifying
    @Query("UPDATE RefreshSession r SET r.revoked = true, r.revokedAt = :now, r.revokedReason = :reason WHERE r.user.id = :userId AND r.revoked = false")
    int revokeAllForUser(@Param("userId") Long userId, @Param("now") LocalDateTime now, @Param("reason") String reason);
}
