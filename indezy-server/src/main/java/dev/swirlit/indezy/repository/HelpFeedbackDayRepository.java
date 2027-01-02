package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.HelpFeedbackDay;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface HelpFeedbackDayRepository extends JpaRepository<HelpFeedbackDay, Long> {

    long countByDay(LocalDate day);

    /** Adds answers to the article's row of the day in the database itself, so that readers answering at once all count. */
    @Modifying(flushAutomatically = true)
    @Query("update HelpFeedbackDay f set f.helpful = f.helpful + :helpful, f.unhelpful = f.unhelpful + :unhelpful " +
        "where f.slug = :slug and f.day = :day")
    int add(@Param("slug") String slug, @Param("day") LocalDate day, @Param("helpful") int helpful, @Param("unhelpful") int unhelpful);

    /** Each article's answers since {@code since}: its slug, then the helpful and unhelpful counts, the most answered first. */
    @Query("select f.slug, sum(f.helpful), sum(f.unhelpful) from HelpFeedbackDay f where f.day >= :since group by f.slug " +
        "order by sum(f.helpful) + sum(f.unhelpful) desc, f.slug")
    List<Object[]> totalsSince(@Param("since") LocalDate since);
}
