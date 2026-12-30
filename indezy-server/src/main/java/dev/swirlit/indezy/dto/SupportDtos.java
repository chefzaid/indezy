package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/** The support requests' messages (see docs/features.md#support-requests). */
public final class SupportDtos {

    private SupportDtos() {
    }

    /** A request a member sends; {@code context} is null when they chose not to send it. */
    public record NewRequest(@NotNull SupportRequest.Kind kind, @NotBlank @Size(max = SupportRequest.SUBJECT_MAX) String subject,
                             @NotBlank @Size(max = SupportRequest.DESCRIPTION_MAX) String description,
                             @Size(max = SupportRequest.CONTEXT_MAX) String context) {

        // Spring MVC logs bodies through toString at DEBUG: never the member's text.
        @Override
        public String toString() {
            return "NewRequest[kind=" + kind + "]";
        }
    }

    /**
     * A visitor's request from the Contact page: the address to answer, the language to answer in (French when none),
     * and {@code website}, a field hidden from people that only robots fill in.
     */
    public record VisitorRequest(@NotBlank @Email @Pattern(regexp = "[^@\\s]++@[^@\\s.]++(?:\\.[^@\\s.]++)++") @Size(max = SupportRequest.EMAIL_MAX) String email,
                                 @NotNull SupportRequest.Kind kind, @NotBlank @Size(max = SupportRequest.SUBJECT_MAX) String subject,
                                 @NotBlank @Size(max = SupportRequest.DESCRIPTION_MAX) String description, DocumentLanguage language,
                                 @Size(max = 200) String website) {

        // Never the visitor's address or text in a log.
        @Override
        public String toString() {
            return "VisitorRequest[kind=" + kind + "]";
        }
    }

    /** One message in a support request's conversation thread (member follow-up or admin reply). */
    public record Message(Long id, String authorRole, String body, Instant sentAt) {

        @Override
        public String toString() {
            return "Message[id=" + id + ", role=" + authorRole + "]";
        }
    }

    /** A member's follow-up reply on an existing support request. */
    public record Reply(@NotBlank @Size(max = SupportRequest.ANSWER_MAX) String body, Long version) {

        public Reply(String body) {
            this(body, null);
        }

        @Override
        public String toString() {
            return "Reply[...]";
        }
    }

    /** A request as its author sees it, with the answer and full conversation thread once given. */
    public record Request(Long id, SupportRequest.Kind kind, String subject, String description, String context, SupportRequest.Status status,
                          String answer, LocalDateTime createdAt, Instant answeredAt, List<Attachment> attachments, List<Message> messages,
                          Long version) {

        public Request {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
            messages = messages == null ? List.of() : List.copyOf(messages);
        }

        @Override
        public String toString() {
            return "Request[id=" + id + "]";
        }
    }

    /** A screenshot or a PDF added to a request, without its content. */
    public record Attachment(Long id, Long requestId, String fileName, String contentType, long sizeBytes) {
    }

    /** A request as the administrators see it: its author's address, to write to them otherwise; no account for a visitor's. */
    public record Received(Request request, Long userId, String email) {

        @Override
        public String toString() {
            return "Received[id=" + (request == null ? null : request.id()) + "]";
        }
    }

    /** An administrator's answer, and whether it closes the request. */
    public record Answer(@NotBlank @Size(max = SupportRequest.ANSWER_MAX) String answer, boolean close, Long version) {

        public Answer(String answer, boolean close) {
            this(answer, close, null);
        }

        @Override
        public String toString() {
            return "Answer[close=" + close + "]";
        }
    }
}
