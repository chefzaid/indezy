package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SkillRoiDtos.SkillLift;
import dev.swirlit.indezy.dto.SkillRoiDtos.SkillRoiReport;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Computes adjacent-skill daily-rate lifts and incremental demand over the last 90 days of job offers, enforcing a
 * minimum sample threshold (>= 15 offers) so sparse outliers never produce misleading TJM lifts.
 */
@Service
@RequiredArgsConstructor
public class SkillRoiService {

    public static final int MIN_SAMPLE_THRESHOLD = 15;
    private static final int WINDOW_DAYS = 90;
    private static final int RECENT_DAYS = 30;
    private static final int TOP_LIMIT = 5;

    private final JobOfferRepository offers;
    private final UserRepository users;
    private final Clock clock;

    @Transactional(readOnly = true)
    public SkillRoiReport analyze(Long userId, String regionCode, Boolean remoteOnly) {
        List<String> profileSkills = users.findById(userId)
            .map(User::getSkills)
            .orElse(List.of());
        List<String> cleanProfileSkills = new ArrayList<>();
        Set<String> normalizedProfile = new LinkedHashSet<>();
        for (String s : profileSkills) {
            if (s != null && !s.isBlank()) {
                String trimmed = s.strip();
                cleanProfileSkills.add(trimmed);
                normalizedProfile.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }

        Instant now = clock.instant();
        Instant since90d = now.minus(Duration.ofDays(WINDOW_DAYS));
        Instant since30d = now.minus(Duration.ofDays(RECENT_DAYS));

        List<Object[]> rows = offers.findRecentRegieOfferSkills(since90d);
        Map<Long, OfferSummary> byOffer = new LinkedHashMap<>();
        Map<String, String> displayNames = new HashMap<>();

        for (Object[] row : rows) {
            Long id = (Long) row[0];
            Integer rateMin = (Integer) row[1];
            Integer rateMax = (Integer) row[2];
            String region = (String) row[3];
            WorkMode mode = (WorkMode) row[4];
            Instant publishedAt = (Instant) row[5];
            String skill = (String) row[6];
            if (skill == null || skill.isBlank()) {
                continue;
            }
            if (regionCode != null && !regionCode.isBlank() && !regionCode.equalsIgnoreCase(region)) {
                continue;
            }
            if (Boolean.TRUE.equals(remoteOnly) && mode != WorkMode.REMOTE) {
                continue;
            }
            String norm = skill.strip().toLowerCase(Locale.ROOT);
            displayNames.putIfAbsent(norm, skill.strip());
            OfferSummary summary = byOffer.computeIfAbsent(id,
                k -> new OfferSummary(midpoint(rateMin, rateMax), publishedAt != null && !publishedAt.isBefore(since30d)));
            summary.skills.add(norm);
        }

        List<Integer> baselineRates = new ArrayList<>();
        int baselineOffers = 0;
        Map<String, CandidateStats> candidates = new HashMap<>();

        for (OfferSummary offer : byOffer.values()) {
            boolean matchesCore = normalizedProfile.isEmpty() ||
                offer.skills.stream().anyMatch(normalizedProfile::contains);
            if (matchesCore) {
                baselineOffers++;
                if (offer.tjm != null) {
                    baselineRates.add(offer.tjm);
                }
            }
            for (String s : offer.skills) {
                if (normalizedProfile.contains(s)) {
                    continue;
                }
                CandidateStats st = candidates.computeIfAbsent(s, k -> new CandidateStats());
                if (matchesCore) {
                    st.coOccurringCount++;
                    if (offer.tjm != null) {
                        st.rates.add(offer.tjm);
                    }
                } else {
                    st.incrementalOnlyCount++;
                }
                if (offer.recent30d) {
                    st.recent30d++;
                } else {
                    st.prior60d++;
                }
            }
        }

        Integer baselineMedian = median(baselineRates);
        List<SkillLift> lifts = new ArrayList<>();
        for (var entry : candidates.entrySet()) {
            CandidateStats st = entry.getValue();
            if (st.coOccurringCount < MIN_SAMPLE_THRESHOLD || st.rates.size() < MIN_SAMPLE_THRESHOLD) {
                continue;
            }
            int skillMedian = median(st.rates);
            int delta = skillMedian - baselineMedian;
            lifts.add(new SkillLift(
                displayNames.getOrDefault(entry.getKey(), entry.getKey()),
                st.coOccurringCount,
                st.coOccurringCount + st.incrementalOnlyCount,
                skillMedian,
                delta,
                st.recent30d,
                st.prior60d
            ));
        }

        lifts.sort(Comparator
            .comparing(SkillLift::medianDeltaEur, Comparator.reverseOrder())
            .thenComparing(SkillLift::sampleCount, Comparator.reverseOrder())
            .thenComparing(SkillLift::skill));

        return new SkillRoiReport(
            cleanProfileSkills,
            baselineOffers,
            baselineMedian,
            MIN_SAMPLE_THRESHOLD,
            lifts.stream().limit(TOP_LIMIT).toList()
        );
    }

    private static Integer midpoint(Integer min, Integer max) {
        if (min != null && max != null) {
            return (min + max) / 2;
        }
        return min != null ? min : max;
    }

    private static Integer median(List<Integer> values) {
        if (values.isEmpty()) {
            return null;
        }
        List<Integer> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int mid = sorted.size() / 2;
        if (sorted.size() % 2 == 1) {
            return sorted.get(mid);
        }
        return (sorted.get(mid - 1) + sorted.get(mid)) / 2;
    }

    private static final class OfferSummary {
        final Integer tjm;
        final boolean recent30d;
        final Set<String> skills = new LinkedHashSet<>();

        OfferSummary(Integer tjm, boolean recent30d) {
            this.tjm = tjm;
            this.recent30d = recent30d;
        }
    }

    private static final class CandidateStats {
        int coOccurringCount;
        int incrementalOnlyCount;
        int recent30d;
        int prior60d;
        final List<Integer> rates = new ArrayList<>();
    }
}
