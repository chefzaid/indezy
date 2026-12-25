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
        return new NetworkMessageDtos.Conversation(id, card("bob", "Bob", "Roy"), null, null, 0, false, false, null, lastAt, null, false);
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
        when(conversations.findById(30L)).thenReturn(Optional.of(group));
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
        when(messages.findByConversationIdOrderByIdAsc(40L)).thenReturn(List.of(first, reply));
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
}
