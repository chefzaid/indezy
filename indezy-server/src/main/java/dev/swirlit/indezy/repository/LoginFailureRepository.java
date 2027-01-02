package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.LoginFailure;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

public interface LoginFailureRepository extends JpaRepository<LoginFailure, Long> {

    /**
     * Counts one more failure for the address in the database itself, starting a new window ending at {@code end} when
     * the last one ended before {@code now}; how many rows it changed (none before the address's first failure).
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LoginFailure f SET f.failures = CASE WHEN f.windowEndsAt < :now THEN 1 ELSE f.failures + 1 END, " +
        "f.windowEndsAt = CASE WHEN f.windowEndsAt < :now THEN :end ELSE f.windowEndsAt END WHERE f.accountKey = :key")
    int failed(@Param("key") String key, @Param("now") Instant now, @Param("end") Instant end);

    /** Whether the address failed {@code max} times or more in a window still running at {@code now}. */
    boolean existsByAccountKeyAndFailuresGreaterThanEqualAndWindowEndsAtAfter(String accountKey, int max, Instant now);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM LoginFailure f WHERE f.accountKey = :key")
    int forget(@Param("key") String key);

    /** Drops the failures whose window ended before {@code before}; how many. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM LoginFailure f WHERE f.windowEndsAt < :before")
    int forgetEndedBefore(@Param("before") Instant before);
}
