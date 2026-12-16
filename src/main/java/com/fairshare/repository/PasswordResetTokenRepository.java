package com.fairshare.repository;

import com.fairshare.model.PasswordResetToken;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    @Query("select t.user.id from PasswordResetToken t where t.tokenHash = :tokenHash")
    Optional<Long> findUserIdByTokenHash(@Param("tokenHash") String tokenHash);

    @Query("""
            select count(t) > 0 from PasswordResetToken t
            join t.user u
            where t.tokenHash = :tokenHash
              and t.usedAt is null
              and t.invalidatedAt is null
              and t.expiresAt > :now
              and u.passwordHash is not null
              and trim(u.passwordHash) <> ''
            """)
    boolean existsActiveByTokenHash(@Param("tokenHash") String tokenHash, @Param("now") Instant now);

    List<PasswordResetToken> findByUserId(Long userId);

    @Query("""
            select t.id from PasswordResetToken t
            where t.user.id = :userId
              and t.usedAt is null
              and t.invalidatedAt is null
              and t.expiresAt > :now
            """)
    List<Long> findActiveTokenIdsForUser(@Param("userId") Long userId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            update PasswordResetToken t
            set t.invalidatedAt = :now
            where t.user.id = :userId
              and t.usedAt is null
              and t.invalidatedAt is null
            """)
    int invalidateOutstandingTokensForUser(@Param("userId") Long userId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            delete from PasswordResetToken t
            where t.tokenHash = :tokenHash
              and t.usedAt is null
              and t.invalidatedAt is null
            """)
    int deleteUnsentTokenIfStillActive(@Param("tokenHash") String tokenHash);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            update PasswordResetToken t
            set t.invalidatedAt = null
            where t.id in :ids
              and t.usedAt is null
              and t.invalidatedAt = :invalidatedAt
              and t.expiresAt > :now
            """)
    int restoreTokensInvalidatedAt(
            @Param("ids") List<Long> ids,
            @Param("invalidatedAt") Instant invalidatedAt,
            @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            update PasswordResetToken t
            set t.usedAt = :now
            where t.tokenHash = :tokenHash
              and t.usedAt is null
              and t.invalidatedAt is null
              and t.expiresAt > :now
            """)
    int markUsedIfValid(@Param("tokenHash") String tokenHash, @Param("now") Instant now);

    @Query("""
            select t.id from PasswordResetToken t
            where (
                t.expiresAt <= :cutoff
                or (t.usedAt is not null and t.usedAt <= :cutoff)
                or (t.invalidatedAt is not null and t.invalidatedAt <= :cutoff)
            )
              and not (t.usedAt is null and t.invalidatedAt is null and t.expiresAt > :now)
            order by t.expiresAt asc, t.id asc
            """)
    List<Long> findInactiveTokenIdsForCleanup(
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now,
            Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            delete from PasswordResetToken t
            where t.id in :ids
              and (
                t.expiresAt <= :cutoff
                or (t.usedAt is not null and t.usedAt <= :cutoff)
                or (t.invalidatedAt is not null and t.invalidatedAt <= :cutoff)
              )
              and not (t.usedAt is null and t.invalidatedAt is null and t.expiresAt > :now)
            """)
    int deleteInactiveByIds(
            @Param("ids") List<Long> ids,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now);
}
