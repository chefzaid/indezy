package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.SupportDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.media.NetworkDocuments;
import dev.swirlit.indezy.media.NetworkImages;
import dev.swirlit.indezy.model.SupportAttachment;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.repository.SupportAttachmentRepository;
import dev.swirlit.indezy.repository.SupportRequestRepository;
import dev.swirlit.indezy.util.AttachmentTypes;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Attachment validation, image re-encoding, malware scanning, quota checking, and access verification
 * extracted from {@link SupportService}.
 */
@Slf4j
final class SupportAttachmentHelper {

    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/gif", "image/webp");

    record Deps(SupportRequestRepository requests, SupportAttachmentRepository attachments, AdminService admin,
                MalwareScanner scanner, Transactions transactions, Clock clock, Duration attachWithin,
                UserStorageQuotaService storageQuota) {
    }

    private SupportAttachmentHelper() {
    }

    static SupportDtos.Attachment attach(Deps deps, Long userId, Long requestId, String originalName, byte[] bytes) {
        deps.transactions().read(() -> {
            open(deps, userId, requestId);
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
            deps.scanner().scan(bytes).ifPresent(signature -> {
                log.warn("Account {} added a document holding {} to support request {}: refused", userId, signature, requestId);
                throw new IllegalArgumentException(MalwareScanner.refusal(signature));
            });
            attachment.setContentType(type.contentType());
            attachment.setFileName(renamed(name, "pdf"));
            attachment.setContent(bytes);
        }
        attachment.setSizeBytes(attachment.getContent().length);
        SupportAttachment saved = deps.transactions().write(() -> {
            open(deps, userId, requestId);
            if (deps.storageQuota() != null) {
                deps.storageQuota().checkAccountQuota(userId, attachment.getSizeBytes(), 0L);
            }
            return deps.attachments().save(attachment);
        });
        log.info("Account {} added file {} to support request {}", userId, saved.getId(), requestId);
        return new SupportDtos.Attachment(saved.getId(), requestId, saved.getFileName(), saved.getContentType(), saved.getSizeBytes());
    }

    static SupportAttachment file(Deps deps, Long userId, Long requestId, Long attachmentId) {
        SupportRequest request = deps.requests().findById(requestId)
            .orElseThrow(() -> new ResourceNotFoundException("File not found"));
        if (!Objects.equals(request.getUserId(), userId) && !deps.admin().isAdmin(userId)) {
            throw new ResourceNotFoundException("File not found");
        }
        return deps.attachments().findByIdAndRequestId(attachmentId, requestId)
            .orElseThrow(() -> new ResourceNotFoundException("File not found"));
    }

    static Map<Long, List<SupportDtos.Attachment>> filesOf(SupportAttachmentRepository attachments,
                                                           Collection<SupportRequest> found) {
        if (found.isEmpty()) {
            return Map.of();
        }
        return attachments.listFor(found.stream().map(SupportRequest::getId).toList()).stream()
            .collect(Collectors.groupingBy(SupportDtos.Attachment::requestId));
    }

    private static void open(Deps deps, Long userId, Long requestId) {
        SupportRequest request = deps.requests().findById(requestId).filter(found -> Objects.equals(found.getUserId(), userId))
            .orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
        LocalDateTime cutoff = LocalDateTime.now(deps.clock().withZone(ZoneId.systemDefault())).minus(deps.attachWithin());
        if (request.getStatus() != SupportRequest.Status.OPEN ||
            (request.getCreatedAt() != null && request.getCreatedAt().isBefore(cutoff))) {
            throw new InvalidStateException("Files go with a request when it is sent: send a new request to add more");
        }
        if (deps.attachments().countByRequestId(requestId) >= SupportAttachment.PER_REQUEST) {
            throw new InvalidStateException("Up to " + SupportAttachment.PER_REQUEST + " files go with a request");
        }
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
}
