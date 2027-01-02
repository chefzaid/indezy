package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkModerationDtos;
import dev.swirlit.indezy.model.NetworkHeld;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkReport;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkReportReason;
import dev.swirlit.indezy.model.enums.NetworkReportTarget;
import dev.swirlit.indezy.repository.NetworkHeldRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkReportRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Moderation queue, dashboard aggregation, sanctioned-member list, and party projection helpers
 * extracted from {@link NetworkModerationService}.
 */
final class NetworkModerationQueueHelper {

    private NetworkModerationQueueHelper() {
    }

    static NetworkModerationDtos.Queue queue(NetworkReportRepository reports, NetworkHeldRepository held,
                                             NetworkMemberRepository members, UserRepository users,
                                             NetworkReviewService reviewService) {
        List<NetworkReport> open = reports.findByOutcomeIsNullOrderByCreatedAtAscIdAsc(
            PageRequest.of(0, NetworkModerationService.SHOWN));
        List<NetworkReport> resolved = reports.findByOutcomeIsNotNullOrderByResolvedAtDescIdDesc(
            PageRequest.of(0, NetworkModerationService.SHOWN));
        List<NetworkHeld> keptItems = held.findAllByOrderByCreatedAtAscIdAsc(
            PageRequest.of(0, NetworkModerationService.SHOWN));
        List<NetworkReview> heldReviews = reviewService.heldRows();
        Set<Long> accountIds = new HashSet<>();
        open.forEach(report -> collectAccounts(report, accountIds));
        resolved.forEach(report -> collectAccounts(report, accountIds));
        keptItems.forEach(kept -> accountIds.add(kept.getAuthorId()));
        heldReviews.forEach(review -> accountIds.add(review.getAuthorId()));
        Map<Long, NetworkModerationDtos.Party> parties = loadParties(members, users, accountIds);
        Map<String, Long> openOnTarget = new HashMap<>();
        open.forEach(report -> openOnTarget.merge(key(report), 1L, Long::sum));
        return new NetworkModerationDtos.Queue(
            open.stream().map(report -> toDto(members, users, report, openOnTarget.get(key(report)), parties)).toList(),
            resolved.stream().map(report -> toDto(members, users, report, 0, parties)).toList(),
            reports.countByOutcomeIsNull(),
            keptItems.stream().map(kept -> new NetworkModerationDtos.Held(kept.getId(),
                parties.computeIfAbsent(kept.getAuthorId(), id -> party(members, users, id)), kept.getPostId(), kept.getText(),
                List.of(kept.getReasons().split(",")), kept.getCreatedAt(), kept.getVersion())).toList(),
            reviewService.toHeldDtos(heldReviews, author -> parties.computeIfAbsent(author, id -> party(members, users, id))));
    }

