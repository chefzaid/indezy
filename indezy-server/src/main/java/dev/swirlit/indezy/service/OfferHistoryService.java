package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferHistoryDto;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferChange;
import dev.swirlit.indezy.repository.OfferAppearanceRepository;
import dev.swirlit.indezy.repository.OfferChangeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** The history of the offers a page shows (see {@link OfferHistoryDto}). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OfferHistoryService {

    /** The span a mission's references are counted over. */
    static final Duration REPUBLISHED_WITHIN = Duration.ofDays(60);
    /** Changes kept per offer, the latest. */
    static final int MAX_CHANGES = 10;

    private final OfferChangeRepository changes;
    private final OfferAppearanceRepository appearances;

    /** Each offer's history, for the offers that have one. */
    public Map<Long, OfferHistoryDto> of(List<JobOffer> offers, Instant now) {
        return of(offers, Map.of(), now);
    }

    /** Each offer's history aggregated across its copy-group siblings, for the offers that have one. */
    public Map<Long, OfferHistoryDto> of(List<JobOffer> offers, Map<Long, List<JobOffer>> copies, Instant now) {
        if (offers.isEmpty()) {
            return Map.of();
        }
        Set<Long> allIds = new LinkedHashSet<>();
        Set<String> allKeys = new LinkedHashSet<>();
        for (JobOffer offer : offers) {
            allIds.add(offer.getId());
            if (offer.getPublisherKey() != null) {
                allKeys.add(offer.getPublisherKey());
            }
            for (JobOffer sibling : copies.getOrDefault(offer.getId(), List.of())) {
                allIds.add(sibling.getId());
                if (sibling.getPublisherKey() != null) {
                    allKeys.add(sibling.getPublisherKey());
                }
            }
        }
        Map<Long, List<OfferHistoryDto.Change>> changesByOffer = new HashMap<>();
        for (OfferChange change : changes.findByOfferIds(new ArrayList<>(allIds))) {
            changesByOffer.computeIfAbsent(change.getOffer().getId(), id -> new ArrayList<>())
                .add(new OfferHistoryDto.Change(change.getField(), change.getBefore(), change.getAfter(), change.getChangedAt()));
        }
        Map<String, Integer> references = new HashMap<>();
        if (!allKeys.isEmpty()) {
            for (Object[] row : appearances.countSince(new ArrayList<>(allKeys), now.minus(REPUBLISHED_WITHIN))) {
                references.put(row[0] + "|" + row[1], ((Number) row[2]).intValue());
            }
        }
        Map<Long, OfferHistoryDto> histories = new HashMap<>();
        for (JobOffer offer : offers) {
            List<JobOffer> group = Stream.concat(Stream.of(offer), copies.getOrDefault(offer.getId(), List.of()).stream()).toList();
            Set<String> seenPairs = new HashSet<>();
            int times = 0;
            for (JobOffer member : group) {
                if (member.getPublisherKey() != null) {
                    String pair = member.getSite() + "|" + member.getPublisherKey();
                    if (seenPairs.add(pair)) {
                        times = Math.max(times, references.getOrDefault(pair, 0));
                    }
                }
            }
            List<OfferHistoryDto.Change> mergedChanges = group.stream()
                .map(member -> changesByOffer.getOrDefault(member.getId(), List.of()))
                .flatMap(List::stream)
                .distinct()
                .sorted(Comparator.comparing(OfferHistoryDto.Change::changedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(MAX_CHANGES)
                .toList();
            if (times > 1 || !mergedChanges.isEmpty()) {
                histories.put(offer.getId(), new OfferHistoryDto(times > 1 ? times : null, mergedChanges.isEmpty() ? null : mergedChanges));
            }
        }
        return histories;
    }
}
