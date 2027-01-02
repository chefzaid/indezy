package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.NetworkMessageReaction;
import dev.swirlit.indezy.model.NetworkOpportunityCard;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.JobOfferRepository;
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
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkMessageServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");
    private static final LocalDateTime NOW_DT = LocalDateTime.of(2026, 10, 19, 12, 0);

    @Mock private NetworkService network;
    @Mock private NetworkConversations shared;
    @Mock private NetworkConversationService conversationService;
    @Mock private NetworkMessageLimits limits;
    @Mock private NetworkConversationRepository conversations;
    @Mock private NetworkConversationMemberRepository participants;
    @Mock private NetworkMessageRepository messages;
    @Mock private NetworkMessageReactionRepository reactions;
    @Mock private NetworkPipelineService pipeline;
    @Mock private NetworkLinkPreviews previews;
    @Mock private NetworkEvents events;
    @Mock private NetworkFileService files;
    @Mock private JobOfferRepository jobOffers;

    private NetworkMessageService service;
    private NetworkDtos.MemberCard bobCard;
    private NetworkConversation directConv;
    private NetworkMessageDtos.Conversation convDto;

    @BeforeEach
    void setUp() {
        service = new NetworkMessageService(
            network, shared, conversationService, limits, conversations, participants, messages,
            reactions, pipeline, previews, events, files, Clock.fixed(NOW, ZoneOffset.UTC));
        service.setJobOffers(jobOffers);
        bobCard = new NetworkDtos.MemberCard("bob", "Bob", "Dev", null, null, List.of(), null, false, null, null, List.of(), false);
        directConv = new NetworkConversation();
        directConv.setId(10L);
        directConv.setPairKey("1:2");
        directConv.setCreatedBy(1L);
        convDto = new NetworkMessageDtos.Conversation(10L, bobCard, null, null, 0, false, false, null, NOW_DT, null, false, null, null);

        lenient().when(conversations.findById(10L)).thenReturn(Optional.of(directConv));
        lenient().when(conversationService.view(directConv, 1L)).thenReturn(convDto);
        lenient().when(shared.now()).thenReturn(NOW_DT);
        lenient().when(shared.editable(any())).thenReturn(true);
        lenient().when(shared.card(2L)).thenReturn(Optional.of(bobCard));
        lenient().when(shared.cards(anyCollection())).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            return ids != null && ids.contains(2L) ? Map.of(2L, bobCard) : Map.of();
        });
        lenient().when(reactions.findByMessageIdIn(anyList())).thenReturn(List.of());
        lenient().when(files.forMessages(anyList())).thenReturn(Map.of());
        lenient().when(messages.save(any())).thenAnswer(inv -> {
            NetworkMessage m = inv.getArgument(0);
            if (m.getId() == null) {
                m.setId(500L);
            }
            return m;
        });
    }

    private static NetworkMessage msg(Long id, Long convId, Long senderId, String text) {
        NetworkMessage m = new NetworkMessage();
        m.setId(id);
        m.setConversationId(convId);
        m.setSenderId(senderId);
        m.setText(text);
        m.setCreatedAt(NOW_DT);
        return m;
    }

    @Test
    void threadFormatsRepliesReactionsCardsAndPaginationCorrectly() {
        NetworkMessage orig = msg(1L, 10L, 1L, "Original question");
        NetworkMessage deletedOrig = msg(2L, 10L, 2L, "");
        deletedOrig.setDeletedAt(NOW);

        NetworkMessage reply = msg(3L, 10L, 2L, "Here is the role");
        reply.setReplyToId(1L);
        NetworkOpportunityCard card = new NetworkOpportunityCard();
        card.setRole("Java Lead");
        card.setDailyRate(700);
        card.setCity("Paris");
        card.setTechStack("Java, Spring , ");
        card.setTakenProjectId(88L);
        reply.setCard(card);

        NetworkMessage replyToDeleted = msg(4L, 10L, 1L, "Follow up");
        replyToDeleted.setReplyToId(2L);
        replyToDeleted.setCard(card);

        // Return PAGE_SIZE + 1 items to test `more == true` and chronological reversal
        List<NetworkMessage> pageList = new java.util.ArrayList<>();
        pageList.add(replyToDeleted);
        pageList.add(reply);
        for (int i = 0; i < NetworkMessageService.PAGE_SIZE - 1; i++) {
            pageList.add(msg(100L + i, 10L, 1L, "older " + i));
        }
        when(messages.page(eq(10L), eq(null), any())).thenReturn(pageList);
        when(messages.findAllById(List.of(1L, 2L))).thenReturn(List.of(orig, deletedOrig));

        NetworkMessageReaction r1 = new NetworkMessageReaction();
        r1.setMessageId(3L);
        r1.setUserId(1L);
        r1.setReaction(NetworkReaction.LIKE);
        NetworkMessageReaction r2 = new NetworkMessageReaction();
        r2.setMessageId(3L);
        r2.setUserId(2L);
        r2.setReaction(NetworkReaction.BRAVO);
        when(reactions.findByMessageIdIn(anyList())).thenReturn(List.of(r1, r2));

        NetworkMessageDtos.Thread thread = service.thread(1L, 10L, null);
        assertThat(thread.more()).isTrue();
        assertThat(thread.messages()).hasSize(NetworkMessageService.PAGE_SIZE);
        // Reversed: replyToDeleted is last, reply is second-to-last
        NetworkMessageDtos.Message last = thread.messages().getLast();
        assertThat(last.replyTo().deleted()).isTrue();
        assertThat(last.replyTo().excerpt()).isEmpty();
        // Own message hides takenProjectId
        assertThat(last.card().takenProjectId()).isNull();

        NetworkMessageDtos.Message fromBob = thread.messages().get(thread.messages().size() - 2);
        assertThat(fromBob.from()).isEqualTo(bobCard);
        assertThat(fromBob.myReaction()).isEqualTo(NetworkReaction.LIKE);
        assertThat(fromBob.reactions()).hasSize(2);
        assertThat(fromBob.card().stack()).containsExactly("Java", "Spring");
        assertThat(fromBob.card().takenProjectId()).isEqualTo(88L);
    }

    @Test
    void sendHandlesClosedValidationRepliesOpportunitiesOffersAndUnarchiving() {
        NetworkConversationMember m1 = new NetworkConversationMember();
        m1.setUserId(1L);
        m1.setArchived(Boolean.TRUE);
        NetworkConversationMember m2 = new NetworkConversationMember();
        m2.setUserId(2L);
        m2.setMuted(false);
        m2.setArchived(Boolean.TRUE);
        NetworkConversationMember m3 = new NetworkConversationMember();
        m3.setUserId(3L);
        m3.setMuted(true);
        when(shared.mine(1L, 10L)).thenReturn(m1);
        when(conversationService.seen(directConv, 1L)).thenReturn(new NetworkConversations.Seen(directConv, 2L, bobCard, null));

        // Closed direct conversation refused
        when(shared.closed(1L, 2L, directConv)).thenReturn(Optional.of(NetworkMessageDtos.Closed.NOT_FOLLOWED));
        assertThatThrownBy(() -> service.send(1L, 10L, new NetworkMessageDtos.NewMessage("hi", null, null)))
            .isInstanceOf(InvalidStateException.class);
        when(shared.closed(1L, 2L, directConv)).thenReturn(Optional.empty());

        // Empty payload refused
        assertThatThrownBy(() -> service.send(1L, 10L, new NetworkMessageDtos.NewMessage("  ", null, null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Reply to message in another conversation refused
        NetworkMessage otherConvMsg = msg(99L, 999L, 2L, "elsewhere");
        when(messages.findById(99L)).thenReturn(Optional.of(otherConvMsg));
        assertThatThrownBy(() -> service.send(1L, 10L, new NetworkMessageDtos.NewMessage("hi", 99L, null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Send with opportunity card unarchives participants and notifies non-muted recipients
        NetworkOpportunityCard oppCard = new NetworkOpportunityCard();
        oppCard.setRole("Architect");
        when(pipeline.card(1L, 42L)).thenReturn(oppCard);
        when(participants.findByConversationId(10L)).thenReturn(List.of(m1, m2, m3));
        NetworkMessageDtos.Message sent = service.send(1L, 10L, new NetworkMessageDtos.NewMessage("", null, 42L));
        assertThat(sent.card().role()).isEqualTo("Architect");
        assertThat(m1.getArchived()).isNull();
        assertThat(m2.getArchived()).isNull();
        verify(events).messaged(List.of(2L), 10L);

        // Send with JobOffer (long title/city/skills truncation + rateMin fallback + remoteDaysPerWeek)
        JobOffer offer = new JobOffer();
        offer.setId(77L);
        offer.setTitle("A".repeat(300));
        offer.setCity("B".repeat(300));
        offer.setRateMin(600);
        offer.setRemoteDaysPerWeek(3);
        offer.setStartDate(LocalDate.of(2026, 11, 1));
        offer.setSkills(List.of("Java", "C".repeat(300)));
        when(jobOffers.findById(77L)).thenReturn(Optional.of(offer));
        NetworkMessageDtos.Message sentOffer = service.send(1L, 10L, new NetworkMessageDtos.NewMessage(null, null, null, null, 77L));
        assertThat(sentOffer.card().role()).hasSize(NetworkOpportunityCard.FIELD_MAX);
        assertThat(sentOffer.card().city()).hasSize(NetworkOpportunityCard.FIELD_MAX);
        assertThat(sentOffer.card().dailyRate()).isEqualTo(600);
        assertThat(sentOffer.card().remoteDaysPerMonth()).isEqualTo(12);

        // Missing offer or null jobOffers repo throws ResourceNotFoundException
        service.setJobOffers(null);
        assertThatThrownBy(() -> service.send(1L, 10L, new NetworkMessageDtos.NewMessage(null, null, null, null, 77L)))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void editDeleteReactTakeRemoveByModeratorsAndSearchCoverAllBranches() {
        NetworkMessage m = msg(20L, 10L, 1L, "Hello");
        when(messages.findById(20L)).thenReturn(Optional.of(m));
        when(participants.findByConversationId(10L)).thenReturn(List.of());

        // Edit in window succeeds; outside window or not own fails
        NetworkMessageDtos.Message edited = service.edit(1L, 20L, new NetworkMessageDtos.EditedMessage("  Updated "));
        assertThat(edited.text()).isEqualTo("Updated");
        assertThat(edited.edited()).isTrue();
        verify(previews).refresh(m);

        when(shared.editable(m)).thenReturn(false);
        assertThatThrownBy(() -> service.edit(1L, 20L, new NetworkMessageDtos.EditedMessage("Late")))
            .isInstanceOf(InvalidStateException.class);
        when(shared.editable(m)).thenReturn(true);

        // Hidden conversation maps to MESSAGE_NOT_FOUND
        when(conversationService.view(directConv, 9L)).thenThrow(new ResourceNotFoundException("No such conversation"));
        assertThatThrownBy(() -> service.readable(9L, 20L))
            .isInstanceOf(ResourceNotFoundException.class).hasMessage(NetworkMessageService.MESSAGE_NOT_FOUND);

        // React: create, update, remove, reject on deleted
        when(reactions.findByMessageIdAndUserId(20L, 1L)).thenReturn(Optional.empty());
        service.react(1L, 20L, NetworkReaction.LIKE);
        verify(reactions).saveAndFlush(any(NetworkMessageReaction.class));
        NetworkMessageReaction existing = new NetworkMessageReaction();
        when(reactions.findByMessageIdAndUserId(20L, 1L)).thenReturn(Optional.of(existing));
        service.react(1L, 20L, null);
        verify(reactions).delete(existing);

        // Delete clears text/card/preview and files
        NetworkMessageDtos.Message deleted = service.delete(1L, 20L);
        assertThat(deleted.deleted()).isTrue();
        assertThat(deleted.text()).isEmpty();
        verify(files).deleteForMessage(20L);
        assertThatThrownBy(() -> service.react(1L, 20L, NetworkReaction.LIKE)).isInstanceOf(InvalidStateException.class);

        // take(): rejects deleted/no-card/own, delegates for recipient
        assertThatThrownBy(() -> service.take(1L, 20L)).isInstanceOf(InvalidStateException.class);
        NetworkMessage fromBob = msg(21L, 10L, 2L, "Offer");
        NetworkOpportunityCard card = new NetworkOpportunityCard();
        card.setRole("Dev");
        fromBob.setCard(card);
        when(messages.findById(21L)).thenReturn(Optional.of(fromBob));
        ProjectDto taken = new ProjectDto();
        taken.setId(99L);
        when(pipeline.takeCard(1L, card, 2L)).thenReturn(taken);
        assertThat(service.take(1L, 21L).getId()).isEqualTo(99L);
        when(conversationService.view(directConv, 2L)).thenReturn(convDto);
        assertThatThrownBy(() -> service.take(2L, 21L)).isInstanceOf(InvalidStateException.class);

        // removeByModerators skips already-deleted and removes active message
        service.removeByModerators(20L);
        verify(files, never()).deleteForMessage(21L);
        service.removeByModerators(21L);
        assertThat(fromBob.isDeleted()).isTrue();
        verify(files).deleteForMessage(21L);

        // search & searchAll: short query, empty reachable, group sender resolution, multi-word filter
        assertThat(service.search(1L, "a")).isEmpty();
        assertThat(service.searchAll(1L, List.of(), 5)).isEmpty();
        NetworkConversation group = new NetworkConversation();
        group.setId(30L);
        group.setTitle("Java Paris");
        group.setCreatedBy(1L);
        NetworkConversationMember gm = new NetworkConversationMember();
        gm.setConversationId(30L);
        gm.setUserId(1L);
        when(participants.findByUserId(1L)).thenReturn(List.of(gm));
        when(conversations.findAllById(List.of(30L))).thenReturn(List.of(group));
        NetworkConversations.Listing listing = new NetworkConversations.Listing(
            1L, Set.of(), Map.of(), Map.of(), Map.of(2L, bobCard), Set.of(), Map.of());
        when(shared.listing(1L, List.of(group))).thenReturn(listing);
        NetworkConversations.Seen groupSeen = new NetworkConversations.Seen(
            group, null, null, new NetworkMessageDtos.Group("Java Paris", List.of(bobCard), 2, "alice", true));
        when(shared.seen(listing, group)).thenReturn(Optional.of(groupSeen));
        NetworkMessage hit1 = msg(40L, 30L, 2L, "Java Spring mission");
        NetworkMessage hit2 = msg(41L, 30L, 1L, "Java only");
        when(messages.search(eq(Set.of(30L)), eq("%java%"), any())).thenReturn(List.of(hit1, hit2));
        when(messages.findAllById(anyCollection())).thenReturn(List.of(hit1, hit2));

        List<NetworkMessageDtos.Found> multi = service.searchAll(1L, List.of("java", "spring"), 5);
        assertThat(multi).singleElement().satisfies(found -> {
            assertThat(found.messageId()).isEqualTo(40L);
            assertThat(found.with()).isEqualTo(bobCard);
            assertThat(found.title()).isEqualTo("Java Paris");
        });
    }

    @Test
    void coversGroupSendOfferCardVariantsOwnInWindowReactAndSearchFallbacks() {
        // thread with empty messages & missing conversation
        when(messages.page(eq(10L), eq(99L), any())).thenReturn(List.of());
        NetworkMessageDtos.Thread emptyThread = service.thread(1L, 10L, 99L);
        assertThat(emptyThread.more()).isFalse();
        assertThat(emptyThread.messages()).isEmpty();
        when(conversations.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.thread(1L, 404L, null)).isInstanceOf(ResourceNotFoundException.class);

        // Group send: skips closed(), accepts files-only, rejects empty files list, validates replyTo missing/present, null createdAt
        NetworkConversation group = new NetworkConversation();
        group.setId(30L);
        group.setTitle("Group");
        group.setCreatedBy(1L);
        NetworkConversationMember gm = new NetworkConversationMember();
        gm.setUserId(1L);
        when(conversations.findById(30L)).thenReturn(Optional.of(group));
        when(shared.mine(1L, 30L)).thenReturn(gm);
        when(conversationService.seen(group, 1L)).thenReturn(new NetworkConversations.Seen(group, null, null, null));
        when(participants.findByConversationId(30L)).thenReturn(List.of(gm));

        assertThatThrownBy(() -> service.send(1L, 30L, new NetworkMessageDtos.NewMessage("", null, null, List.of(), null)))
            .isInstanceOf(IllegalArgumentException.class);
        when(messages.findById(888L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.send(1L, 30L, new NetworkMessageDtos.NewMessage("hi", 888L, null)))
            .isInstanceOf(IllegalArgumentException.class);

        NetworkMessage prevInGroup = msg(50L, 30L, 2L, "prev");
        when(messages.findById(50L)).thenReturn(Optional.of(prevInGroup));
        NetworkMessageDtos.Message sentFile = service.send(1L, 30L,
            new NetworkMessageDtos.NewMessage(null, 50L, null, List.of(new dev.swirlit.indezy.dto.NetworkFileDtos.Ref(123L, "pic")), null));
        assertThat(sentFile.id()).isEqualTo(500L);
        assertThat(group.getLastMessageAt()).isEqualTo(NOW_DT);

        // offerCard variants: missing offer, null title/city/remote, rateMax preferred, short city & skills
        when(jobOffers.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.send(1L, 30L, new NetworkMessageDtos.NewMessage(null, null, null, null, 404L)))
            .isInstanceOf(ResourceNotFoundException.class);
        JobOffer minimal = new JobOffer();
        minimal.setId(78L);
        minimal.setRateMax(850);
        minimal.setRateMin(600);
        minimal.setSkills(List.of());
        when(jobOffers.findById(78L)).thenReturn(Optional.of(minimal));
        NetworkMessageDtos.Message sentMin = service.send(1L, 30L, new NetworkMessageDtos.NewMessage(null, null, null, null, 78L));
        assertThat(sentMin.card().dailyRate()).isEqualTo(850);
        assertThat(sentMin.card().city()).isNull();
        assertThat(sentMin.card().stack()).isEmpty();

        JobOffer shortOffer = new JobOffer();
        shortOffer.setId(79L);
        shortOffer.setTitle("Dev");
        shortOffer.setCity("Lyon");
        shortOffer.setSkills(List.of("Java"));
        when(jobOffers.findById(79L)).thenReturn(Optional.of(shortOffer));
        NetworkMessageDtos.Message sentShort = service.send(1L, 30L, new NetworkMessageDtos.NewMessage(null, null, null, null, 79L));
        assertThat(sentShort.card().city()).isEqualTo("Lyon");
        assertThat(sentShort.card().stack()).containsExactly("Java");
    }

    @Test
    void coversOwnInWindowReactTakeViewsAndSearchFallbacks() {
        NetworkConversation group = new NetworkConversation();
        group.setId(30L);
        group.setTitle("Group");
        group.setCreatedBy(1L);
        // ownInWindow: not sender & missing message; react update existing & delete absent; take without card; removeByModerators missing
        NetworkMessage bobs = msg(60L, 10L, 2L, "Bob msg");
        when(messages.findById(60L)).thenReturn(Optional.of(bobs));
        assertThatThrownBy(() -> service.edit(1L, 60L, new NetworkMessageDtos.EditedMessage("nope")))
            .isInstanceOf(ResourceNotFoundException.class);
        when(messages.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(1L, 404L)).isInstanceOf(ResourceNotFoundException.class);
        service.removeByModerators(404L);

        NetworkMessageReaction existingReaction = new NetworkMessageReaction();
        when(reactions.findByMessageIdAndUserId(60L, 1L)).thenReturn(Optional.of(existingReaction));
        service.react(1L, 60L, NetworkReaction.BRAVO);
        assertThat(existingReaction.getReaction()).isEqualTo(NetworkReaction.BRAVO);
        when(reactions.findByMessageIdAndUserId(60L, 1L)).thenReturn(Optional.empty());
        service.react(1L, 60L, null);
        assertThatThrownBy(() -> service.take(1L, 60L)).isInstanceOf(InvalidStateException.class);

        // views: missing replyTo original, card with null role / null techStack / deleted message with card
        NetworkMessage odd1 = msg(70L, 10L, 1L, "hi");
        odd1.setReplyToId(999L);
        NetworkOpportunityCard noRole = new NetworkOpportunityCard();
        odd1.setCard(noRole);
        NetworkMessage odd2 = msg(71L, 10L, 2L, "del");
        odd2.setDeletedAt(NOW);
        NetworkOpportunityCard delCard = new NetworkOpportunityCard();
        delCard.setRole("X");
        odd2.setCard(delCard);
        when(messages.page(eq(10L), eq(null), any())).thenReturn(List.of(odd2, odd1));
        when(messages.findAllById(List.of(999L))).thenReturn(List.of());
        NetworkMessageDtos.Thread oddThread = service.thread(1L, 10L, null);
        assertThat(oddThread.messages().get(0).replyTo()).isNull();
        assertThat(oddThread.messages().get(0).card()).isNull();
        assertThat(oddThread.messages().get(1).card()).isNull();

        // search: null query, empty reachable, direct conversation hit, group hit with uncached sender & searchAll missing message
        assertThat(service.search(1L, null)).isEmpty();
        when(participants.findByUserId(1L)).thenReturn(List.of());
        when(conversations.findAllById(List.of())).thenReturn(List.of());
        NetworkConversations.Listing emptyListing = new NetworkConversations.Listing(
            1L, Set.of(), Map.of(), Map.of(), Map.of(), Set.of(), Map.of());
        when(shared.listing(1L, List.of())).thenReturn(emptyListing);
        assertThat(service.searchAll(1L, List.of("java"), 5)).isEmpty();

        NetworkConversationMember dm = new NetworkConversationMember();
        dm.setConversationId(10L);
        dm.setUserId(1L);
        NetworkConversationMember gm2 = new NetworkConversationMember();
        gm2.setConversationId(30L);
        gm2.setUserId(1L);
        when(participants.findByUserId(1L)).thenReturn(List.of(dm, gm2));
        when(conversations.findAllById(List.of(10L, 30L))).thenReturn(List.of(directConv, group));
        when(shared.listing(1L, List.of(directConv, group))).thenReturn(emptyListing);
        when(shared.seen(emptyListing, directConv)).thenReturn(Optional.of(new NetworkConversations.Seen(directConv, 2L, bobCard, null)));
        when(shared.seen(emptyListing, group)).thenReturn(Optional.of(new NetworkConversations.Seen(group, null, null, null)));
        NetworkMessage directHit = msg(80L, 10L, 2L, "java direct");
        NetworkMessage groupHit = msg(81L, 30L, 3L, "java group");
        NetworkMessage ownGroupHit = msg(82L, 30L, 1L, "java own");
        when(messages.search(eq(Set.of(10L, 30L)), eq("%java%"), any())).thenReturn(List.of(directHit, groupHit, ownGroupHit));
        when(messages.findAllById(anyCollection())).thenReturn(List.of(directHit));
        assertThat(service.searchAll(1L, List.of("java"), 5)).singleElement().satisfies(f -> {
            assertThat(f.messageId()).isEqualTo(80L);
            assertThat(f.with()).isEqualTo(bobCard);
        });
    }
}
