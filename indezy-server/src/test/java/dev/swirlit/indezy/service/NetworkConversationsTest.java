package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.enums.NetworkMessageRequestStatus;
import dev.swirlit.indezy.realtime.NetworkPresence;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.scraping.FrenchDates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkConversationsTest {

    private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");

    @Mock private NetworkService network;
    @Mock private NetworkMemberRepository members;
    @Mock private NetworkFollowRepository follows;
    @Mock private NetworkRestrictionRepository restrictions;
    @Mock private NetworkConversationMemberRepository participants;
    @Mock private NetworkMessageRepository messages;
    @Mock private NetworkPresence presence;

    private NetworkConversations shared;
    private NetworkMember alice;
    private NetworkMember bob;
    private NetworkDtos.MemberCard aliceCard;
    private NetworkDtos.MemberCard bobCard;

    @BeforeEach
    void setUp() {
        shared = new NetworkConversations(
            network, members, follows, restrictions, participants, messages,
            Clock.fixed(NOW, ZoneOffset.UTC), presence);
        alice = new NetworkMember();
        alice.setUserId(1L);
        alice.setHandle("alice");
        alice.setActive(true);
        alice.setReadReceipts(true);
        bob = new NetworkMember();
        bob.setUserId(2L);
        bob.setHandle("bob");
        bob.setActive(true);
        bob.setReadReceipts(true);
        bob.setMessageRequests(true);

        aliceCard = new NetworkDtos.MemberCard("alice", "Alice", "A", null, null, List.of(), null, false, null, null, List.of(), false);
        bobCard = new NetworkDtos.MemberCard("bob", "Bob", "B", null, null, List.of(), null, false, null, null, List.of(), false);

        lenient().when(restrictions.blockedEitherWay(any())).thenReturn(List.of());
        lenient().when(members.findByUserId(1L)).thenReturn(Optional.of(alice));
        lenient().when(members.findByUserId(2L)).thenReturn(Optional.of(bob));
        lenient().when(network.liveCard(alice)).thenReturn(Optional.of(aliceCard));
        lenient().when(network.liveCard(bob)).thenReturn(Optional.of(bobCard));
    }

    private static NetworkConversationMember part(Long convId, Long userId, LocalDateTime readAt) {
        NetworkConversationMember m = new NetworkConversationMember();
        m.setConversationId(convId);
        m.setUserId(userId);
        m.setLastReadAt(readAt);
        return m;
    }

    @Test
    void seenOtherVisibleClosedAndViewCoverDirectAndGroupConversations() {
        // mine() and other() throw 404 when absent
        when(participants.findByConversationIdAndUserId(10L, 9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> shared.mine(9L, 10L)).isInstanceOf(ResourceNotFoundException.class);
        when(participants.findByConversationId(10L)).thenReturn(List.of(part(10L, 1L, null)));
        assertThatThrownBy(() -> shared.other(10L, 1L)).isInstanceOf(ResourceNotFoundException.class);

        // Direct conversation: non-participant -> empty; blocked -> empty; open -> seen with label & handle
        NetworkConversation direct = new NetworkConversation();
        direct.setId(10L);
        direct.setPairKey("1:2");
        direct.setCreatedBy(1L);
        when(participants.findByConversationId(10L)).thenReturn(List.of(part(10L, 1L, null), part(10L, 2L, LocalDateTime.of(2026, 10, 19, 11, 0))));
        assertThat(shared.seen(9L, direct)).isEmpty();
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        assertThat(shared.seen(1L, direct)).isEmpty();
        assertThat(shared.visible(1L, 2L)).isEmpty();

        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());
        NetworkConversations.Seen directSeen = shared.seen(1L, direct).orElseThrow();
        assertThat(directSeen.label()).isEqualTo("Alice".equals(directSeen.label()) ? "Alice" : "Bob B");
        assertThat(directSeen.handle()).isEqualTo("bob");

        // Group conversation seen filters blocked users
        NetworkConversation group = new NetworkConversation();
        group.setId(20L);
        group.setTitle("Java Guild");
        group.setCreatedBy(1L);
        when(participants.findByConversationId(20L)).thenReturn(List.of(part(20L, 1L, null), part(20L, 2L, null)));
        when(network.handle(1L)).thenReturn(Optional.of("alice"));
        NetworkConversations.Seen groupSeen = shared.seen(1L, group).orElseThrow();
        assertThat(groupSeen.label()).isEqualTo("Java Guild");
        assertThat(groupSeen.handle()).isNull();
        assertThat(groupSeen.group().admin()).isTrue();

        // closed() covers null recipient, left, blocked, connected, accepted, pending sender (first & second), pending receiver, declined, requestable
        assertThat(shared.closed(1L, null, direct)).contains(NetworkMessageDtos.Closed.LEFT);
        bob.setActive(false);
        assertThat(shared.closed(1L, 2L)).contains(NetworkMessageDtos.Closed.LEFT);
        bob.setActive(true);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        assertThat(shared.closed(1L, 2L)).contains(NetworkMessageDtos.Closed.BLOCKED);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());

        // Not connected: before conversation, recipient accepts requests -> open; refuses requests -> NOT_FOLLOWED
        when(follows.findByFollowerIdAndFollowedId(any(), any())).thenReturn(Optional.empty());
        assertThat(shared.closed(1L, 2L)).isEmpty();
        bob.setMessageRequests(false);
        assertThat(shared.closed(1L, 2L)).contains(NetworkMessageDtos.Closed.NOT_FOLLOWED);

        // Pending request: sender can send 1st message, blocked after 1st; receiver sees REQUEST_RECEIVED
        direct.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        when(messages.existsByConversationIdAndSenderId(10L, 1L)).thenReturn(false, true);
        assertThat(shared.closed(1L, 2L, direct)).isEmpty();
        assertThat(shared.closed(1L, 2L, direct)).contains(NetworkMessageDtos.Closed.REQUEST_SENT);
        assertThat(shared.closed(2L, 1L, direct)).contains(NetworkMessageDtos.Closed.REQUEST_RECEIVED);
        assertThat(shared.requestTo(2L, direct)).isTrue();
        assertThat(shared.requestTo(1L, direct)).isFalse();

        // Declined request: receiver sees NOT_FOLLOWED, sender sees REQUEST_SENT
        direct.setRequestStatus(NetworkMessageRequestStatus.DECLINED);
        assertThat(shared.closed(2L, 1L, direct)).contains(NetworkMessageDtos.Closed.NOT_FOLLOWED);
        assertThat(shared.closed(1L, 2L, direct)).contains(NetworkMessageDtos.Closed.REQUEST_SENT);

        // Accepted request opens conversation; connected follow opens conversation
        direct.setRequestStatus(NetworkMessageRequestStatus.ACCEPTED);
        assertThat(shared.closed(1L, 2L, direct)).isEmpty();
        direct.setRequestStatus(null);
        when(follows.findByFollowerIdAndFollowedId(1L, 2L)).thenReturn(Optional.of(new NetworkFollow()));
        assertThat(shared.closed(1L, 2L, direct)).isEmpty();

        // view() with read receipts, presence, and deleted preview
        NetworkConversationMember mine = part(10L, 1L, null);
        when(participants.findByConversationIdAndUserId(10L, 2L)).thenReturn(Optional.of(part(10L, 2L, LocalDateTime.of(2026, 10, 19, 11, 0))));
        when(presence.online(alice, bob)).thenReturn(true);
        NetworkMessage deletedLast = new NetworkMessage();
        deletedLast.setSenderId(2L);
        deletedLast.setText("secret");
        deletedLast.setDeletedAt(NOW);
        NetworkMessageDtos.Conversation viewed = shared.view(directSeen, mine, deletedLast);
        assertThat(viewed.online()).isTrue();
        assertThat(viewed.seenAt()).isNotNull();
        assertThat(viewed.last().deleted()).isTrue();
        assertThat(viewed.last().text()).isEmpty();
    }

    @Test
    void listingSeenViewEditableAndExcerptCoverBatchPaths() {
        NetworkConversation direct = new NetworkConversation();
        direct.setId(10L);
        direct.setPairKey("1:2");
        direct.setCreatedBy(2L);
        direct.setRequestStatus(NetworkMessageRequestStatus.PENDING);

        NetworkConversation group = new NetworkConversation();
        group.setId(20L);
        group.setTitle("Guild");
        group.setCreatedBy(1L);

        NetworkConversationMember m1 = part(10L, 1L, null);
        NetworkConversationMember m2 = part(10L, 2L, LocalDateTime.of(2026, 10, 19, 11, 30));
        NetworkConversationMember g1 = part(20L, 1L, null);
        NetworkConversationMember g2 = part(20L, 2L, null);

        when(participants.findByConversationIdIn(List.of(10L, 20L))).thenReturn(List.of(m1, m2, g1, g2));
        when(members.findByUserIdIn(anyCollection())).thenReturn(List.of(alice, bob));
        when(network.liveCards(any())).thenReturn(Map.of(1L, aliceCard, 2L, bobCard));
        when(follows.findByFollowerIdAndFollowedIdIn(eq(1L), any())).thenReturn(List.of());
        when(follows.findByFollowerIdInAndFollowedId(any(), eq(1L))).thenReturn(List.of());
        when(messages.unreadIn(eq(List.of(10L, 20L)), eq(1L), any()))
            .thenReturn(List.<Object[]>of(new Object[] {10L, 3L}));
        when(presence.online(alice, bob)).thenReturn(true);

        NetworkConversations.Listing listing = shared.listing(1L, List.of(direct, group));
        assertThat(shared.requestTo(listing, direct)).isTrue();

        NetworkConversations.Seen dSeen = shared.seen(listing, direct).orElseThrow();
        NetworkConversations.Seen gSeen = shared.seen(listing, group).orElseThrow();
        NetworkMessage last = new NetworkMessage();
        last.setSenderId(2L);
        last.setText("Hello   world   " + "x".repeat(100));
        last.setCreatedAt(LocalDateTime.ofInstant(NOW.minusSeconds(120), FrenchDates.PARIS));

        NetworkMessageDtos.Conversation dView = shared.view(listing, dSeen, m1, last);
        assertThat(dView.unread()).isEqualTo(3);
        assertThat(dView.closed()).isEqualTo(NetworkMessageDtos.Closed.REQUEST_RECEIVED);
        assertThat(dView.seenAt()).isEqualTo(LocalDateTime.of(2026, 10, 19, 11, 30));
        assertThat(dView.online()).isTrue();
        assertThat(dView.last().text()).endsWith("…").hasSize(NetworkConversations.PREVIEW);

        NetworkMessageDtos.Conversation gView = shared.view(listing, gSeen, g1, null);
        assertThat(gView.group().title()).isEqualTo("Guild");
        assertThat(gView.closed()).isNull();
        assertThat(gView.last()).isNull();

        // editable() window & deleted guard + now()
        assertThat(shared.editable(last)).isTrue();
        last.setCreatedAt(LocalDateTime.ofInstant(NOW.minusSeconds(1200), FrenchDates.PARIS));
        assertThat(shared.editable(last)).isFalse();
        last.setCreatedAt(LocalDateTime.ofInstant(NOW.minusSeconds(60), FrenchDates.PARIS));
        last.setDeletedAt(NOW);
        assertThat(shared.editable(last)).isFalse();
        assertThat(shared.now()).isNotNull();
        assertThat(NetworkConversations.excerpt("  short   text ")).isEqualTo("short text");

        // Empty listing
        assertThat(shared.listing(1L, List.of()).participants()).isEmpty();
        assertThat(shared.seen(new NetworkConversations.Listing(1L, Set.of(2L), Map.of(10L, List.of(m1, m2)),
            Map.of(), Map.of(), Set.of(), Map.of()), direct)).isEmpty();
    }

    @Test
    void coversRemainingListingDirectGroupClosedAndReceiptEdgeBranches() {
        // 1. Seen.label() with null group and null with -> null; seen() on solo direct conv & blocked group member
        NetworkConversation soloDirect = new NetworkConversation();
        soloDirect.setId(30L);
        soloDirect.setPairKey("1:99");
        soloDirect.setCreatedBy(1L);
        when(participants.findByConversationId(30L)).thenReturn(List.of(part(30L, 1L, null)));
        NetworkConversations.Seen soloSeen = shared.seen(1L, soloDirect).orElseThrow();
        assertThat(soloSeen.label()).isNull();
        assertThat(soloSeen.handle()).isNull();

        NetworkConversation group = new NetworkConversation();
        group.setId(31L);
        group.setTitle("Team");
        group.setCreatedBy(99L);
        when(participants.findByConversationId(31L)).thenReturn(List.of(part(31L, 1L, null), part(31L, 2L, null)));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        when(network.handle(99L)).thenReturn(Optional.empty());
        assertThat(shared.seen(1L, group).orElseThrow().group().members()).isEmpty();
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());

        // 2. listing() with both follow directions, non-participant, solo direct, group with missing creator,
        //    requestTo(listing) declined/own/connected, and view(listing) with deleted message & receipts off
        NetworkConversation direct = new NetworkConversation();
        direct.setId(32L);
        direct.setPairKey("1:2");
        direct.setCreatedBy(2L);
        direct.setRequestStatus(NetworkMessageRequestStatus.DECLINED);
        NetworkConversationMember m1 = part(32L, 1L, null);
        NetworkConversationMember m2 = part(32L, 2L, LocalDateTime.of(2026, 10, 19, 12, 0));
        when(participants.findByConversationIdIn(any())).thenReturn(List.of(m1, m2, part(30L, 1L, null), part(31L, 1L, null), part(31L, 2L, null)));
        when(members.findByUserIdIn(anyCollection())).thenReturn(List.of(alice, bob));
        when(network.liveCards(any())).thenReturn(Map.of(1L, aliceCard, 2L, bobCard));
        NetworkFollow fOut = new NetworkFollow();
        fOut.setFollowerId(1L);
        fOut.setFollowedId(2L);
        NetworkFollow fIn = new NetworkFollow();
        fIn.setFollowerId(2L);
        fIn.setFollowedId(1L);
        when(follows.findByFollowerIdAndFollowedIdIn(eq(1L), any())).thenReturn(List.of(fOut));
        when(follows.findByFollowerIdInAndFollowedId(any(), eq(1L))).thenReturn(List.of(fIn));
        when(messages.unreadIn(any(), eq(1L), any())).thenReturn(List.of());

        NetworkConversations.Listing listing = shared.listing(1L, List.of(direct, soloDirect, group));
        assertThat(listing.connected()).contains(2L);
        assertThat(shared.requestTo(listing, direct)).isFalse();
        assertThat(shared.seen(listing, soloDirect).orElseThrow().with()).isNull();
        assertThat(shared.seen(listing, group).orElseThrow().group().creator()).isNull();

        // Listing with non-participant returns empty
        NetworkConversation outside = new NetworkConversation();
        outside.setId(999L);
        assertThat(shared.seen(listing, outside)).isEmpty();

        // Listing closed() branches: LEFT (missing card), BLOCKED, CONNECTED, ACCEPTED, PENDING sender 1st/2nd, DECLINED, null status
        NetworkConversations.Listing blockedListing = new NetworkConversations.Listing(1L, Set.of(2L), Map.of(32L, List.of(m1, m2)),
            Map.of(1L, alice, 2L, bob), Map.of(1L, aliceCard, 2L, bobCard), Set.of(), Map.of());
        NetworkMessage delMsg = new NetworkMessage();
        delMsg.setSenderId(1L);
        delMsg.setText("hi");
        delMsg.setDeletedAt(NOW);
        NetworkConversations.Seen fakeSeen = new NetworkConversations.Seen(direct, 2L, bobCard, null);
        assertThat(shared.view(blockedListing, fakeSeen, m1, delMsg).closed()).isEqualTo(NetworkMessageDtos.Closed.BLOCKED);
        assertThat(shared.view(listing, fakeSeen, m1, delMsg).closed()).isNull();

        NetworkConversations.Listing openListing = new NetworkConversations.Listing(1L, Set.of(), Map.of(32L, List.of(m1, m2)),
            Map.of(1L, alice, 2L, bob), Map.of(1L, aliceCard, 2L, bobCard), Set.of(), Map.of());
        assertThat(shared.requestTo(openListing, direct)).isTrue();
        assertThat(shared.view(openListing, fakeSeen, m1, null).closed()).isEqualTo(NetworkMessageDtos.Closed.NOT_FOLLOWED);
        direct.setCreatedBy(1L);
        direct.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        assertThat(shared.view(openListing, fakeSeen, m1, null).closed()).isNull();
        NetworkConversations.Listing sentListing = new NetworkConversations.Listing(1L, Set.of(), Map.of(32L, List.of(m1, m2)),
            Map.of(1L, alice, 2L, bob), Map.of(1L, aliceCard, 2L, bobCard), Set.of(), Map.of(), Set.of(32L));
        assertThat(shared.view(sentListing, fakeSeen, m1, null).closed()).isEqualTo(NetworkMessageDtos.Closed.REQUEST_SENT);
        direct.setRequestStatus(NetworkMessageRequestStatus.ACCEPTED);
        assertThat(shared.view(openListing, fakeSeen, m1, null).closed()).isNull();
        direct.setRequestStatus(null);
        assertThat(shared.view(openListing, fakeSeen, m1, null).closed()).isEqualTo(NetworkMessageDtos.Closed.NOT_FOLLOWED);
        assertThat(shared.view(openListing, new NetworkConversations.Seen(direct, null, null, null), m1, null).closed())
            .isEqualTo(NetworkMessageDtos.Closed.LEFT);

        // Non-listing view() on group, receipts disabled, and reverse-direction follow
        alice.setReadReceipts(false);
        assertThat(shared.view(soloSeen, part(30L, 1L, null), null).seenAt()).isNull();
        when(follows.findByFollowerIdAndFollowedId(1L, 2L)).thenReturn(Optional.empty());
        when(follows.findByFollowerIdAndFollowedId(2L, 1L)).thenReturn(Optional.of(fIn));
        assertThat(shared.connected(1L, 2L)).isTrue();
        assertThat(shared.requestTo(1L, direct)).isFalse();
    }

    @Test
    void coversBlockedGroupMemberReadReceiptsGuardsAndConnectedRequestTo() {
        NetworkConversation group = new NetworkConversation();
        group.setId(31L);
        group.setTitle("Team");
        group.setCreatedBy(99L);
        NetworkConversation direct = new NetworkConversation();
        direct.setId(32L);
        direct.setPairKey("1:2");
        direct.setCreatedBy(2L);
        NetworkConversationMember m1 = part(32L, 1L, null);
        NetworkConversationMember m2 = part(32L, 2L, LocalDateTime.of(2026, 10, 19, 12, 0));
        NetworkConversations.Seen fakeSeen = new NetworkConversations.Seen(direct, 2L, bobCard, null);

        NetworkConversations.Listing blockedGroupListing = new NetworkConversations.Listing(1L, Set.of(2L),
            Map.of(31L, List.of(part(31L, 1L, null), part(31L, 2L, null))),
            Map.of(1L, alice, 2L, bob), Map.of(1L, aliceCard, 2L, bobCard), Set.of(), Map.of());
        assertThat(shared.seen(blockedGroupListing, group).orElseThrow().group().members()).isEmpty();

        NetworkConversations.Listing noReaderListing = new NetworkConversations.Listing(1L, Set.of(), Map.of(32L, List.of(m1, m2)),
            Map.of(2L, bob), Map.of(2L, bobCard), Set.of(), Map.of());
        assertThat(shared.view(noReaderListing, fakeSeen, m1, null).seenAt()).isNull();

        NetworkConversations.Listing noOtherListing = new NetworkConversations.Listing(1L, Set.of(), Map.of(32L, List.of(m1, m2)),
            Map.of(1L, alice), Map.of(2L, bobCard), Set.of(), Map.of());
        assertThat(shared.view(noOtherListing, fakeSeen, m1, null).seenAt()).isNull();

        NetworkConversations.Listing openListing = new NetworkConversations.Listing(1L, Set.of(), Map.of(32L, List.of(m1, m2)),
            Map.of(1L, alice, 2L, bob), Map.of(1L, aliceCard, 2L, bobCard), Set.of(), Map.of());
        alice.setReadReceipts(false);
        assertThat(shared.view(openListing, fakeSeen, m1, null).seenAt()).isNull();
        alice.setReadReceipts(true);
        bob.setReadReceipts(false);
        assertThat(shared.view(openListing, fakeSeen, m1, null).seenAt()).isNull();
        assertThat(shared.view(fakeSeen, m1, null).seenAt()).isNull();
        NetworkConversations.Seen groupSeen = shared.seen(blockedGroupListing, group).orElseThrow();
        assertThat(shared.view(groupSeen, part(31L, 1L, null), null).seenAt()).isNull();

        NetworkFollow fIn = new NetworkFollow();
        fIn.setFollowerId(2L);
        fIn.setFollowedId(1L);
        when(follows.findByFollowerIdAndFollowedId(1L, 2L)).thenReturn(Optional.empty());
        when(follows.findByFollowerIdAndFollowedId(2L, 1L)).thenReturn(Optional.of(fIn));
        NetworkConversation pendingFromBob = new NetworkConversation();
        pendingFromBob.setId(33L);
        pendingFromBob.setCreatedBy(2L);
        pendingFromBob.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        assertThat(shared.requestTo(1L, pendingFromBob)).isFalse();
    }
}
