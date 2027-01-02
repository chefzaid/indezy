package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ComplianceDtos;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.ComplianceDocument;
import dev.swirlit.indezy.model.enums.ComplianceDocumentType;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import dev.swirlit.indezy.util.AttachmentTypes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * The compliance vault (see docs/features.md#compliance-documents): up to {@value #MAX_DOCUMENTS} PDF or image
 * documents of 50 MB each, with when they were issued and expire, and the ones to renew within
 * {@value #EXPIRING_DAYS} days among the dashboard's reminders.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ComplianceDocumentService {

    /** A document's file, read within its transaction. */
    public record StoredFile(String fileName, String contentType, byte[] content) {
        public StoredFile {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        static StoredFile of(ComplianceDocument document) {
            return new StoredFile(document.getFileName(), document.getContentType(), document.getContent());
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof StoredFile other && java.util.Objects.equals(fileName, other.fileName) &&
                java.util.Objects.equals(contentType, other.contentType) && java.util.Arrays.equals(content, other.content);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hash(fileName, contentType) + java.util.Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "StoredFile[fileName=" + fileName + ", contentType=" + contentType + ", bytes=" + content.length + "]";
        }
    }

    static final int MAX_DOCUMENTS = 30;
    static final int EXPIRING_DAYS = 30;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final Set<String> TYPES = Set.of("application/pdf", "image/png", "image/jpeg");

    private final ComplianceDocumentRepository documents;
    private final CompliancePackRepository packs;
    private final Clock clock;
    private final MalwareScanner scanner;
    private final Transactions transactions;
    private UserStorageQuotaService storageQuota;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }

    @Transactional(readOnly = true)
    public List<ComplianceDtos.Document> list(Long freelanceId) {
        LocalDate today = today();
        // In the order of the types (the certificates first), then the newest first.
        return documents.findSummaries(freelanceId).stream().map(summary -> toDto(summary, today))
            .sorted(Comparator.comparing((ComplianceDtos.Document document) -> document.type().ordinal())
                .thenComparing(ComplianceDtos.Document::createdAt, Comparator.reverseOrder()))
            .toList();
    }

    /**
     * Reads, checks and scans the document outside any transaction (a scan can take a while), since packs hand it to ESNs
     * and clients, then keeps it.
     */
    public ComplianceDtos.Document upload(Long freelanceId, MultipartFile file, ComplianceDtos.Details details) throws IOException {
        ValidatedFile validated = validateAndScan(freelanceId, file);
        return transactions.write(() -> keep(freelanceId, validated.name(), validated.type(), validated.content(), details));
    }

    public ComplianceDtos.Document replaceFile(Long freelanceId, Long id, MultipartFile file) throws IOException {
        return replaceFile(freelanceId, id, file, null);
    }

    public ComplianceDtos.Document replaceFile(Long freelanceId, Long id, MultipartFile file, Long expectedVersion) throws IOException {
        return replaceFile(freelanceId, id, file, expectedVersion, null, null);
    }

    /**
     * Replaces the stored file of an existing compliance document in place (validating and scanning outside any DB
     * transaction, checking optimistic-lock version when supplied), optionally updating renewal dates atomically so
     * active share packs serve the renewed document immediately.
     */
    public ComplianceDtos.Document replaceFile(Long freelanceId, Long id, MultipartFile file, Long expectedVersion,
                                               LocalDate issuedOn, LocalDate expiresOn) throws IOException {
        ValidatedFile validated = validateAndScan(freelanceId, file);
        return transactions.write(() -> {
            ComplianceDocument document = document(freelanceId, id);
            OptimisticLocks.check(ComplianceDocument.class, id, expectedVersion, document.getVersion());
            if (issuedOn != null || expiresOn != null) {
                LocalDate effectiveIssued = issuedOn != null ? issuedOn : document.getIssuedOn();
                LocalDate effectiveExpires = expiresOn;
                Integer months = document.getType() == null ? null : document.getType().getValidityMonths();
                if (effectiveExpires == null && months != null) {
                    effectiveExpires = issuedOn.plusMonths(months);
                }
                if (effectiveExpires != null && effectiveIssued != null && effectiveExpires.isBefore(effectiveIssued)) {
                    throw new FieldRejectedException("expiresOn", "The document expires before it was issued");
                }
                document.setIssuedOn(effectiveIssued);
                document.setExpiresOn(effectiveExpires);
            }
            UserStorageQuotaService quota = this.storageQuota;
            if (quota != null) {
                quota.checkWorkspaceQuota(freelanceId, validated.content().length, document.getSizeBytes());
            }
            document.setFileName(validated.name());
            document.setContentType(validated.type().contentType());
            document.setSizeBytes(validated.content().length);
            document.setContent(validated.content());
            documents.saveAndFlush(document);
            log.info("Replaced file of compliance document {} ({} bytes) in workspace {}", id, validated.content().length, freelanceId);
            return get(freelanceId, id);
        });
    }

    private ValidatedFile validateAndScan(Long freelanceId, MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("The file is empty");
        }
        if (file.getSize() > ComplianceDocument.MAX_BYTES) {
            throw new IllegalArgumentException("A document is 50 MB at most");
        }
        byte[] content = file.getBytes();
        String name = ProjectAttachmentService.fileName(file.getOriginalFilename());
        AttachmentTypes.Type type = AttachmentTypes.detect(name, content).filter(found -> TYPES.contains(found.contentType()))
            .orElseThrow(() -> new IllegalArgumentException("A document is a PDF, PNG or JPEG file"));
        if (type.contentType().startsWith("image/")) {
            ImageDimensions.checkMaxPixels(content, ImageDimensions.MAX_PIXELS);
        } else {
            ProjectAttachmentService.rejectScriptedPdf(content);
        }
        scanner.scan(content).ifPresent(signature -> {
            log.warn("Workspace {} uploaded a compliance document holding {}: refused", freelanceId, signature);
            throw new IllegalArgumentException(MalwareScanner.refusal(signature));
        });
        return new ValidatedFile(name, type, content);
    }

    private static final class ValidatedFile {
        private final String name;
        private final AttachmentTypes.Type type;
        private final byte[] content;

        private ValidatedFile(String name, AttachmentTypes.Type type, byte[] content) {
            this.name = name;
            this.type = type;
            this.content = content;
        }

        private String name() {
            return name;
        }

        private AttachmentTypes.Type type() {
            return type;
        }

        private byte[] content() {
            return content;
        }
    }

    private ComplianceDtos.Document keep(Long freelanceId, String name, AttachmentTypes.Type type, byte[] content, ComplianceDtos.Details details) {
        if (documents.countByFreelanceId(freelanceId) >= MAX_DOCUMENTS) {
            throw new InvalidStateException("The vault holds " + MAX_DOCUMENTS + " documents at most: delete one first");
        }
        UserStorageQuotaService quota = this.storageQuota;
        if (quota != null) {
            quota.checkWorkspaceQuota(freelanceId, content.length, 0L);
        }
        ComplianceDocument document = new ComplianceDocument();
        document.setFreelanceId(freelanceId);
        document.setFileName(name);
        document.setContentType(type.contentType());
        document.setSizeBytes(content.length);
        document.setContent(content);
        apply(document, details);
        ComplianceDocument saved = documents.save(document);
        log.info("Stored a {} compliance document of {} bytes in workspace {}", details.type(), content.length, freelanceId);
        return get(freelanceId, saved.getId());
    }

    @Transactional
    public ComplianceDtos.Document update(Long freelanceId, Long id, ComplianceDtos.Details details) {
        ComplianceDocument document = document(freelanceId, id);
        OptimisticLocks.check(ComplianceDocument.class, id, details.version(), document.getVersion());
        apply(document, details);
        documents.saveAndFlush(document);
        return get(freelanceId, id);
    }

    /** Deletes a document, which the packs sharing it stop showing. */
    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    /** Deletes a document with optional optimistic-lock version check. */
    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        ComplianceDocument document = document(freelanceId, id);
        OptimisticLocks.check(document, version);
        packs.findSharing(id).forEach(pack -> pack.forget(id));
        documents.delete(document);
    }

    @Transactional(readOnly = true)
    public StoredFile content(Long freelanceId, Long id) {
        return StoredFile.of(document(freelanceId, id));
    }

    /** The documents expired or expiring within 30 days, the soonest first, for the dashboard's reminders. */
    @Transactional(readOnly = true)
    public List<DashboardStatsDto.ExpiringDocument> expiring(Long freelanceId) {
        LocalDate today = today();
        return documents.findExpiringBy(freelanceId, today.plusDays(EXPIRING_DAYS)).stream()
            .map(summary -> new DashboardStatsDto.ExpiringDocument(summary.getId(), summary.getType().name(), summary.getLabel(),
                summary.getExpiresOn(), ChronoUnit.DAYS.between(today, summary.getExpiresOn())))
            .toList();
    }

    private ComplianceDtos.Document get(Long freelanceId, Long id) {
        LocalDate today = today();
        return documents.findSummaries(freelanceId, List.of(id)).stream().map(summary -> toDto(summary, today)).findFirst()
            .orElseThrow(() -> new ResourceNotFoundException("Document not found"));
    }

    /** Sets what the document is; without an end date, a certificate's usual validity gives one from its issue date. */
    private static void apply(ComplianceDocument document, ComplianceDtos.Details details) {
        String label = details.label() == null || details.label().isBlank() ? null : details.label().strip();
        if (details.type() == ComplianceDocumentType.OTHER && label == null) {
            throw new FieldRejectedException("label", "Name the document");
        }
        LocalDate expiresOn = details.expiresOn();
        Integer months = details.type().getValidityMonths();
        if (expiresOn == null && months != null && details.issuedOn() != null) {
            expiresOn = details.issuedOn().plusMonths(months);
        }
        if (expiresOn != null && details.issuedOn() != null && expiresOn.isBefore(details.issuedOn())) {
            throw new FieldRejectedException("expiresOn", "The document expires before it was issued");
        }
        document.setType(details.type());
        document.setLabel(label);
        document.setIssuedOn(details.issuedOn());
        document.setExpiresOn(expiresOn);
    }

    static ComplianceDtos.Validity validity(LocalDate expiresOn, LocalDate today) {
        if (expiresOn == null) {
            return ComplianceDtos.Validity.NO_EXPIRY;
        }
        if (expiresOn.isBefore(today)) {
            return ComplianceDtos.Validity.EXPIRED;
        }
        return expiresOn.isAfter(today.plusDays(EXPIRING_DAYS)) ? ComplianceDtos.Validity.VALID : ComplianceDtos.Validity.EXPIRING;
    }

    private static ComplianceDtos.Document toDto(ComplianceDocumentRepository.Summary summary, LocalDate today) {
        return new ComplianceDtos.Document(summary.getId(), summary.getType(), summary.getLabel(), summary.getFileName(),
            summary.getContentType(), summary.getSizeBytes(), summary.getIssuedOn(), summary.getExpiresOn(),
            validity(summary.getExpiresOn(), today), summary.getCreatedAt(), summary.getVersion());
    }

    private ComplianceDocument document(Long freelanceId, Long id) {
        return documents.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Document not found"));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(PARIS));
    }
}
