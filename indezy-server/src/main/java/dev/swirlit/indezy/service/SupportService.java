package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.SupportDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.SupportAnswerEmailComposer;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.media.NetworkDocuments;
import dev.swirlit.indezy.media.NetworkImages;
import dev.swirlit.indezy.model.SupportAttachment;
import dev.swirlit.indezy.model.SupportMessage;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.SupportAttachmentRepository;
import dev.swirlit.indezy.repository.SupportMessageRepository;
import dev.swirlit.indezy.repository.SupportRequestRepository;
import dev.swirlit.indezy.util.AttachmentTypes;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The requests to support (see docs/features.md#support-requests): the members', sent from the app, at most
 * {@value #DAILY_MAX} a day, listed with their answers; the visitors', sent from the Contact page without an account, at
 * most {@value #VISITOR_HOURLY_MAX} an hour from one address and {@value #VISITORS_DAILY_MAX} a day in all. The
 * administrators answer them, which emails the member that an answer waits in the app, or the visitor the answer. Up to
 * {@value SupportAttachment#PER_REQUEST} screenshots or PDFs go with a request, added within {@link #ATTACH_WITHIN} of
 * sending it: images drawn anew (which drops what else they carry), PDFs checked for malware.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SupportService {

    static final int DAILY_MAX = 10;
    static final int VISITOR_HOURLY_MAX = 3;
    /** All visitors together: a flood from many addresses stops there rather than burying the members' requests. */
    static final int VISITORS_DAILY_MAX = 50;
    /** Files are added right after the request is sent, not to an old one. */
    static final Duration ATTACH_WITHIN = Duration.ofHours(1);
    private static final int ADMIN_PAGE = 200;
    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/gif", "image/webp");

    private final SupportRequestRepository requests;
    private final SupportAttachmentRepository attachments;
    private final MalwareScanner scanner;
    private final UserRepository users;
    private final AdminService admin;
    private final ResendMailer mailer;
    private final SupportAnswerEmailComposer composer;
    private final Clock clock;
    private final Transactions transactions;
    private UserStorageQuotaService storageQuota;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }
    private final RecentAttempts visitors = new RecentAttempts(VISITOR_HOURLY_MAX, Duration.ofHours(1), 10_000);
    private SupportMessageRepository messages;

    @Autowired(required = false)
    void setMessages(SupportMessageRepository messageRepo) {
        this.messages = messageRepo;
    }

    @Transactional
    public SupportDtos.Request create(Long userId, SupportDtos.NewRequest request) {
        if (requests.countByUserIdAndCreatedAtAfter(userId, LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minusDays(1)) >= DAILY_MAX) {
            throw new InvalidStateException("Up to " + DAILY_MAX + " requests a day: wait for an answer or add to an open one");
        }
        SupportRequest created = new SupportRequest();
        created.setUserId(userId);
        created.setKind(request.kind());
        created.setSubject(request.subject().strip());
        created.setDescription(request.description().strip());
        created.setContext(request.context() == null || request.context().isBlank() ? null : request.context().strip());
        SupportRequest saved = requests.save(created);
        log.info("Account {} sent support request {} ({})", userId, saved.getId(), saved.getKind());
        return toDto(saved, List.of());
    }

    /**
     * Records a visitor's request from the Contact page, sent from {@code address}. One filling the field hidden from
     * people is dropped, answered alike so that a robot learns nothing from it.
     */
    @Transactional
    public void contact(String address, SupportDtos.VisitorRequest request) {
        if (request.website() != null && !request.website().isBlank()) {
            log.info("A contact request filling the hidden field was dropped");
            return;
        }
        if (!visitors.tryAcquire(address, clock.instant())) {
            throw new TooManyRequestsException("Up to " + VISITOR_HOURLY_MAX + " messages an hour: try again later", Duration.ofHours(1));
        }
        if (requests.countByUserIdIsNullAndCreatedAtAfter(LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minusDays(1)) >= VISITORS_DAILY_MAX) {
            log.warn("Contact request refused: {} visitors' requests in the last day", VISITORS_DAILY_MAX);
            throw new TooManyRequestsException("Too many messages today: try again tomorrow", Duration.ofHours(1));
        }
        SupportRequest created = new SupportRequest();
        created.setVisitorEmail(request.email().strip().toLowerCase(Locale.ROOT));
        created.setVisitorLanguage(Objects.requireNonNullElse(request.language(), DocumentLanguage.FR));
        created.setKind(request.kind());
        created.setSubject(request.subject().strip());
        created.setDescription(request.description().strip());
        SupportRequest saved = requests.save(created);
        log.info("A visitor sent support request {} ({})", saved.getId(), saved.getKind());
    }

    @Transactional(readOnly = true)
    public List<SupportDtos.Request> mine(Long userId) {
        List<SupportRequest> found = requests.findByUserIdOrderByCreatedAtDesc(userId);
        Map<Long, List<SupportDtos.Attachment>> files = filesOf(found);
        Map<Long, List<SupportDtos.Message>> thread = messagesOf(found);
        return found.stream().map(request -> toDto(request,
            files.getOrDefault(request.getId(), List.of()),
            thread.getOrDefault(request.getId(), List.of()))).toList();
    }

    /** Account GDPR data export: includes both account-linked requests and anonymous visitor tickets matching the user's email. */
    @Transactional(readOnly = true)
    public List<SupportDtos.Request> exportForUser(Long userId) {
        Map<Long, SupportRequest> byId = new java.util.LinkedHashMap<>();
        requests.findByUserIdOrderByCreatedAtDesc(userId).forEach(r -> byId.put(r.getId(), r));
        users.findById(userId)
            .map(User::getEmail)
            .filter(email -> email != null && !email.isBlank())
            .ifPresent(email -> requests.findByUserIdIsNullAndVisitorEmailIgnoreCaseOrderByCreatedAtDesc(email.strip())
                .forEach(r -> byId.putIfAbsent(r.getId(), r)));
        List<SupportRequest> found = List.copyOf(byId.values());
        Map<Long, List<SupportDtos.Attachment>> files = filesOf(found);
        Map<Long, List<SupportDtos.Message>> thread = messagesOf(found);
        return found.stream().map(request -> toDto(request,
            files.getOrDefault(request.getId(), List.of()),
            thread.getOrDefault(request.getId(), List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public List<SupportDtos.Received> received(Long adminId) {
        return received(adminId, null, null);
    }

    @Transactional(readOnly = true)
    public List<SupportDtos.Received> received(Long adminId, SupportRequest.Kind kind, String query) {
        admin.requireAdmin(adminId);
        List<SupportDtos.Received> all = toReceived(requests.findForAdministrators(PageRequest.of(0, ADMIN_PAGE)));
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        return all.stream()
            .filter(item -> kind == null || item.request().kind() == kind)
            .filter(item -> q.isEmpty() ||
                (item.request().subject() != null && item.request().subject().toLowerCase(Locale.ROOT).contains(q)) ||
                (item.request().description() != null && item.request().description().toLowerCase(Locale.ROOT).contains(q)) ||
                (item.email() != null && item.email().toLowerCase(Locale.ROOT).contains(q)))
            .toList();
    }

    /** DB-level paged support requests for administrators. */
    @Transactional(readOnly = true)
    public Page<SupportDtos.Received> received(Long adminId, Pageable page) {
        admin.requireAdmin(adminId);
        Page<SupportRequest> found = requests.findPageForAdministrators(page);
        return new PageImpl<>(toReceived(found.getContent()), page, found.getTotalElements());
    }

    private List<SupportDtos.Received> toReceived(List<SupportRequest> found) {
        Map<Long, List<SupportDtos.Attachment>> files = filesOf(found);
        Map<Long, List<SupportDtos.Message>> thread = messagesOf(found);
        // The authors' emails read together, not one request at a time.
        Map<Long, String> emails = new java.util.HashMap<>();
        users.findAllById(found.stream().map(SupportRequest::getUserId).filter(Objects::nonNull).distinct().toList())
            .forEach(user -> emails.put(user.getId(), user.getEmail()));
        return found.stream()
            .map(request -> new SupportDtos.Received(toDto(request,
                files.getOrDefault(request.getId(), List.of()),
                thread.getOrDefault(request.getId(), List.of())), request.getUserId(),
                request.getUserId() == null ? request.getVisitorEmail() : emails.get(request.getUserId())))
            .toList();
    }

    /**
     * Adds a screenshot or a PDF to the member's request just sent: an image drawn anew, a PDF checked for malware;
     * anything else, one over {@value SupportAttachment#MAX_BYTES} bytes or beyond the request's limit is refused. The file is
     * drawn or scanned outside any transaction.
     */
    public SupportDtos.Attachment attach(Long userId, Long requestId, String originalName, byte[] bytes) {
        transactions.read(() -> {
            open(userId, requestId);
            return null;
        });
        if (bytes == null || bytes.length == 0 || bytes.length > SupportAttachment.MAX_BYTES) {
            throw new IllegalArgumentException("A file holds 5 MB at most");
        }
        String name = fileName(originalName);
        SupportAttachment attachment = new SupportAttachment();
        attachment.setRequestId(requestId);
        if (AttachmentTypes.detect(name, bytes).filter(type -> IMAGE_TYPES.contains(type.contentType())).isPresent()) {
            NetworkImages.Image made = NetworkImages.process(bytes);
            attachment.setContentType(made.contentType());
            attachment.setFileName(renamed(name, "image/png".equals(made.contentType()) ? "png" : "jpg"));
            attachment.setContent(made.content());
        } else {
            NetworkDocuments.Type type;
            try {
                type = NetworkDocuments.detect(name, bytes);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Send a screenshot (PNG, JPEG) or a PDF", e);
            }
            if (!"pdf".equals(type.extension())) {
                throw new IllegalArgumentException("Send a screenshot (PNG, JPEG) or a PDF");
            }
            scanner.scan(bytes).ifPresent(signature -> {
                log.warn("Account {} added a document holding {} to support request {}: refused", userId, signature, requestId);
                throw new IllegalArgumentException(MalwareScanner.refusal(signature));
            });
            attachment.setContentType(type.contentType());
            attachment.setFileName(renamed(name, "pdf"));
            attachment.setContent(bytes);
        }
        attachment.setSizeBytes(attachment.getContent().length);
        SupportAttachment saved = transactions.write(() -> {
            // Checked again: the request may have been closed, or filled by another upload, meanwhile.
            open(userId, requestId);
            UserStorageQuotaService quota = this.storageQuota;
            if (quota != null) {
                quota.checkAccountQuota(userId, attachment.getSizeBytes(), 0L);
            }
            return attachments.save(attachment);
        });
        log.info("Account {} added file {} to support request {}", userId, saved.getId(), requestId);
        return new SupportDtos.Attachment(saved.getId(), requestId, saved.getFileName(), saved.getContentType(), saved.getSizeBytes());
    }

    /** Refuses a file for a request not the member's, no longer open to files, or holding its share already. */
    private void open(Long userId, Long requestId) {
        SupportRequest request = requests.findById(requestId).filter(found -> Objects.equals(found.getUserId(), userId))
            .orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
        if (request.getStatus() != SupportRequest.Status.OPEN ||
            (request.getCreatedAt() != null && request.getCreatedAt().isBefore(LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minus(ATTACH_WITHIN)))) {
            throw new InvalidStateException("Files go with a request when it is sent: send a new request to add more");
        }
        if (attachments.countByRequestId(requestId) >= SupportAttachment.PER_REQUEST) {
            throw new InvalidStateException("Up to " + SupportAttachment.PER_REQUEST + " files go with a request");
        }
    }

    /** A request's file, for its author or an administrator; anyone else finds none. */
    @Transactional(readOnly = true)
    public SupportAttachment file(Long userId, Long requestId, Long attachmentId) {
        SupportRequest request = requests.findById(requestId).orElseThrow(() -> new ResourceNotFoundException("File not found"));
        if (!Objects.equals(request.getUserId(), userId) && !admin.isAdmin(userId)) {
            throw new ResourceNotFoundException("File not found");
        }
        return attachments.findByIdAndRequestId(attachmentId, requestId).orElseThrow(() -> new ResourceNotFoundException("File not found"));
    }

    private Map<Long, List<SupportDtos.Attachment>> filesOf(Collection<SupportRequest> found) {
        if (found.isEmpty()) {
            return Map.of();
        }
        return attachments.listFor(found.stream().map(SupportRequest::getId).toList()).stream()
            .collect(Collectors.groupingBy(SupportDtos.Attachment::requestId));
    }

    private static String fileName(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").strip();
        if (name.length() > 200) {
            name = name.substring(name.length() - 200);
        }
        return name.isEmpty() ? "file" : name;
    }

    private static String renamed(String name, String extension) {
        String base = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
        return (base.isEmpty() ? "file" : base) + "." + extension;
    }

    /**
     * Appends a member's follow-up message to an open or answered request and reopens it so administrators see it.
     */
    @Transactional
    public SupportDtos.Request reply(Long userId, Long requestId, SupportDtos.Reply reply) {
        SupportRequest request = requests.findById(requestId)
            .filter(found -> Objects.equals(found.getUserId(), userId))
            .orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
        OptimisticLocks.check(request, reply.version());
        if (request.getStatus() == SupportRequest.Status.CLOSED) {
            throw new InvalidStateException("This request is closed: open a new request if you need more help");
        }
        String body = reply.body().strip();
        if (messages != null) {
            // Preserve any legacy single answer as the first thread message before appending a follow-up.
            if (request.getAnswer() != null && !request.getAnswer().isBlank() &&
                messages.findByRequestIdOrderBySentAtAscIdAsc(requestId).isEmpty()) {
                SupportMessage legacy = new SupportMessage();
                legacy.setRequestId(requestId);
                legacy.setAuthorRole(SupportMessage.Role.ADMIN);
                legacy.setBody(request.getAnswer());
                legacy.setSentAt(request.getAnsweredAt() != null ? request.getAnsweredAt() : clock.instant());
                messages.save(legacy);
            }
            SupportMessage msg = new SupportMessage();
            msg.setRequestId(requestId);
            msg.setAuthorRole(SupportMessage.Role.MEMBER);
            msg.setBody(body);
            msg.setSentAt(clock.instant());
            messages.save(msg);
        }
        request.setStatus(SupportRequest.Status.OPEN);
        requests.saveAndFlush(request);
        log.info("Account {} replied on support request {}", userId, requestId);
        return toDto(request, filesOf(List.of(request)).getOrDefault(requestId, List.of()),
            messagesOf(List.of(request)).getOrDefault(requestId, List.of()));
    }

    /** Marks the member's own request as resolved (CLOSED). */
    @Transactional
    public SupportDtos.Request resolve(Long userId, Long requestId) {
        return resolve(userId, requestId, null);
    }

    /** Marks the member's own request as resolved (CLOSED), verifying optional optimistic-lock version. */
    @Transactional
    public SupportDtos.Request resolve(Long userId, Long requestId, Long version) {
        SupportRequest request = requests.findById(requestId)
            .filter(found -> Objects.equals(found.getUserId(), userId))
            .orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
        OptimisticLocks.check(request, version);
        request.setStatus(SupportRequest.Status.CLOSED);
        requests.saveAndFlush(request);
        log.info("Account {} marked support request {} resolved", userId, requestId);
        return toDto(request, filesOf(List.of(request)).getOrDefault(requestId, List.of()),
            messagesOf(List.of(request)).getOrDefault(requestId, List.of()));
    }

    /** Closes a support request without sending a reply (administrators only). */
    @Transactional
    public SupportDtos.Request close(Long adminId, Long requestId) {
        return close(adminId, requestId, null);
    }

    /** Closes a support request without sending a reply (administrators only), verifying optional optimistic-lock version. */
    @Transactional
    public SupportDtos.Request close(Long adminId, Long requestId, Long version) {
        admin.requireAdmin(adminId);
        SupportRequest request = requests.findById(requestId)
            .orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
        OptimisticLocks.check(request, version);
        request.setStatus(SupportRequest.Status.CLOSED);
        requests.saveAndFlush(request);
        log.info("Administrator {} closed support request {} without reply", adminId, requestId);
        return toDto(request, filesOf(List.of(request)).getOrDefault(requestId, List.of()),
            messagesOf(List.of(request)).getOrDefault(requestId, List.of()));
    }

    /** Reopens a closed support request (administrators only). */
    @Transactional
    public SupportDtos.Request reopen(Long adminId, Long requestId) {
        return reopen(adminId, requestId, null);
    }

    /** Reopens a closed support request (administrators only), verifying optional optimistic-lock version. */
    @Transactional
    public SupportDtos.Request reopen(Long adminId, Long requestId, Long version) {
        admin.requireAdmin(adminId);
        SupportRequest request = requests.findById(requestId)
            .orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
        OptimisticLocks.check(request, version);
        request.setStatus(SupportRequest.Status.OPEN);
        requests.saveAndFlush(request);
        log.info("Administrator {} reopened support request {}", adminId, requestId);
        return toDto(request, filesOf(List.of(request)).getOrDefault(requestId, List.of()),
            messagesOf(List.of(request)).getOrDefault(requestId, List.of()));
    }

    /**
     * Answers a request, appending a thread message and closing it on request, and tells its author by email when email
     * can go (a visitor gets the answer itself, having no account to read it in): once the answer is saved, so Resend's
     * answer time holds no transaction.
     */
    public SupportDtos.Request answer(Long adminId, Long requestId, SupportDtos.Answer answer) {
        record Answered(SupportDtos.Request dto, SupportRequest request, User author) {
        }
        Answered answered = transactions.write(() -> {
            admin.requireAdmin(adminId);
            SupportRequest request = requests.findById(requestId).orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
            OptimisticLocks.check(request, answer.version());
            String body = answer.answer().strip();
            java.time.Instant now = clock.instant();
            if (messages != null) {
                if (request.getAnswer() != null && !request.getAnswer().isBlank() &&
                    messages.findByRequestIdOrderBySentAtAscIdAsc(requestId).isEmpty()) {
                    SupportMessage legacy = new SupportMessage();
                    legacy.setRequestId(requestId);
                    legacy.setAuthorRole(SupportMessage.Role.ADMIN);
                    legacy.setBody(request.getAnswer());
                    legacy.setSentAt(request.getAnsweredAt() != null ? request.getAnsweredAt() : now);
                    messages.save(legacy);
                }
                SupportMessage msg = new SupportMessage();
                msg.setRequestId(requestId);
                msg.setAuthorRole(SupportMessage.Role.ADMIN);
                msg.setBody(body);
                msg.setSentAt(now);
                messages.save(msg);
            }
            request.setAnswer(body);
            request.setAnsweredAt(now);
            request.setStatus(answer.close() ? SupportRequest.Status.CLOSED : SupportRequest.Status.ANSWERED);
            requests.saveAndFlush(request);
            return new Answered(toDto(request, filesOf(List.of(request)).getOrDefault(request.getId(), List.of()),
                messagesOf(List.of(request)).getOrDefault(request.getId(), List.of())), request,
                request.getUserId() == null ? null : users.findById(request.getUserId()).orElse(null));
        });
        if (answered.author() != null) {
            tell(answered.author(), answered.request());
        } else if (answered.request().getVisitorEmail() != null) {
            tellVisitor(answered.request());
        }
        return answered.dto();
    }

    private void tellVisitor(SupportRequest request) {
        if (!mailer.configured()) {
            return;
        }
        send(request, composer.composeAnswer(request.getVisitorEmail(), request.getSubject(), request.getAnswer(),
            Objects.requireNonNullElse(request.getVisitorLanguage(), DocumentLanguage.FR), key(request)));
    }

    private void tell(User user, SupportRequest request) {
        if (!mailer.configured() || user.getEmail() == null) {
            return;
        }
        DocumentLanguage language = user.getLanguagePreference() != null && user.getLanguagePreference().toLowerCase(Locale.ROOT).startsWith("en") ?
            DocumentLanguage.EN : DocumentLanguage.FR;
        send(request, composer.compose(user.getEmail(), request.getSubject(), language, key(request)));
    }

    /** The answer's email key: one email an answer, however often Resend is asked. */
    private static String key(SupportRequest request) {
        return "support-answer/" + request.getId() + "/" + request.getAnsweredAt().toEpochMilli();
    }

    private void send(SupportRequest request, Email email) {
        try {
            mailer.send(email);
        } catch (MailException e) {
            log.warn("The answer email of support request {} was not sent: {}", request.getId(), e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Map<Long, List<SupportDtos.Message>> messagesOf(Collection<SupportRequest> found) {
        if (messages == null || found.isEmpty()) {
            return Map.of();
        }
        return messages.findByRequestIdInOrderBySentAtAscIdAsc(found.stream().map(SupportRequest::getId).toList()).stream()
            .collect(Collectors.groupingBy(SupportMessage::getRequestId,
                Collectors.mapping(m -> new SupportDtos.Message(m.getId(), m.getAuthorRole().name(), m.getBody(), m.getSentAt()),
                    Collectors.toList())));
    }

    static SupportDtos.Request toDto(SupportRequest request, List<SupportDtos.Attachment> files) {
        return toDto(request, files, List.of());
    }

    static SupportDtos.Request toDto(SupportRequest request, List<SupportDtos.Attachment> files, List<SupportDtos.Message> thread) {
        List<SupportDtos.Message> effective = thread;
        if ((effective == null || effective.isEmpty()) && request.getAnswer() != null && !request.getAnswer().isBlank()) {
            effective = List.of(new SupportDtos.Message(null, SupportMessage.Role.ADMIN.name(), request.getAnswer(), request.getAnsweredAt()));
        }
        return new SupportDtos.Request(request.getId(), request.getKind(), request.getSubject(), request.getDescription(), request.getContext(),
            request.getStatus(), request.getAnswer(), request.getCreatedAt(), request.getAnsweredAt(), files, effective, request.getVersion());
    }
}
