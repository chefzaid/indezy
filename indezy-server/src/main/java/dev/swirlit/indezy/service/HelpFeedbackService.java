package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.HelpFeedbackDay;
import dev.swirlit.indezy.repository.HelpFeedbackDayRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The help center's **Was this helpful?** (see docs/features.md#help-center-and-legal-pages): each answer counted on its
 * article's day, nothing about who answered; the admin console reads the totals of the last 90 days.
 */
@Service
@RequiredArgsConstructor
public class HelpFeedbackService {

    static final Pattern SLUG = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");
    /** Articles counted a day at most: an article name made up does not grow the table without end. */
    static final int ARTICLES_A_DAY = 100;
    static final int ADMIN_WINDOW_DAYS = 90;
    /** Answers counted an hour from one address at most: a reader answers a few articles, a script would skew the totals. */
    static final int ANSWERS_AN_HOUR = 60;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final HelpFeedbackDayRepository days;
    private final Clock clock;
    private final org.springframework.transaction.PlatformTransactionManager transactions;
    private final RecentAttempts answers = new RecentAttempts(ANSWERS_AN_HOUR, java.time.Duration.ofHours(1), 10_000);

    /** An article's totals: answers saying it helped, and saying it did not. */
    public record Totals(String slug, long helpful, long unhelpful) {
    }

    /**
     * Counts an answer; false (nothing counted) for a name that cannot be an article's, or past the day's articles. Added
     * to the article's row of the day in the database itself, so that readers answering at once all count; each try in a
     * transaction of its own: when another reader creates that row at the same moment, the second try adds to it.
     */
    /** As below, from {@code address}: past {@value #ANSWERS_AN_HOUR} answers in the last hour from it, nothing counted. */
    public boolean answer(String address, String slug, boolean helpful) {
        return answers.tryAcquire(address, clock.instant()) && answer(slug, helpful);
    }

    public boolean answer(String slug, boolean helpful) {
        if (slug == null || !SLUG.matcher(slug).matches()) {
            return false;
        }
        org.springframework.transaction.support.TransactionTemplate separate = new org.springframework.transaction.support.TransactionTemplate(transactions);
        try {
            return Boolean.TRUE.equals(separate.execute(status -> count(slug, helpful)));
        } catch (DataIntegrityViolationException first) {
            try {
                return Boolean.TRUE.equals(separate.execute(status -> count(slug, helpful)));
            } catch (DataIntegrityViolationException again) {
                return false;
            }
        }
    }

    private boolean count(String slug, boolean helpful) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        if (days.add(slug, today, helpful ? 1 : 0, helpful ? 0 : 1) > 0) {
            return true;
        }
        if (days.countByDay(today) >= ARTICLES_A_DAY) {
            return false;
        }
        HelpFeedbackDay day = new HelpFeedbackDay();
        day.setSlug(slug);
        day.setDay(today);
        day.setHelpful(helpful ? 1 : 0);
        day.setUnhelpful(helpful ? 0 : 1);
        days.saveAndFlush(day);
        return true;
    }

    @Transactional(readOnly = true)
    public List<Totals> totals() {
        return days.totalsSince(LocalDate.now(clock.withZone(PARIS)).minusDays(ADMIN_WINDOW_DAYS)).stream()
            .map(row -> new Totals((String) row[0], ((Number) row[1]).longValue(), ((Number) row[2]).longValue())).toList();
    }
}