    static NetworkModerationDtos.Dashboard dashboard(NetworkReportRepository reports, NetworkReviewService reviewService,
                                                     Clock clock, int days) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneId.systemDefault()));
        List<NetworkReport> recent = reports.findByCreatedAtAfter(now.minusDays(days));
        Map<NetworkReportReason, Long> byReason = new EnumMap<>(NetworkReportReason.class);
        Map<NetworkReportTarget, Long> byTarget = new EnumMap<>(NetworkReportTarget.class);
        long[] ages = new long[3];
        Map<Long, long[]> byReview = new HashMap<>();
        for (NetworkReport report : recent) {
            byReason.merge(report.getReason(), 1L, Long::sum);
            byTarget.merge(report.getTargetType(), 1L, Long::sum);
            boolean open = report.getOutcome() == null;
            if (open) {
                LocalDateTime made = report.getCreatedAt();
                ages[made.isAfter(now.minusDays(1)) ? 0 : made.isAfter(now.minusWeeks(1)) ? 1 : 2]++;
            }
            if (report.getTargetType() == NetworkReportTarget.REVIEW) {
                long[] counts = byReview.computeIfAbsent(report.getTargetId(), id -> new long[2]);
                counts[0] += open ? 1 : 0;
                counts[1]++;
            }
        }
        Map<String, long[]> byCompany = new HashMap<>();
        Map<Long, String> reviewCompanyNames = byReview.isEmpty() ? Map.of() : reviewService.companyNames(byReview.keySet());
        byReview.forEach((reviewId, counts) -> {
            String name = reviewCompanyNames.get(reviewId);
            if (name != null) {
                long[] sum = byCompany.computeIfAbsent(name, key -> new long[2]);
                sum[0] += counts[0];
                sum[1] += counts[1];
            }
        });
        List<NetworkModerationDtos.ReportedCompany> companies = byCompany.entrySet().stream()
            .map(entry -> new NetworkModerationDtos.ReportedCompany(entry.getKey(), entry.getValue()[0], entry.getValue()[1]))
            .sorted(Comparator.comparingLong(NetworkModerationDtos.ReportedCompany::total).reversed()
                .thenComparing(NetworkModerationDtos.ReportedCompany::companyName))
            .limit(NetworkModerationService.DASHBOARD_COMPANIES).toList();
        return new NetworkModerationDtos.Dashboard(days, recent.size(), ages[0] + ages[1] + ages[2], byReason, byTarget,
            ages[0], ages[1], ages[2], companies);
    }

    static List<NetworkModerationDtos.SanctionedMember> sanctioned(NetworkMemberRepository members, UserRepository users, Clock clock) {
        Instant now = clock.instant();
        List<NetworkMember> list = members.findSanctioned(now);
        Set<Long> ids = list.stream().map(NetworkMember::getUserId).collect(Collectors.toSet());
        Map<Long, NetworkModerationDtos.Party> parties = loadParties(members, users, ids);
        return list.stream().map(member -> {
            NetworkModerationDtos.Party party = parties.get(member.getUserId());
            return new NetworkModerationDtos.SanctionedMember(
                member.getUserId(), member.getHandle(), party == null ? null : party.name(),
                member.getBannedAt() != null, member.getBannedAt(), member.getSuspendedUntil(), member.getVersion());
        }).toList();
    }

    private static void collectAccounts(NetworkReport report, Set<Long> ids) {
        if (report.getTargetUserId() != null) {
            ids.add(report.getTargetUserId());
        }
        if (report.getReporterId() != null) {
            ids.add(report.getReporterId());
        }
        if (report.getResolvedBy() != null) {
            ids.add(report.getResolvedBy());
        }
    }

    private static Map<Long, NetworkModerationDtos.Party> loadParties(NetworkMemberRepository members, UserRepository users,
                                                                      Set<Long> accountIds) {
        Map<Long, NetworkModerationDtos.Party> loaded = new HashMap<>();
        if (accountIds.isEmpty()) {
            return loaded;
        }
        Map<Long, User> foundUsers = new HashMap<>();
        users.findAllById(accountIds).stream()
            .filter(user -> user.getDeletedAt() == null)
            .forEach(user -> foundUsers.put(user.getId(), user));
        Map<Long, String> handles = new HashMap<>();
        members.findByUserIdIn(accountIds).forEach(member -> handles.put(member.getUserId(), member.getHandle()));
        for (Long accountId : accountIds) {
            User user = foundUsers.get(accountId);
            String name = user == null ? null :
                (Objects.toString(user.getFirstName(), "") + " " + Objects.toString(user.getLastName(), "")).strip();
            loaded.put(accountId, new NetworkModerationDtos.Party(accountId, handles.get(accountId), name));
        }
        return loaded;
    }

    private static String key(NetworkReport report) {
        return report.getTargetType() + ":" + report.getTargetId();
    }

    private static NetworkModerationDtos.Report toDto(NetworkMemberRepository members, UserRepository users,
                                                      NetworkReport report, long openOnTarget,
                                                      Map<Long, NetworkModerationDtos.Party> parties) {
        return new NetworkModerationDtos.Report(report.getId(), report.getTargetType(), report.getTargetId(),
            parties.computeIfAbsent(report.getTargetUserId(), id -> party(members, users, id)), report.getExcerpt(),
            report.getReason(), report.getDetails(),
            parties.computeIfAbsent(report.getReporterId(), id -> party(members, users, id)), report.getCreatedAt(),
            openOnTarget, report.getOutcome(),
            report.getResolvedBy() == null ? null : parties.computeIfAbsent(report.getResolvedBy(), id -> party(members, users, id)),
            report.getResolvedAt(), report.getNote(), report.getVersion());
    }

    private static NetworkModerationDtos.Party party(NetworkMemberRepository members, UserRepository users, Long accountId) {
        Optional<User> user = users.findById(accountId).filter(found -> found.getDeletedAt() == null);
        return new NetworkModerationDtos.Party(accountId,
            members.findByUserId(accountId).map(NetworkMember::getHandle).orElse(null),
            user.map(found -> (Objects.toString(found.getFirstName(), "") + " " + Objects.toString(found.getLastName(), "")).strip())
                .orElse(null));
    }
}
