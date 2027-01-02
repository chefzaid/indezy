package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Conversations between members and their messages (see docs/features.md#member-network). */
public final class NetworkMessageDtos {

    private NetworkMessageDtos() {
    }

    /** Why a message cannot be sent; none while it can. */
    public enum Closed {
        /** The other member does not follow the sender. */
        NOT_FOLLOWED,
        /** One of the two blocks the other. */
        BLOCKED,
        /** The other member left the network. */
        LEFT,
        /** The reader's message request waits for the other member's answer. */
        REQUEST_SENT,
        /** The other member's message request waits for the reader's answer. */
        REQUEST_RECEIVED
    }

    /**
     * A conversation in the list: the other member (none for a group), the group, its latest message, what is unread and
     * whether a message can go.
     */
    /** {@code online}: between two members, whether the other has the app open, while both show it; false in a group. */
    public record Conversation(Long id, NetworkDtos.MemberCard with, Group group, Preview last, int unread, boolean muted, boolean archived,
                               Closed closed, LocalDateTime lastMessageAt, LocalDateTime seenAt, boolean online, Long version,
                               Long memberVersion) {
    }

    /**
     * A group as one of its members reads it: its name, its other members in reach, how many it has in all, its creator's
     * handle, and whether the reader created it (who names it and adds members).
     */
    public record Group(String title, List<NetworkDtos.MemberCard> members, int size, String creator, boolean admin) {

        public Group {
            members = List.copyOf(members);
        }
    }

    /** A new group: its name and the members, who all follow its creator, up to 19 besides them. */
    public record NewGroup(
        @NotBlank @Size(max = 80) String title,
        @NotNull @Size(min = 1, max = 19) List<@NotBlank @Size(max = 40) String> handles) {

        public NewGroup {
            handles = handles == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(handles));
        }
    }

    /** Members added to a group, who all follow its creator. */
    public record NewMembers(
        @NotNull @Size(min = 1, max = 19) List<@NotBlank @Size(max = 40) String> handles) {

        public NewMembers {
            handles = handles == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(handles));
        }
    }

    /** A group's new name. */
    public record Rename(@NotBlank @Size(max = 80) String title, Long version) {

        public Rename(String title) {
            this(title, null);
        }
    }

    /** The latest message's first words. */
    public record Preview(boolean mine, String text, boolean deleted, LocalDateTime sentAt) {

        @Override
        public String toString() {
            return "Preview[mine=" + mine + "]";
        }
    }

    /** A message as its reader reads it; {@code from} is its sender, none for the reader's own. */
    public record Message(Long id, boolean mine, NetworkDtos.MemberCard from, String text, LocalDateTime sentAt, boolean edited,
                          boolean deleted, boolean editable, Reply replyTo, List<NetworkDtos.ReactionCount> reactions,
                          NetworkReaction myReaction, Card card, NetworkDtos.LinkPreview preview, List<NetworkFileDtos.File> files,
                          Long version) {

        public Message {
            reactions = List.copyOf(reactions);
            files = files == null ? List.of() : List.copyOf(files);
        }

        // Spring MVC logs bodies through toString at DEBUG: not what members wrote each other.
        @Override
        public String toString() {
            return "Message[id=" + id + "]";
        }
    }

    /**
     * An opportunity shared as a card: its facts, and, for its recipient, the opportunity it became in their pipeline once
     * added (none before).
     */
    public record Card(String role, Integer dailyRate, String city, LocalDate startDate, Integer remoteDaysPerMonth, List<String> stack,
                       Long takenProjectId) {

        public Card {
            stack = List.copyOf(stack);
        }
    }

    /** The message a message replies to, quoted. */
    public record Reply(Long id, boolean mine, String excerpt, boolean deleted) {

        @Override
        public String toString() {
            return "Reply[id=" + id + "]";
        }
    }

    /** A conversation with a page of its messages, the oldest first, and whether older ones remain. */
    public record Thread(Conversation conversation, List<Message> messages, boolean more) {

        public Thread {
            messages = List.copyOf(messages);
        }
    }

    /** Opens the conversation with a member, or finds the one open. */
    public record Open(@NotBlank @Size(max = 60) String handle) {
        @Override
        public String toString() {
            return "Open[…]";
        }
    }

    /** A message: its text, which may stay empty with an opportunity or feed offer shared, the message it replies to, files. */
    public record NewMessage(@Size(max = NetworkMessage.TEXT_MAX) String text, Long replyTo, Long opportunityId,
                             @Size(max = 7) List<NetworkFileDtos.@Valid Ref> files, Long offerId) {

        public NewMessage {
            files = files == null ? null : List.copyOf(files);
        }

        public NewMessage(String text, Long replyTo, Long opportunityId) {
            this(text, replyTo, opportunityId, null, null);
        }

        public NewMessage(String text, Long replyTo, Long opportunityId, List<NetworkFileDtos.Ref> files) {
            this(text, replyTo, opportunityId, files, null);
        }

        @Override
        public String toString() {
            return "NewMessage[replyTo=" + replyTo + ", opportunityId=" + opportunityId + ", offerId=" + offerId + "]";
        }
    }

    public record EditedMessage(@NotBlank @Size(max = NetworkMessage.TEXT_MAX) String text, Long version) {

        public EditedMessage(String text) {
            this(text, null);
        }

        @Override
        public String toString() {
            return "EditedMessage";
        }
    }

    /** Mutes or archives a conversation, for its reader alone. */
    public record Settings(Boolean muted, Boolean archived, Long version) {
        public Settings(Boolean muted, Boolean archived) {
            this(muted, archived, null);
        }
    }

    /**
     * A message found by a search, with its conversation's name (the other member's, or the group's) and who to show beside
     * it: the other member, or in a group the sender (none for the reader's own).
     */
    public record Found(Long conversationId, String title, NetworkDtos.MemberCard with, Long messageId, boolean mine, String excerpt,
                        LocalDateTime sentAt) {

        @Override
        public String toString() {
            return "Found[messageId=" + messageId + "]";
        }
    }

    /** How many conversations have unread messages, the muted aside. */
    public record Unread(int conversations, int requests) {

        public Unread(int conversations) {
            this(conversations, 0);
        }
    }

    /** Whether the member shows and sees read receipts, who is typing and who is online; each left as it is when not given. */
    public record Messaging(Boolean readReceipts, Boolean typing, Boolean presence, Boolean requests, Long version) {

        public Messaging(Boolean readReceipts, Boolean typing) {
            this(readReceipts, typing, null, null, null);
        }

        public Messaging(Boolean readReceipts, Boolean typing, Boolean presence) {
            this(readReceipts, typing, presence, null, null);
        }

        public Messaging(Boolean readReceipts, Boolean typing, Boolean presence, Boolean requests) {
            this(readReceipts, typing, presence, requests, null);
        }
    }

    /** A message the account sent, for its data export. */
    public record Exported(Long conversationId, String to, String text, LocalDateTime sentAt, boolean deleted) {

        @Override
        public String toString() {
            return "Exported[conversationId=" + conversationId + "]";
        }
    }
}
