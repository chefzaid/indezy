package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPageView;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPageViewRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkPageViewServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-20T12:00:00Z");
    private static final LocalDateTime NOW_DT = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

    @Mock private NetworkService network;
    @Mock private NetworkFollowService follows;
    @Mock private NetworkMemberRepository members;
    @Mock private NetworkPageViewRepository views;
    @Mock private NetworkRestrictionRepository restrictions;

    private NetworkPageViewService service;

    @BeforeEach
    void setUp() {
        service = new NetworkPageViewService(network, follows, members, views, restrictions, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static NetworkMember member(Long id, boolean priv) {
        NetworkMember m = new NetworkMember();
        m.setUserId(id);
        m.setHandle("u" + id);
        m.setActive(true);
        m.setPrivateViewing(priv);
        return m;
    }

    private static NetworkDtos.MemberCard card(Long id) {
        return new NetworkDtos.MemberCard("u" + id, "First" + id, "Last", null, null, List.of(), null, false, null, null, List.of(), false);
    }

    private static NetworkPageView view(Long viewerId, Long memberId, LocalDateTime at, Boolean privateVisit) {
        NetworkPageView v = new NetworkPageView();
        v.setViewerId(viewerId);
        v.setMemberId(memberId);
        v.setViewedOn(at.toLocalDate());
        v.setViewedAt(at);
        v.setPrivateVisit(privateVisit);
        return v;
    }

    @Test
    void recordIgnoresSelfCreatesNewAndUpdatesExistingView() {
        NetworkMember alice = member(1L, false);
        NetworkMember bob = member(2L, false);
        when(network.requireMember(1L)).thenReturn(alice);
        when(follows.visible(alice, "u1")).thenReturn(alice);
        service.record(1L, "u1");
        verify(views, never()).saveAndFlush(any());

        when(follows.visible(alice, "u2")).thenReturn(bob);
        when(views.findByViewerIdAndMemberIdAndViewedOn(1L, 2L, NOW_DT.toLocalDate())).thenReturn(Optional.empty());
        service.record(1L, "u2");
        verify(views).saveAndFlush(any(NetworkPageView.class));

        NetworkPageView existing = view(1L, 2L, NOW_DT.minusHours(2), false);
        alice.setPrivateViewing(true);
        when(views.findByViewerIdAndMemberIdAndViewedOn(1L, 2L, NOW_DT.toLocalDate())).thenReturn(Optional.of(existing));
        service.record(1L, "u2");
        assertThat(existing.getPrivateVisit()).isTrue();
    }

    @Test
    void viewersCoversEmptyBlockedInactivePrivateVisitFallbackPaginationSetPrivateAndDropOld() {
        NetworkMember reader = member(1L, false);
        when(network.requireMember(1L)).thenReturn(reader);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(99L));

        // 1. Empty recent rows
        when(views.findByMemberIdAndViewedAtAfterOrderByViewedAtDesc(eq(1L), any())).thenReturn(List.of());
        NetworkDtos.PageViews empty = service.viewers(1L);
        assertThat(empty.viewers()).isZero();
        assertThat(empty.more()).isFalse();

        // 2. Mix: blocked (99), inactive/no-card (98), old (>7d) named (2), recent privateVisit=true (3),
        //    recent privateVisit=null fallback to member.viewsPrivately=true (4), plus 51 named viewers to trigger pagination
        List<NetworkPageView> rows = new ArrayList<>();
        rows.add(view(99L, 1L, NOW_DT.minusHours(1), false));
        rows.add(view(98L, 1L, NOW_DT.minusHours(1), false));
        rows.add(view(2L, 1L, NOW_DT.minusDays(10), false));
        rows.add(view(3L, 1L, NOW_DT.minusHours(2), true));
        rows.add(view(4L, 1L, NOW_DT.minusHours(3), null));
        List<NetworkMember> activeMembers = new ArrayList<>(List.of(member(2L, false), member(3L, false), member(4L, true)));
        Map<Long, NetworkDtos.MemberCard> liveCards = new HashMap<>();
        liveCards.put(2L, card(2L));
        liveCards.put(3L, card(3L));
        liveCards.put(4L, card(4L));
        for (long id = 10L; id < 61L; id++) {
            rows.add(view(id, 1L, NOW_DT.minusHours(4), false));
            activeMembers.add(member(id, false));
            liveCards.put(id, card(id));
        }

        when(views.findByMemberIdAndViewedAtAfterOrderByViewedAtDesc(eq(1L), any())).thenReturn(rows);
        when(members.findByUserIdInAndActiveTrue(anyCollection())).thenReturn(activeMembers);
        when(network.liveCards(any())).thenReturn(liveCards);

        NetworkDtos.PageViews page0 = service.viewers(1L, 0);
        assertThat(page0.viewers()).isEqualTo(54);
        assertThat(page0.viewsThisWeek()).isEqualTo(53);
        assertThat(page0.anonymous()).isEqualTo(2);
        assertThat(page0.named()).hasSize(NetworkPageViewService.NAMED);
        assertThat(page0.more()).isTrue();

        NetworkDtos.PageViews page1 = service.viewers(1L, 1);
        assertThat(page1.named()).hasSize(2);
        assertThat(page1.more()).isFalse();

        // Private reader hides all viewer names + setPrivateViewing persists
        NetworkDtos.PageViews privateMode = service.setPrivateViewing(1L, true);
        assertThat(privateMode.privateViewing()).isTrue();
        assertThat(privateMode.named()).isEmpty();
        assertThat(privateMode.anonymous()).isEqualTo(54);
        verify(members).saveAndFlush(reader);

        // Active empty when all non-blocked viewers are inactive
        when(views.findByMemberIdAndViewedAtAfterOrderByViewedAtDesc(eq(1L), any())).thenReturn(List.of(view(98L, 1L, NOW_DT, false)));
        when(members.findByUserIdInAndActiveTrue(anyCollection())).thenReturn(List.of());
        assertThat(service.viewers(1L).viewers()).isZero();

        // dropOld: 0 and >0
        when(views.deleteViewedBefore(any())).thenReturn(0, 5);
        service.dropOld();
        service.dropOld();
    }
}
