package com.fairshare.repository;

import com.fairshare.model.PersistentLogin;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface PersistentLoginRepository extends JpaRepository<PersistentLogin, String> {

    @Query("select p.username from PersistentLogin p where p.series = :series")
    Optional<String> findUsernameBySeries(@Param("series") String series);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PersistentLogin p where p.series = :series")
    Optional<PersistentLogin> findBySeriesForUpdate(@Param("series") String series);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("delete from PersistentLogin p where p.username = :username")
    void deleteByUsername(@Param("username") String username);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            update PersistentLogin p
            set p.token = :tokenValue, p.lastUsed = :lastUsed
            where p.series = :series
            """)
    int updateTokenBySeries(
            @Param("series") String series,
            @Param("tokenValue") String tokenValue,
            @Param("lastUsed") Instant lastUsed);
}
