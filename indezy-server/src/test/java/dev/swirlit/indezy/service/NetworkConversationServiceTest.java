package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.NetworkMessageReaction;
import dev.swirlit.indezy.model.NetworkOpportunityCard;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.NetworkFileKind;
import dev.swirlit.indezy.model.enums.NetworkMessageRequestStatus;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import dev.swirlit.indezy.pdf.ConversationPdfRenderer;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkMessageReactionRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkConversationServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);

    @Mock
    private NetworkService network;
    @Mock
    private NetworkFollowService follows;
    @Mock
    private NetworkConversations shared;
    @Mock
    private NetworkMessageLimits limits;
    @Mock
    private NetworkConversationRepository conversations;
    @Mock
    private NetworkConversationMemberRepository participants;
    @Mock
    private NetworkMessageRepository messages;
    @Mock
    private ConversationPdfRenderer pdf;
    @Mock
    private NetworkEvents events;
    @Mock
    private NetworkFileService files;
    @Mock
    private NetworkMessageReactionRepository reactions;

    private NetworkConversationService service;

    @BeforeEach
    void setUp() {
        service = new NetworkConversationService(network, follows, shared, limits, conversations, participants,
            messages, pdf, FIXED_CLOCK, events);
        service.setPdfExtras(files, reactions);
    }

    private NetworkMember member(long userId, String handle) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setHandle(handle);
        return m;
    }

    private NetworkDtos.MemberCard card(String handle, String first, String last) {
        return new NetworkDtos.MemberCard(handle, first, last, null, null, List.of(), null, false, null, null, List.of(), false);
    }

    private NetworkMessageDtos.Conversation dto(long id, LocalDateTime lastAt) {
        return new NetworkMessageDtos.Conversation(id, card("bob", "Bob", "Roy"), null, null, 0, false, false, null, lastAt, null, false, null, null);
    }

    @Test
    void openHandlesSelfGuardExistingClosedConnectedAndMessageRequest() {
        NetworkMember alice = member(1L, "alice");
        NetworkMember bob = member(2L, "bob");
        when(network.requireMember(1L)).thenReturn(alice);
        when(follows.visible(alice, "alice")).thenReturn(alice);
        assertThatThrownBy(() -> service.open(1L, "alice")).isInstanceOf(InvalidStateException.class);

        when(follows.visible(alice, "bob")).thenReturn(bob);
        String pair = NetworkConversation.pairKey(1L, 2L);

        // Closed -> 409 with reason
        when(conversations.findByPairKey(pair)).thenReturn(Optional.empty());
        when(shared.closed(1L, 2L)).thenReturn(Optional.of(NetworkMessageDtos.Closed.BLOCKED));
        assertThatThrownBy(() -> service.open(1L, "bob")).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("blocks");

        // All closed reasons covered
        for (NetworkMessageDtos.Closed c : NetworkMessageDtos.Closed.values()) {
            assertThat(NetworkConversationService.reason(c)).isNotBlank();
        }

        // Open as pending message request when not connected
        when(shared.closed(1L, 2L)).thenReturn(Optional.empty());
        when(shared.connected(1L, 2L)).thenReturn(false);
        when(conversations.save(any(NetworkConversation.class))).thenAnswer(inv -> {
            NetworkConversation c = inv.getArgument(0);
            c.setId(10L);
            return c;
        });
        NetworkConversationMember mine = new NetworkConversationMember();
        mine.setConversationId(10L);
        mine.setUserId(1L);
        when(shared.mine(1L, 10L)).thenReturn(mine);
        when(messages.latest(List.of(10L))).thenReturn(List.of());
        NetworkConversations.Seen seen = new NetworkConversations.Seen(new NetworkConversation(), 2L, card("bob", "Bob", "Roy"), null);
        when(shared.seen(eq(1L), any(NetworkConversation.class))).thenReturn(Optional.of(seen));
        when(shared.view(eq(seen), eq(mine), any())).thenReturn(dto(10L, null));

        NetworkMessageDtos.Conversation opened = service.open(1L, "bob");
        assertThat(opened.id()).isEqualTo(10L);
        verify(limits).request(1L);

        // Existing conversation returned directly
        NetworkConversation existing = new NetworkConversation();
        existing.setId(10L);
        when(conversations.findByPairKey(pair)).thenReturn(Optional.of(existing));
        assertThat(service.open(1L, "bob").id()).isEqualTo(10L);
    }

    @Test
    void answerSettingsReadUnreadAndExportCoverRequestAndNormalFlows() {
        when(network.isMember(99L)).thenReturn(false);
        assertThat(service.unread(99L).conversations()).isZero();

        NetworkConversation pending = new NetworkConversation();
        pending.setId(20L);
        pending.setCreatedBy(2L);
        pending.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        pending.setLastMessageAt(LocalDateTime.of(2026, 12, 9, 12, 0));

        NetworkConversationMember mine = new NetworkConversationMember();
        mine.setConversationId(20L);
        mine.setUserId(1L);
        when(shared.mine(1L, 20L)).thenReturn(mine);
        when(conversations.findById(20L)).thenReturn(Optional.of(pending));
        NetworkConversations.Seen seen = new NetworkConversations.Seen(pending, 2L, card("bob", "Bob", "Roy"), null);
        when(shared.seen(1L, pending)).thenReturn(Optional.of(seen));
        when(messages.latest(List.of(20L))).thenReturn(List.of());
        when(shared.view(eq(seen), eq(mine), any())).thenReturn(dto(20L, pending.getLastMessageAt()));

        // Pending request read() must NOT emit read receipt
        service.read(1L, 20L);
        verify(events, never()).read(any(), any());

        // Settings update mute & archive
        service.settings(1L, 20L, new NetworkMessageDtos.Settings(true, true));
        assertThat(mine.isMuted()).isTrue();
        assertThat(mine.isArchived()).isTrue();

        // Answer accept emits message event
        when(shared.requestTo(1L, pending)).thenReturn(true);
        assertThat(service.answer(1L, 20L, true)).isPresent();
        verify(events).message(List.of(1L, 2L), 20L);

        // Now accepted: read() emits read receipt
        when(shared.now()).thenReturn(LocalDateTime.of(2026, 12, 10, 11, 0));
        when(participants.findByConversationId(20L)).thenReturn(List.of(mine));
        service.read(1L, 20L);
        verify(events).read(List.of(1L), 20L);

        // Answer already accepted -> 409
        assertThatThrownBy(() -> service.answer(1L, 20L, false)).isInstanceOf(InvalidStateException.class);

        // Decline returns empty
        pending.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        assertThat(service.answer(1L, 20L, false)).isEmpty();

        // Export resolves group title and direct handle
        NetworkConversation group = new NetworkConversation();
        group.setId(30L);
        group.setTitle("Java Guild");
        when(conversations.findAllById(List.of(30L))).thenReturn(List.of(group));
        NetworkMessage msg = new NetworkMessage();
        msg.setConversationId(30L);
        msg.setText("Hello");
        when(messages.findBySenderIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(msg));
        assertThat(service.export(1L)).singleElement().satisfies(e -> assertThat(e.to()).isEqualTo("Java Guild"));
    }

    @Test
    void pdfRendersRepliesAttachmentsOpportunityCardAndReactionsInFrAndEn() {
        NetworkMember reader = member(1L, "alice");
        when(network.requireMember(1L)).thenReturn(reader);
        when(network.liveCard(reader)).thenReturn(Optional.of(card("alice", "Alice", "Dev")));

        NetworkConversation conv = new NetworkConversation();
        conv.setId(40L);
        when(conversations.findById(40L)).thenReturn(Optional.of(conv));
        NetworkConversations.Seen seen = new NetworkConversations.Seen(conv, 2L, card("bob", "Bob", "Roy"), null);
        when(shared.seen(1L, conv)).thenReturn(Optional.of(seen));

        NetworkMessage first = new NetworkMessage();
        first.setId(101L);
        first.setSenderId(1L);
        first.setText("Original");
        first.setCreatedAt(LocalDateTime.of(2026, 12, 10, 9, 0));
        NetworkOpportunityCard oppCard = new NetworkOpportunityCard();
        oppCard.setRole("Staff Java");
        oppCard.setDailyRate(750);
        oppCard.setCity("Paris");
        oppCard.setStartDate(LocalDate.of(2027, 1, 15));
        oppCard.setTechStack("Java, Kafka");
        first.setCard(oppCard);

        NetworkMessage reply = new NetworkMessage();
        reply.setId(102L);
        reply.setSenderId(2L);
        reply.setReplyToId(101L);
        reply.setText("Interested!");
        reply.setCreatedAt(LocalDateTime.of(2026, 12, 10, 9, 5));
        when(messages.findByConversationIdOrderByIdAsc(eq(40L), any())).thenReturn(List.of(first, reply));
        when(shared.card(2L)).thenReturn(Optional.of(card("bob", "Bob", "Roy")));

        when(files.forMessages(List.of(101L, 102L))).thenReturn(Map.of(
            101L, List.of(
                new NetworkFileDtos.File(1L, NetworkFileKind.DOCUMENT, "cv.pdf", "application/pdf", 500, null, null, null, 1, "/f/1", null),
                new NetworkFileDtos.File(2L, NetworkFileKind.DOCUMENT, "spec.pdf", "application/pdf", 4096, null, null, null, 2, "/f/2", null),
                new NetworkFileDtos.File(3L, NetworkFileKind.DOCUMENT, "deck.pdf", "application/pdf", 2_097_152, null, null, null, 10, "/f/3", null))));

        NetworkMessageReaction r1 = new NetworkMessageReaction();
        r1.setMessageId(102L);
        r1.setReaction(NetworkReaction.LIKE);
        NetworkMessageReaction r2 = new NetworkMessageReaction();
        r2.setMessageId(102L);
        r2.setReaction(NetworkReaction.BRAVO);
        NetworkMessageReaction r3 = new NetworkMessageReaction();
        r3.setMessageId(102L);
        r3.setReaction(NetworkReaction.FUNNY);
        NetworkMessageReaction r4 = new NetworkMessageReaction();
        r4.setMessageId(102L);
        r4.setReaction(NetworkReaction.SUPPORT);
        NetworkMessageReaction r5 = new NetworkMessageReaction();
        r5.setMessageId(102L);
        r5.setReaction(NetworkReaction.WOW);
        when(reactions.findByMessageIdIn(List.of(101L, 102L))).thenReturn(List.of(r1, r2, r3, r4, r5));
        when(pdf.render(any(), any(), any())).thenReturn(new byte[]{1, 2, 3});

        ActivityReportService.PdfFile frFile = service.pdf(1L, 40L, DocumentLanguage.FR);
        assertThat(frFile.fileName()).isEqualTo("conversation-bob-2026-12-10.pdf");
        ActivityReportService.PdfFile enFile = service.pdf(1L, 40L, DocumentLanguage.EN);
        assertThat(enFile.content()).hasSize(3);

        // Missing conversation -> 404
        when(conversations.findById(999L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.pdf(1L, 999L, DocumentLanguage.FR)).isInstanceOf(ResourceNotFoundException.class);
        lenient().when(shared.other(40L, 1L)).thenReturn(2L);
    }

    @Test
    void coversListUnreadRequestsSettingsNullsPdfDeletedEmptyAndExportFallbacks() {
        NetworkMember alice = member(1L, "alice");
        when(network.requireMember(1L)).thenReturn(alice);
        when(network.isMember(1L)).thenReturn(true);

        // 1. list(): filters out missing conversation, empty conversation created by someone else, and incoming request; keeps own empty & active
        NetworkConversation ownEmpty = new NetworkConversation();
        ownEmpty.setId(50L);
        ownEmpty.setCreatedBy(1L);
        NetworkConversation otherEmpty = new NetworkConversation();
        otherEmpty.setId(51L);
        otherEmpty.setCreatedBy(2L);
        NetworkConversation pendingReq = new NetworkConversation();
        pendingReq.setId(52L);
        pendingReq.setCreatedBy(2L);
        pendingReq.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        pendingReq.setLastMessageAt(LocalDateTime.of(2026, 12, 9, 10, 0));
        NetworkConversation emptyPendingReq = new NetworkConversation();
        emptyPendingReq.setId(53L);
        emptyPendingReq.setCreatedBy(3L);
        emptyPendingReq.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        NetworkConversation mutedConv = new NetworkConversation();
        mutedConv.setId(54L);
        mutedConv.setCreatedBy(1L);
        mutedConv.setLastMessageAt(LocalDateTime.of(2026, 12, 8, 10, 0));

        NetworkConversationMember m50 = new NetworkConversationMember();
        m50.setConversationId(50L);
        NetworkConversationMember m51 = new NetworkConversationMember();
        m51.setConversationId(51L);
        NetworkConversationMember m52 = new NetworkConversationMember();
        m52.setConversationId(52L);
        NetworkConversationMember m53 = new NetworkConversationMember();
        m53.setConversationId(53L);
        NetworkConversationMember m54 = new NetworkConversationMember();
        m54.setConversationId(54L);
        m54.setMuted(true);
        NetworkConversationMember mMissing = new NetworkConversationMember();
        mMissing.setConversationId(55L);
        when(participants.findByUserId(1L)).thenReturn(List.of(m50, m51, m52, m53, m54, mMissing));
        when(conversations.findAllById(any())).thenReturn(List.of(ownEmpty, otherEmpty, pendingReq, emptyPendingReq, mutedConv));
        NetworkConversations.Listing listing = new NetworkConversations.Listing(
            1L, java.util.Set.of(), Map.of(), Map.of(), Map.of(), java.util.Set.of(), Map.of(50L, 2L, 54L, 5L));
        when(shared.listing(eq(1L), any())).thenReturn(listing);
        when(shared.requestTo(listing, ownEmpty)).thenReturn(false);
        when(shared.requestTo(listing, otherEmpty)).thenReturn(false);
        when(shared.requestTo(listing, pendingReq)).thenReturn(true);
        when(shared.requestTo(listing, emptyPendingReq)).thenReturn(true);
        when(shared.requestTo(listing, mutedConv)).thenReturn(false);
        NetworkConversations.Seen seen50 = new NetworkConversations.Seen(ownEmpty, 2L, card("bob", "Bob", "Roy"), null);
        NetworkConversations.Seen seen52 = new NetworkConversations.Seen(pendingReq, 2L, card("bob", "Bob", "Roy"), null);
        NetworkConversations.Seen seen54 = new NetworkConversations.Seen(mutedConv, 3L, card("c", "C", "D"), null);
        when(shared.seen(listing, ownEmpty)).thenReturn(Optional.of(seen50));
        when(shared.seen(listing, otherEmpty)).thenReturn(Optional.empty());
        when(shared.seen(listing, pendingReq)).thenReturn(Optional.of(seen52));
        when(shared.seen(listing, emptyPendingReq)).thenReturn(Optional.of(seen52));
        when(shared.seen(listing, mutedConv)).thenReturn(Optional.of(seen54));
        when(messages.latest(any())).thenReturn(List.of());
        when(shared.view(eq(listing), eq(seen50), eq(m50), any())).thenReturn(dto(50L, null));
        when(shared.view(eq(listing), eq(seen52), eq(m52), any())).thenReturn(dto(52L, pendingReq.getLastMessageAt()));
        when(shared.view(eq(listing), eq(seen54), eq(m54), any())).thenReturn(dto(54L, mutedConv.getLastMessageAt()));

        assertThat(service.list(1L, false)).hasSize(2);
        assertThat(service.requests(1L)).hasSize(1);
        NetworkMessageDtos.Unread unread = service.unread(1L);
        assertThat(unread.conversations()).isEqualTo(1);
        assertThat(unread.requests()).isEqualTo(1);

        // 2. settings with null muted/archived leaves values untouched
        when(shared.mine(1L, 50L)).thenReturn(m50);
        when(conversations.findById(50L)).thenReturn(Optional.of(ownEmpty));
        when(shared.seen(1L, ownEmpty)).thenReturn(Optional.of(seen50));
        when(shared.view(eq(seen50), eq(m50), any())).thenReturn(dto(50L, null));
        service.settings(1L, 50L, new NetworkMessageDtos.Settings(null, null));
        assertThat(m50.isMuted()).isFalse();
        assertThat(m50.isArchived()).isFalse();
    }

    @Test
    void coversPdfDeletedReplyEmptyCardsFormerMemberAndOrphanExport() {
        NetworkMember alice = member(1L, "alice");
        when(network.requireMember(1L)).thenReturn(alice);
        NetworkConversation ownEmpty = new NetworkConversation();
        ownEmpty.setId(50L);
        ownEmpty.setCreatedBy(1L);
        when(conversations.findById(50L)).thenReturn(Optional.of(ownEmpty));

        // pdf with null files/reactions, deleted message, reply to deleted/missing message, blank card fields, former-member filename
        service.setPdfExtras(null, null);
        NetworkMessage deleted = new NetworkMessage();
        deleted.setId(201L);
        deleted.setSenderId(2L);
        deleted.setDeletedAt(Instant.parse("2026-12-10T08:00:00Z"));
        deleted.setText("gone");
        NetworkMessage replyToDeleted = new NetworkMessage();
        replyToDeleted.setId(202L);
        replyToDeleted.setSenderId(2L);
        replyToDeleted.setReplyToId(201L);
        replyToDeleted.setEditedAt(Instant.parse("2026-12-10T09:00:00Z"));
        replyToDeleted.setText("edited");
        NetworkOpportunityCard sparseCard = new NetworkOpportunityCard();
        sparseCard.setRole("  ");
        replyToDeleted.setCard(sparseCard);
        NetworkMessage replyToMissing = new NetworkMessage();
        replyToMissing.setId(203L);
        replyToMissing.setSenderId(1L);
        replyToMissing.setReplyToId(999L);
        replyToMissing.setText("orphan reply");
        NetworkOpportunityCard roleOnlyCard = new NetworkOpportunityCard();
        roleOnlyCard.setRole("Dev");
        roleOnlyCard.setCity("  ");
        roleOnlyCard.setTechStack("  ");
        replyToMissing.setCard(roleOnlyCard);
        NetworkMessage nullRoleCardMsg = new NetworkMessage();
        nullRoleCardMsg.setId(204L);
        nullRoleCardMsg.setSenderId(1L);
        nullRoleCardMsg.setText("null role card");
        nullRoleCardMsg.setCard(new NetworkOpportunityCard());
        NetworkMessage nullFieldsCardMsg = new NetworkMessage();
        nullFieldsCardMsg.setId(205L);
        nullFieldsCardMsg.setSenderId(1L);
        nullFieldsCardMsg.setText("null fields card");
        NetworkOpportunityCard minCard = new NetworkOpportunityCard();
        minCard.setRole("Architect");
        nullFieldsCardMsg.setCard(minCard);
        when(messages.findByConversationIdOrderByIdAsc(eq(50L), any()))
            .thenReturn(List.of(deleted, replyToDeleted, replyToMissing, nullRoleCardMsg, nullFieldsCardMsg));
        when(shared.card(2L)).thenReturn(Optional.empty());
        when(network.liveCard(alice)).thenReturn(Optional.empty());
        when(pdf.render(any(), any(), any())).thenReturn(new byte[]{9});
        // Former member (handle == null, group == null) -> "conversation-former-member-50-..."
        NetworkConversations.Seen formerSeen = new NetworkConversations.Seen(ownEmpty, 2L, null, null);
        when(shared.seen(1L, ownEmpty)).thenReturn(Optional.of(formerSeen));
        assertThat(service.pdf(1L, 50L, DocumentLanguage.EN).fileName()).startsWith("conversation-former-member-50-");

        // Empty message list with non-null files & reactions exercises messageIds.isEmpty() == true
        service.setPdfExtras(files, reactions);
        when(messages.findByConversationIdOrderByIdAsc(eq(50L), any())).thenReturn(List.of());
        assertThat(service.pdf(1L, 50L, DocumentLanguage.FR).content()).hasSize(1);

        // 4. export with deleted conversation (null) and direct conversation handle
        NetworkMessage orphanMsg = new NetworkMessage();
        orphanMsg.setConversationId(999L);
        orphanMsg.setText("orphan");
        when(conversations.findAllById(List.of(999L))).thenReturn(List.of());
        when(messages.findBySenderIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(orphanMsg));
        assertThat(service.export(1L)).singleElement().satisfies(e -> assertThat(e.to()).isNull());
    }

    @Test
    void editableAndNowStayConsistentInBothUtcAndParisJvms() {
        java.util.TimeZone previous = java.util.TimeZone.getDefault();
        try {
            for (String zoneId : List.of("UTC", "Europe/Paris")) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zoneId));
                Instant instant = Instant.parse("2026-07-15T12:00:00Z");
                NetworkConversations convs = new NetworkConversations(
                    network,
                    org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkMemberRepository.class),
                    org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkFollowRepository.class),
                    org.mockito.Mockito.mock(dev.swirlit.indezy.repository.NetworkRestrictionRepository.class),
                    participants, messages,
                    Clock.fixed(instant, java.time.ZoneOffset.UTC),
                    org.mockito.Mockito.mock(dev.swirlit.indezy.realtime.NetworkPresence.class));
                NetworkMessage recent = new NetworkMessage();
                recent.setCreatedAt(LocalDateTime.ofInstant(instant.minusSeconds(60), java.time.ZoneId.of(zoneId)));
                NetworkMessage expired = new NetworkMessage();
                expired.setCreatedAt(LocalDateTime.ofInstant(instant.minusSeconds(20 * 60), java.time.ZoneId.of(zoneId)));

                assertThat(convs.editable(recent)).as("recent message in %s", zoneId).isTrue();
                assertThat(convs.editable(expired)).as("expired message in %s", zoneId).isFalse();
                assertThat(convs.now()).isEqualTo(LocalDateTime.ofInstant(instant, java.time.ZoneId.of(zoneId)));
            }
        } finally {
            java.util.TimeZone.setDefault(previous);
        }
    }
}
