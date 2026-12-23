package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.ai.AiFeature;
import dev.swirlit.indezy.model.AiUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AiUsageRepository extends JpaRepository<AiUsage, Long> {

    /** Adds one request to the row of the account's month, feature and key, in the database itself; how many rows it changed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE VERSIONED AiUsage u SET u.requests = u.requests + 1, u.inputTokens = u.inputTokens + :input, u.outputTokens = u.outputTokens + :output, " +
        "u.costMicros = u.costMicros + :cost, u.updatedAt = LOCAL DATETIME WHERE u.userId = :userId AND u.month = :month AND u.feature = :feature AND u.ownKey = :ownKey")
    int add(@Param("userId") Long userId, @Param("month") String month, @Param("feature") AiFeature feature, @Param("ownKey") boolean ownKey,
            @Param("input") long input, @Param("output") long output, @Param("cost") long cost);

    /** What one account spent on Indezy's key in the month, in millionths of a dollar. */
    @Query("SELECT COALESCE(SUM(u.costMicros), 0) FROM AiUsage u WHERE u.userId = :userId AND u.month = :month AND u.ownKey = false")
    long spentOnIndezyKey(@Param("userId") Long userId, @Param("month") String month);

    /** What every account spent on Indezy's key in the month. */
    @Query("SELECT COALESCE(SUM(u.costMicros), 0) FROM AiUsage u WHERE u.month = :month AND u.ownKey = false")
    long spentOnIndezyKey(@Param("month") String month);

    java.util.List<AiUsage> findByUserIdOrderByMonthDescFeatureAsc(Long userId);

    java.util.List<AiUsage> findByMonthOrderByCostMicrosDesc(String month);
}
