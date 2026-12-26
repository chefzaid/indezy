package dev.swirlit.indezy.service;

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

    @Transactional(readOnly = true)
    public List<CompanyReputationDtos.WatchedCompany> list(Long userId, Long freelanceId) {
        network.requireMember(userId);
        return watches.findByUserIdOrderByCreatedAtDescIdDesc(userId).stream()
            .map(w -> new CompanyReputationDtos.WatchedCompany(
                w.getCompanyKey(),
                w.getCompanyName(),
                w.getSiren(),
                w.getKind(),
                w.getCreatedAt(),
                reputation.lookup(userId, freelanceId, w.getCompanyName(), w.getSiren())))
            .toList();
    }

    @Transactional
    public CompanyReputationDtos.WatchedCompany watch(Long userId, Long freelanceId,
                                                      CompanyReputationDtos.WatchRequest request) {
        network.requireMember(userId);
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
            w.setSiren(ClientService.resolveSiren(request.siren(), null));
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
        if (companyKey == null || companyKey.isBlank()) {
            return;
        }
        watches.deleteByUserIdAndCompanyKey(userId, companyKey.strip());
    }

    /** Notifies every active member watching any of the company's keys (excluding the review author). */
    @Transactional
    public void notifyWatchersOfNewReview(Long authorId, Collection<String> companyKeys) {
        if (companyKeys == null || companyKeys.isEmpty()) {
            return;
        }
        Set<Long> notified = new LinkedHashSet<>();
        for (CompanyWatch w : watches.findByCompanyKeyIn(companyKeys)) {
            if (w.getUserId() != null && !w.getUserId().equals(authorId) && notified.add(w.getUserId())) {
                notices.watchedCompanyReview(w.getUserId());
            }
        }
    }

    private static String normalizeKey(String rawKey, String name, String siren) {
        if (rawKey != null && !rawKey.isBlank()) {
            return rawKey.strip();
        }
        String resolved = ClientService.resolveSiren(siren, null);
        return resolved != null ? "siren:" + resolved : "name:" + NetworkReviewFilter.fold(name);
    }
}
