package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.enums.NetworkMessageRequestStatus;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.pdf.ConversationPdfRenderer;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.scraping.FrenchDates;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Conversations between two members (see docs/features.md#member-network): opened once either follows the other, or as a
 * message request the other member accepts or declines; listed by their latest message, each with what its reader has not
 * read, muted or archived for them alone, the requests received apart.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkConversationService {

    private final NetworkService network;
    private final NetworkFollowService follows;
    private final NetworkConversations shared;
    private final NetworkMessageLimits limits;
    private final NetworkConversationRepository conversations;
    private final NetworkConversationMemberRepository participants;
    private final NetworkMessageRepository messages;
    private final ConversationPdfRenderer pdf;
    private final Clock clock;
    private final NetworkEvents events;
    private NetworkFileService files;
    private dev.swirlit.indezy.repository.NetworkMessageReactionRepository messageReactions;
    private Transactions transactions;
    private NetworkLimits networkLimits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNetworkLimits(NetworkLimits value) {
        this.networkLimits = value;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPdfExtras(NetworkFileService fileService, dev.swirlit.indezy.repository.NetworkMessageReactionRepository reactionRepository) {
        this.files = fileService;
        this.messageReactions = reactionRepository;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTransactions(Transactions transactions) {
        this.transactions = transactions;
    }

    /**
     * The conversation with the member holding the handle: the one already open, or a new one when either follows the
     * other, else a message request when the member takes them; refused (409) with the reason otherwise. Opened at the same
     * moment by another of the reader's requests (a double click), it is tried once more and lands on the one opened.
     */
    @RetriedOnRace
    @Transactional
    public NetworkMessageDtos.Conversation open(Long userId, String handle) {
        NetworkMember viewer = network.requireMember(userId);
        NetworkMember other = follows.visible(viewer, handle);
        if (other.getUserId().equals(userId)) {
            throw new InvalidStateException("A conversation needs another member");
        }
        Optional<NetworkConversation> existing = conversations.findByPairKey(NetworkConversation.pairKey(userId, other.getUserId()));
        if (existing.isPresent()) {
            return view(existing.get(), userId);
        }
        shared.closed(userId, other.getUserId()).ifPresent(closed -> {
            throw new InvalidStateException(reason(closed));
        });
        boolean request = !shared.connected(userId, other.getUserId());
        if (request) {
            limits.request(userId);
        } else {
            limits.conversation(userId);
        }
        NetworkConversation conversation = new NetworkConversation();
        conversation.setCreatedBy(userId);
        if (request) {
            conversation.setRequestStatus(NetworkMessageRequestStatus.PENDING);
        }
        conversation.setPairKey(NetworkConversation.pairKey(userId, other.getUserId()));
        conversations.save(conversation);
        List<NetworkConversationMember> newParticipants = List.of(userId, other.getUserId()).stream().map(member -> {
            NetworkConversationMember participant = new NetworkConversationMember();
            participant.setConversationId(conversation.getId());
            participant.setUserId(member);
            return participant;
        }).toList();
        participants.saveAll(newParticipants);
        log.info("Member {} opened conversation {}", userId, conversation.getId());
        return view(conversation, userId);
    }

    /**
     * The reader's conversations, the latest message first: those archived when asked, the others otherwise; never one
     * with a member who left or with whom either blocks the other, nor one still empty that the other member opened.
     */
    @Transactional(readOnly = true)
    public List<NetworkMessageDtos.Conversation> list(Long userId, boolean archived) {
        network.requireMember(userId);
        List<NetworkConversationMember> mine = participants.findByUserId(userId).stream()
            .filter(participant -> participant.isArchived() == archived).toList();
        Map<Long, NetworkConversation> found = conversations.findAllById(mine.stream().map(NetworkConversationMember::getConversationId).toList())
            .stream().collect(Collectors.toMap(NetworkConversation::getId, Function.identity()));
        Map<Long, NetworkMessage> latest = found.isEmpty() ? Map.of() : messages.latest(found.keySet()).stream()
            .collect(Collectors.toMap(NetworkMessage::getConversationId, Function.identity()));
        NetworkConversations.Listing listing = shared.listing(userId, found.values());
        List<NetworkMessageDtos.Conversation> shown = new ArrayList<>();
        for (NetworkConversationMember participant : mine) {
            NetworkConversation conversation = found.get(participant.getConversationId());
            if (conversation == null || conversation.getLastMessageAt() == null && !conversation.getCreatedBy().equals(userId) ||
                shared.requestTo(listing, conversation)) {
                continue;
            }
            shared.seen(listing, conversation).ifPresent(seen -> shown.add(shared.view(listing, seen, participant, latest.get(conversation.getId()))));
        }
        shown.sort(Comparator.comparing((NetworkMessageDtos.Conversation conversation) -> Objects.requireNonNullElse(
            conversation.lastMessageAt(), LocalDateTime.MIN)).reversed());
        return shown;
    }

    /**
     * How many conversations have messages the reader has not read, the muted and the requests aside, and how many message
     * requests wait for their answer; none away from the network.
     */
    @Transactional(readOnly = true)
    public NetworkMessageDtos.Unread unread(Long userId) {
        if (!network.isMember(userId)) {
            return new NetworkMessageDtos.Unread(0);
        }
        int count = 0;
        int requests = 0;
        List<NetworkConversationMember> mine = participants.findByUserId(userId);
        Map<Long, NetworkConversation> found = conversations.findAllById(mine.stream().map(NetworkConversationMember::getConversationId).toList())
            .stream().collect(Collectors.toMap(NetworkConversation::getId, Function.identity()));
        NetworkConversations.Listing listing = shared.listing(userId, found.values());
        for (NetworkConversationMember participant : mine) {
            Optional<NetworkConversation> conversation = Optional.ofNullable(found.get(participant.getConversationId()))
                .filter(each -> shared.seen(listing, each).isPresent());
            if (conversation.isEmpty()) {
                continue;
            }
            if (shared.requestTo(listing, conversation.get())) {
                requests += waiting(conversation.get()) ? 1 : 0;
            } else if (!participant.isMuted() && listing.unread().getOrDefault(participant.getConversationId(), 0L) > 0) {
                count++;
            }
        }
        return new NetworkMessageDtos.Unread(count, requests);
    }

    /** The message requests waiting for the reader's answer, the latest first. */
    @Transactional(readOnly = true)
    public List<NetworkMessageDtos.Conversation> requests(Long userId) {
        network.requireMember(userId);
        List<NetworkMessageDtos.Conversation> shown = new ArrayList<>();
        List<NetworkConversationMember> mine = participants.findByUserId(userId);
        Map<Long, NetworkConversation> found = conversations.findAllById(mine.stream().map(NetworkConversationMember::getConversationId).toList())
            .stream().collect(Collectors.toMap(NetworkConversation::getId, Function.identity()));
        NetworkConversations.Listing listing = shared.listing(userId, found.values());
        List<NetworkConversation> asked = found.values().stream().filter(conversation -> shared.requestTo(listing, conversation)).toList();
        Map<Long, NetworkMessage> latest = asked.isEmpty() ? Map.of() : messages.latest(asked.stream().map(NetworkConversation::getId).toList()).stream()
            .collect(Collectors.toMap(NetworkMessage::getConversationId, Function.identity()));
        for (NetworkConversationMember participant : mine) {
            Optional.ofNullable(found.get(participant.getConversationId()))
                .filter(conversation -> shared.requestTo(listing, conversation) && waiting(conversation))
                .flatMap(conversation -> shared.seen(listing, conversation))
                .ifPresent(seen -> shown.add(shared.view(listing, seen, participant, latest.get(seen.conversation().getId()))));
        }
        shown.sort(Comparator.comparing((NetworkMessageDtos.Conversation conversation) -> Objects.requireNonNullElse(
            conversation.lastMessageAt(), LocalDateTime.MIN)).reversed());
        return shown;
    }

    /**
     * Accepts a message request the reader received, opening the conversation to both, or declines it: hidden from the
     * reader, its sender untold. Refused (409) for a conversation that is no request waiting for the reader.
     */
    @Transactional
    public Optional<NetworkMessageDtos.Conversation> answer(Long userId, Long conversationId, boolean accepted) {
        return answer(userId, conversationId, accepted, null);
    }

    /** Accepts or declines a message request, enforcing an optional optimistic-lock version. */
    @Transactional
    public Optional<NetworkMessageDtos.Conversation> answer(Long userId, Long conversationId, boolean accepted, Long version) {
        network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkConversation conversation = conversations.findById(conversationId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND));
        seen(conversation, userId);
        OptimisticLocks.check(NetworkConversation.class, conversationId, version, conversation.getVersion());
        if (!shared.requestTo(userId, conversation) || conversation.getRequestStatus() != NetworkMessageRequestStatus.PENDING) {
            throw new InvalidStateException("No message request waits for your answer here");
        }
        conversation.setRequestStatus(accepted ? NetworkMessageRequestStatus.ACCEPTED : NetworkMessageRequestStatus.DECLINED);
        conversations.saveAndFlush(conversation);
        log.info("Member {} {} message request {}", userId, accepted ? "accepted" : "declined", conversationId);
        if (!accepted) {
            return Optional.empty();
        }
        events.message(List.of(userId, conversation.getCreatedBy()), conversationId);
        return Optional.of(view(conversation, userId));
    }

    /** A request with its message sent: one still empty waits for its sender. */
    private static boolean waiting(NetworkConversation conversation) {
        return conversation.getRequestStatus() == NetworkMessageRequestStatus.PENDING && conversation.getLastMessageAt() != null;
    }

    /** Mutes or archives the conversation for the reader alone. */
    @Transactional
    public NetworkMessageDtos.Conversation settings(Long userId, Long conversationId, NetworkMessageDtos.Settings settings) {
        network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkConversationMember mine = shared.mine(userId, conversationId);
        OptimisticLocks.check(NetworkConversationMember.class, mine.getId(), settings.version(), mine.getVersion());
        if (settings.muted() != null) {
            mine.setMuted(settings.muted());
        }
        if (settings.archived() != null) {
            mine.setArchived(settings.archived());
        }
        participants.saveAndFlush(mine);
        return view(conversations.findById(conversationId).orElseThrow(), userId);
    }

    /** Marks the conversation read up to now; pending message requests never emit read receipts before acceptance. */
    @Transactional
    public NetworkMessageDtos.Conversation read(Long userId, Long conversationId) {
        network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkConversationMember mine = shared.mine(userId, conversationId);
        NetworkConversation conversation = conversations.findById(conversationId).orElseThrow();
        if (conversation.getRequestStatus() == NetworkMessageRequestStatus.PENDING) {
            return view(conversation, userId);
        }
        mine.setLastReadAt(shared.now());
        participants.saveAndFlush(mine);
        events.read(participants.findByConversationId(conversationId).stream().map(NetworkConversationMember::getUserId).toList(),
            conversationId);
        return view(conversation, userId);
    }

    private record PreparedPdf(ConversationPdfRenderer.Conversation conversation, String fileName) {
    }

    /** The whole conversation as a PDF for its reader, in the language asked; renders PDF outside the DB transaction. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile pdf(Long userId, Long conversationId, DocumentLanguage language) {
        LocalDate today = LocalDate.now(clock.withZone(FrenchDates.PARIS));
        PreparedPdf prepared = transactions == null ? preparePdf(userId, conversationId, language, today) :
            transactions.read(() -> preparePdf(userId, conversationId, language, today));
        byte[] content = pdf.render(prepared.conversation(), language, today);
        return new ActivityReportService.PdfFile(prepared.fileName(), content);
    }

    private PreparedPdf preparePdf(Long userId, Long conversationId, DocumentLanguage language, LocalDate today) {
        NetworkMember reader = network.requireMember(userId);
        NetworkConversation conversation = conversations.findById(conversationId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND));
        NetworkConversations.Seen seen = seen(conversation, userId);
        List<NetworkMessage> all = messages.findByConversationIdOrderByIdAsc(
            conversationId, org.springframework.data.domain.PageRequest.of(0, 5_000));
        List<Long> messageIds = all.stream().map(NetworkMessage::getId).toList();
        Map<Long, List<dev.swirlit.indezy.dto.NetworkFileDtos.File>> attachedByMessage = files == null || messageIds.isEmpty() ?
            Map.of() : files.forMessages(messageIds);
        Map<Long, List<dev.swirlit.indezy.model.NetworkMessageReaction>> reactionsByMessage = messageReactions == null || messageIds.isEmpty() ?
            Map.of() : messageReactions.findByMessageIdIn(messageIds).stream()
                .collect(Collectors.groupingBy(dev.swirlit.indezy.model.NetworkMessageReaction::getMessageId));
        Map<Long, NetworkMessage> byId = all.stream().collect(Collectors.toMap(NetworkMessage::getId, Function.identity()));
        List<Long> otherSenderIds = all.stream().map(NetworkMessage::getSenderId)
            .filter(id -> !id.equals(userId)).distinct().toList();
        Map<Long, dev.swirlit.indezy.dto.NetworkDtos.MemberCard> preloadedCards = otherSenderIds.isEmpty() ? Map.of() :
            network.activeCards(otherSenderIds);
        Map<Long, String> senders = new HashMap<>();
        boolean french = language == DocumentLanguage.FR;
        List<ConversationPdfRenderer.Line> lines = all.stream().map(message -> {
            NetworkMessage replied = message.getReplyToId() == null ? null : byId.get(message.getReplyToId());
            String reply = replied == null ? null : replied.isDeleted() ? "…" : NetworkConversations.excerpt(replied.getText());
            String sender = message.getSenderId().equals(userId) ? null : senders.computeIfAbsent(message.getSenderId(), id -> {
                dev.swirlit.indezy.dto.NetworkDtos.MemberCard card = preloadedCards.get(id);
                if (card == null) {
                    card = shared.card(id).orElse(null);
                }
                return card == null ? "—" : (card.firstName() + " " + card.lastName()).strip();
            });
            List<String> attachments = message.isDeleted() ? List.of() :
                attachedByMessage.getOrDefault(message.getId(), List.of()).stream()
                    .map(file -> file.name() + " (" + formatBytes(file.size()) + ")").toList();
            String cardSummary = message.isDeleted() ? null : formatOpportunityCard(message.getCard(), french);
            String reactionSummary = message.isDeleted() ? null :
                formatReactions(reactionsByMessage.getOrDefault(message.getId(), List.of()), french);
            return new ConversationPdfRenderer.Line(sender, message.getCreatedAt(), message.getText(), message.getEditedAt() != null,
                message.isDeleted(), reply, attachments, cardSummary, reactionSummary);
        }).toList();
        String readerName = network.liveCard(reader).map(card -> (card.firstName() + " " + card.lastName()).strip()).orElse(null);
        String name = seen.handle() != null ? seen.handle() : (seen.group() != null ? "group-" : "former-member-") + conversationId;
        return new PreparedPdf(new ConversationPdfRenderer.Conversation(readerName, seen.label(), seen.handle(), lines),
            "conversation-" + name + "-" + today + ".pdf");
    }

    /** The messages the account sent, for its data export. */
    @Transactional(readOnly = true)
    public List<NetworkMessageDtos.Exported> export(Long userId) {
        List<NetworkMessage> sent = messages.findBySenderIdOrderByCreatedAtAsc(userId);
        if (sent.isEmpty()) {
            return List.of();
        }
        List<Long> convIds = sent.stream().map(NetworkMessage::getConversationId).distinct().toList();
        Map<Long, NetworkConversation> convById = conversations.findAllById(convIds).stream()
            .collect(Collectors.toMap(NetworkConversation::getId, Function.identity()));
        List<Long> directIds = convById.values().stream()
            .filter(conv -> !conv.isGroup()).map(NetworkConversation::getId).toList();
        Map<Long, Long> otherByConv = new HashMap<>();
        if (!directIds.isEmpty()) {
            for (NetworkConversationMember member : participants.findByConversationIdIn(directIds)) {
                if (!member.getUserId().equals(userId)) {
                    otherByConv.putIfAbsent(member.getConversationId(), member.getUserId());
                }
            }
        }
        Map<Long, String> otherHandles = otherByConv.isEmpty() ? Map.of() : network.handles(otherByConv.values());
        Map<Long, String> handles = new HashMap<>();
        for (Long convId : convIds) {
            NetworkConversation conv = convById.get(convId);
            if (conv == null) {
                handles.put(convId, null);
            } else if (conv.isGroup()) {
                handles.put(convId, conv.getTitle());
            } else {
                Long otherId = otherByConv.get(convId);
                handles.put(convId, otherId == null ? null : otherHandles.get(otherId));
            }
        }
        return sent.stream().map(message -> new NetworkMessageDtos.Exported(
            message.getConversationId(), handles.get(message.getConversationId()),
            message.getText(), message.getCreatedAt(), message.isDeleted())).toList();
    }

    /** The conversation as its reader sees it in the list; not found when it is out of their reach. */
    NetworkMessageDtos.Conversation view(NetworkConversation conversation, Long userId) {
        NetworkConversationMember mine = shared.mine(userId, conversation.getId());
        NetworkMessage last = messages.latest(List.of(conversation.getId())).stream().findFirst().orElse(null);
        return shared.view(seen(conversation, userId), mine, last);
    }

    /** How the conversation reads for the reader; not found when it is out of their reach. */
    NetworkConversations.Seen seen(NetworkConversation conversation, Long userId) {
        return shared.seen(userId, conversation).orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND));
    }

    static String reason(NetworkMessageDtos.Closed closed) {
        return switch (closed) {
            case NOT_FOLLOWED -> "Messages are open once you follow this member or they follow you";
            case BLOCKED -> "No message between members when either blocks the other";
            case LEFT -> "This member left the network";
            case REQUEST_SENT -> "Your message request waits for this member's answer";
            case REQUEST_RECEIVED -> "Accept this member's message request to answer it";
        };
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return Math.max(1, bytes / 1024) + " KB";
        }
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String formatOpportunityCard(dev.swirlit.indezy.model.NetworkOpportunityCard card, boolean french) {
        if (card == null || card.getRole() == null || card.getRole().isBlank()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        parts.add(card.getRole());
        if (card.getDailyRate() != null) {
            parts.add(card.getDailyRate() + (french ? " €/j" : " €/day"));
        }
        if (card.getCity() != null && !card.getCity().isBlank()) {
            parts.add(card.getCity());
        }
        if (card.getStartDate() != null) {
            parts.add((french ? "Début " : "Start ") + card.getStartDate());
        }
        if (card.getTechStack() != null && !card.getTechStack().isBlank()) {
            parts.add(card.getTechStack());
        }
        return String.join(" · ", parts);
    }

    private static String formatReactions(List<dev.swirlit.indezy.model.NetworkMessageReaction> list, boolean french) {
        if (list.isEmpty()) {
            return null;
        }
        Map<dev.swirlit.indezy.model.enums.NetworkReaction, Long> counts = list.stream()
            .collect(Collectors.groupingBy(dev.swirlit.indezy.model.NetworkMessageReaction::getReaction,
                () -> new java.util.EnumMap<>(dev.swirlit.indezy.model.enums.NetworkReaction.class), Collectors.counting()));
        return counts.entrySet().stream()
            .sorted(Map.Entry.<dev.swirlit.indezy.model.enums.NetworkReaction, Long>comparingByValue().reversed())
            .map(entry -> reactionLabel(entry.getKey(), french) + " ×" + entry.getValue())
            .collect(Collectors.joining(", "));
    }

    private static String reactionLabel(dev.swirlit.indezy.model.enums.NetworkReaction reaction, boolean french) {
        return switch (reaction) {
            case LIKE -> french ? "J'aime" : "Like";
            case BRAVO -> "Bravo";
            case FUNNY -> french ? "Drôle" : "Funny";
            case SUPPORT -> french ? "Soutien" : "Support";
            case WOW -> french ? "Impressionnant" : "Wow";
        };
    }
}
