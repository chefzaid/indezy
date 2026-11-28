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
    static final int DAYS = 90;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final HelpFeedbackDayRepository days;
    private final Clock clock;
    private final org.springframework.transaction.PlatformTransactionManager transactions;

    /** An article's totals: answers saying it helped, and saying it did not. */
    public record Totals(String slug, long helpful, long unhelpful) {
    }

    /**
     * Counts an answer; false (nothing counted) for a name that cannot be an article's, or past the day's articles. Each
     * try in a transaction of its own: when another reader creates the article's row of the day at the same moment, the
     * second try counts into it.
     */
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
        HelpFeedbackDay day = days.findBySlugAndDay(slug, today).orElse(null);
        if (day == null) {
            if (days.countByDay(today) >= ARTICLES_A_DAY) {
                return false;
            }
            day = new HelpFeedbackDay();
            day.setSlug(slug);
            day.setDay(today);
        }
        if (helpful) {
            day.setHelpful(day.getHelpful() + 1);
        } else {
            day.setUnhelpful(day.getUnhelpful() + 1);
        }
        days.saveAndFlush(day);
        return true;
    }

    @Transactional(readOnly = true)
    public List<Totals> totals() {
        return days.totalsSince(LocalDate.now(clock.withZone(PARIS)).minusDays(DAYS)).stream()
            .map(row -> new Totals((String) row[0], ((Number) row[1]).longValue(), ((Number) row[2]).longValue())).toList();
    }
}
