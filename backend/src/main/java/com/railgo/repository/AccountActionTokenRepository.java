package com.railgo.repository;

import com.railgo.entity.AccountActionToken;
import com.railgo.entity.AccountTokenPurpose;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface AccountActionTokenRepository extends JpaRepository<AccountActionToken, Long> {
    Optional<AccountActionToken> findByTokenHashAndPurpose(String tokenHash, AccountTokenPurpose purpose);

    @Modifying
    @Query("UPDATE AccountActionToken t SET t.usedAt = :now WHERE t.user.id = :userId AND t.purpose = :purpose AND t.usedAt IS NULL")
    int invalidateUnusedTokens(@Param("userId") Long userId,
                               @Param("purpose") AccountTokenPurpose purpose,
                               @Param("now") LocalDateTime now);
}
