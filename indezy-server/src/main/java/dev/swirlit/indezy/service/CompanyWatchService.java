package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.model.CompanyWatch;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.repository.CompanyWatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Company & ESN Watchlist (Phase 4): lets members track target clients or ESNs and receive in-app alerts
 * whenever a new Indezy freelancer review is published for them.
 */
@Service
@RequiredArgsConstructor
public class CompanyWatchService {

    static final int MAX_WATCHES = 50;

    private final NetworkService network;
    private final CompanyWatchRepository watches;
    private final CompanyReputationService reputation;
    private final NetworkNotificationService notices;
    private NetworkLimits limits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLimits(NetworkLimits limits) {
        this.limits = limits;
    }

    @Transactional(readOnly = true)
    public List<CompanyReputationDtos.WatchedCompany> list(Long userId, Long freelanceId) {
        network.requireMember(userId);
        List<CompanyWatch> list = watches.findByUserIdOrderByCreatedAtDescIdDesc(userId);
        java.util.Map<String, CompanyReputationDtos.CompanySummary> summaries =
            reputation.summariesForWatches(userId, freelanceId, list);
        return list.stream()
            .map(w -> new CompanyReputationDtos.WatchedCompany(
                w.getCompanyKey(),
                w.getCompanyName(),
                w.getSiren(),
                w.getKind(),
                w.getCreatedAt(),
                summaries.get(w.getCompanyKey())))
            .toList();
    }

    @RetriedOnRace
    @Transactional
    public CompanyReputationDtos.WatchedCompany watch(Long userId, Long freelanceId,
                                                      CompanyReputationDtos.WatchRequest request) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        String key = normalizeKey(request.companyKey(), request.companyName(), request.siren());
        CompanyWatch saved = watches.findByUserIdAndCompanyKey(userId, key).orElseGet(() -> {
            List<CompanyWatch> existing = watches.findByUserIdOrderByCreatedAtDescIdDesc(userId);
            if (existing.size() >= MAX_WATCHES) {
                throw new IllegalArgumentException("Watchlist limit reached (" + MAX_WATCHES + ")");
            }
            CompanyWatch w = new CompanyWatch();
            w.setUserId(userId);
            w.setCompanyKey(key);
            w.setCompanyName(request.companyName().strip());
            w.setSiren(CompanyKeys.resolveSiren(request.siren(), null));
            w.setKind(request.kind() == null ? NetworkReviewKind.CLIENT : request.kind());
            return watches.save(w);
        });
        return new CompanyReputationDtos.WatchedCompany(
            saved.getCompanyKey(),
            saved.getCompanyName(),
            saved.getSiren(),
            saved.getKind(),
            saved.getCreatedAt(),
            reputation.lookup(userId, freelanceId, saved.getCompanyName(), saved.getSiren()));
    }

    @Transactional
    public void unwatch(Long userId, String companyKey) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        if (companyKey == null || companyKey.isBlank()) {
            return;
        }
        String trimmed = companyKey.strip();
        String canonical = CompanyKeys.canonicalize(trimmed, trimmed, null);
        watches.deleteByUserIdAndCompanyKey(userId, trimmed);
        if (!canonical.equals(trimmed)) {
            watches.deleteByUserIdAndCompanyKey(userId, canonical);
        }
    }

    /** Notifies every active member watching any of the company's keys (excluding the review author). */
    @Transactional
    public void notifyWatchersOfNewReview(Long authorId, Collection<String> companyKeys) {
        if (companyKeys == null || companyKeys.isEmpty()) {
            return;
        }
        Set<Long> notified = new LinkedHashSet<>();
        for (CompanyWatch w : watches.findByCompanyKeyIn(companyKeys)) {
            if (w.getUserId() != null && !w.getUserId().equals(authorId)) {
                notified.add(w.getUserId());
            }
        }
        if (!notified.isEmpty()) {
            notices.watchedCompanyReviews(notified);
        }
    }

    private static String normalizeKey(String rawKey, String name, String siren) {
        return CompanyKeys.canonicalize(rawKey, name, siren);
    }
}
