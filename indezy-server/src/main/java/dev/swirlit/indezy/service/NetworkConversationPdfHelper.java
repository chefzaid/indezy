package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.NetworkMessageReaction;
import dev.swirlit.indezy.model.NetworkOpportunityCard;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import dev.swirlit.indezy.pdf.ConversationPdfRenderer;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkMessageReactionRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Conversation transcript PDF preparation and formatting extracted from {@link NetworkConversationService}.
 */
final class NetworkConversationPdfHelper {

    record PreparedPdf(ConversationPdfRenderer.Conversation conversation, String fileName) {
    }

    record Deps(NetworkService network, NetworkConversations shared, NetworkConversationRepository conversations,
                NetworkMessageRepository messages, NetworkFileService files,
                NetworkMessageReactionRepository messageReactions) {
    }

    private NetworkConversationPdfHelper() {
    }

    static PreparedPdf prepare(Deps deps, Long userId, Long conversationId, DocumentLanguage language, LocalDate today) {
        NetworkMember reader = deps.network().requireMember(userId);
        NetworkConversation conversation = deps.conversations().findById(conversationId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND));
        NetworkConversations.Seen seen = deps.shared().seen(userId, conversation)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND));
        List<NetworkMessage> all = deps.messages().findByConversationIdOrderByIdAsc(conversationId, PageRequest.of(0, 5_000));
        List<Long> messageIds = all.stream().map(NetworkMessage::getId).toList();
        Map<Long, List<NetworkFileDtos.File>> attachedByMessage = deps.files() == null || messageIds.isEmpty() ?
            Map.of() : deps.files().forMessages(messageIds);
        Map<Long, List<NetworkMessageReaction>> reactionsByMessage = deps.messageReactions() == null || messageIds.isEmpty() ?
            Map.of() : deps.messageReactions().findByMessageIdIn(messageIds).stream()
                .collect(Collectors.groupingBy(NetworkMessageReaction::getMessageId));
        Map<Long, NetworkMessage> byId = all.stream().collect(Collectors.toMap(NetworkMessage::getId, Function.identity()));
        List<Long> otherSenderIds = all.stream().map(NetworkMessage::getSenderId)
            .filter(id -> !id.equals(userId)).distinct().toList();
        Map<Long, NetworkDtos.MemberCard> preloadedCards = otherSenderIds.isEmpty() ? Map.of() :
            deps.network().activeCards(otherSenderIds);
        Map<Long, String> senders = new HashMap<>();
        boolean french = language == DocumentLanguage.FR;
        List<ConversationPdfRenderer.Line> lines = all.stream().map(message -> {
            NetworkMessage replied = message.getReplyToId() == null ? null : byId.get(message.getReplyToId());
            String reply = replied == null ? null : replied.isDeleted() ? "…" : NetworkConversations.excerpt(replied.getText());
            String sender = message.getSenderId().equals(userId) ? null : senders.computeIfAbsent(message.getSenderId(), id -> {
                NetworkDtos.MemberCard card = preloadedCards.get(id);
                if (card == null) {
                    card = deps.shared().card(id).orElse(null);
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
        String readerName = deps.network().liveCard(reader).map(card -> (card.firstName() + " " + card.lastName()).strip()).orElse(null);
        String name = seen.handle() != null ? seen.handle() : (seen.group() != null ? "group-" : "former-member-") + conversationId;
        return new PreparedPdf(new ConversationPdfRenderer.Conversation(readerName, seen.label(), seen.handle(), lines),
            "conversation-" + name + "-" + today + ".pdf");
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return Math.max(1, bytes / 1024) + " KB";
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String formatOpportunityCard(NetworkOpportunityCard card, boolean french) {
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

    private static String formatReactions(List<NetworkMessageReaction> list, boolean french) {
        if (list.isEmpty()) {
            return null;
        }
        Map<NetworkReaction, Long> counts = list.stream()
            .collect(Collectors.groupingBy(NetworkMessageReaction::getReaction,
                () -> new EnumMap<>(NetworkReaction.class), Collectors.counting()));
        return counts.entrySet().stream()
            .sorted(Map.Entry.<NetworkReaction, Long>comparingByValue().reversed())
            .map(entry -> reactionLabel(entry.getKey(), french) + " ×" + entry.getValue())
            .collect(Collectors.joining(", "));
    }

    private static String reactionLabel(NetworkReaction reaction, boolean french) {
        return switch (reaction) {
            case LIKE -> french ? "J'aime" : "Like";
            case BRAVO -> "Bravo";
            case FUNNY -> french ? "Drôle" : "Funny";
            case SUPPORT -> french ? "Soutien" : "Support";
            case WOW -> french ? "Impressionnant" : "Wow";
        };
    }
}
