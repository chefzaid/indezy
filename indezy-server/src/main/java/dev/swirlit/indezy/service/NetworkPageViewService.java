package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPageView;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPageViewRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * **Who viewed my page** (see docs/features.md#member-network): a member opening another's page is kept once a day per
 * pair, 90 days long; the member reads who did, the latest first, but those blocked either way, away from the network or
 * browsing privately (counted without a name). A member browsing privately sees no names either.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkPageViewService {

    /** How long a view is kept, and read. */
    static final Duration KEPT = Duration.ofDays(90);
    static final Duration WEEK = Duration.ofDays(7);
    /** How many viewers are named at most. */
    static final int NAMED = 50;

    private final NetworkService network;
    private final NetworkFollowService follows;
    private final NetworkMemberRepository members;
    private final NetworkPageViewRepository views;
    private final NetworkRestrictionRepository restrictions;
    private final Clock clock;
    private NetworkLimits limits;

    @Autowired(required = false)
    void setLimits(NetworkLimits limits) {
        this.limits = limits;
    }

    private void requireNotSuspended(Long userId) {
        if (limits != null) {
            limits.notSuspended(userId);
        }
    }

    /** The viewer opened the member's page; their own page, or one hidden from them, counts nothing. */
    @RetriedOnRace
    @Transactional
    public void record(Long viewerId, String handle) {
        NetworkMember viewer = network.requireMember(viewerId);
        requireNotSuspended(viewerId);
        NetworkMember member = follows.visible(viewer, handle);
        if (member.getUserId().equals(viewerId)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneId.systemDefault()));
        NetworkPageView view = views.findByViewerIdAndMemberIdAndViewedOn(viewerId, member.getUserId(), now.toLocalDate())
            .orElseGet(() -> {
                NetworkPageView fresh = new NetworkPageView();
                fresh.setViewerId(viewerId);
                fresh.setMemberId(member.getUserId());
                fresh.setViewedOn(now.toLocalDate());
                return fresh;
            });
        view.setViewedAt(now);
        view.setPrivateVisit(viewer.viewsPrivately());
        views.saveAndFlush(view);
    }

    /** Who viewed the reader's page in the last 90 days (first page). */
    @Transactional(readOnly = true)
    public NetworkDtos.PageViews viewers(Long userId) {
        return viewers(userId, 0);
    }

    /** Who viewed the reader's page in the last 90 days, paginated past 50 named viewers. */
    @Transactional(readOnly = true)
    public NetworkDtos.PageViews viewers(Long userId, int page) {
        NetworkMember reader = network.requireMember(userId);
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneId.systemDefault()));
        LocalDateTime weekCutoff = now.minus(WEEK);
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        List<NetworkPageView> recentRows = views.findByMemberIdAndViewedAtAfterOrderByViewedAtDesc(userId, now.minus(KEPT));
        Map<Long, NetworkPageView> latest = new LinkedHashMap<>();
        for (NetworkPageView view : recentRows) {
            if (!blocked.contains(view.getViewerId())) {
                latest.putIfAbsent(view.getViewerId(), view);
            }
        }
        // The viewers and their cards read together, not one viewer at a time.
        Map<Long, NetworkMember> active = latest.isEmpty() ? Map.of() : members.findByUserIdInAndActiveTrue(latest.keySet()).stream()
            .collect(Collectors.toMap(NetworkMember::getUserId, member -> member));
        Map<Long, NetworkDtos.MemberCard> cards = active.isEmpty() ? Map.of() : network.liveCards(active.values());
        // Count thisWeek only for active non-deleted, non-blocked viewers.
        int thisWeek = 0;
        for (NetworkPageView view : recentRows) {
            if (!blocked.contains(view.getViewerId()) && cards.containsKey(view.getViewerId()) && view.getViewedAt().isAfter(weekCutoff)) {
                thisWeek++;
            }
        }
        List<NetworkDtos.PageViewer> allNamed = new ArrayList<>();
        int anonymous = 0;
        int counted = 0;
        for (Map.Entry<Long, NetworkPageView> entry : latest.entrySet()) {
            NetworkDtos.MemberCard card = cards.get(entry.getKey());
            if (card == null) {
                continue;
            }
            counted++;
            NetworkPageView visit = entry.getValue();
            boolean visitPrivate = visit.getPrivateVisit() != null ?
                Boolean.TRUE.equals(visit.getPrivateVisit()) : active.get(entry.getKey()).viewsPrivately();
            if (reader.viewsPrivately() || visitPrivate) {
                anonymous++;
            } else {
                allNamed.add(new NetworkDtos.PageViewer(card, visit.getViewedAt()));
            }
        }
        int safePage = Math.max(0, page);
        int from = Math.min(safePage * NAMED, allNamed.size());
        int to = Math.min(from + NAMED, allNamed.size());
        List<NetworkDtos.PageViewer> slice = allNamed.subList(from, to);
        boolean more = to < allNamed.size();
        return new NetworkDtos.PageViews(counted, thisWeek, slice, anonymous, reader.viewsPrivately(), safePage, more, reader.getVersion());
    }

    /** Browses privately, or no longer. */
    @Transactional
    public NetworkDtos.PageViews setPrivateViewing(Long userId, boolean on) {
        return setPrivateViewing(userId, on, null);
    }

    /** Browses privately, or no longer, enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkDtos.PageViews setPrivateViewing(Long userId, boolean on, Long version) {
        NetworkMember member = network.requireMember(userId);
        requireNotSuspended(userId);
        OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
        member.setPrivateViewing(on);
        members.saveAndFlush(member);
        return viewers(userId);
    }

    /** Every night, the views older than 90 days go. */
    @Scheduled(cron = "0 50 3 * * *", zone = "Europe/Paris")
    @Transactional
    public void dropOld() {
        int dropped = views.deleteViewedBefore(LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minus(KEPT));
        if (dropped > 0) {
            log.info("Dropped {} page views older than 90 days", dropped);
        }
    }
}
