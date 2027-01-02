package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DocumentTemplateDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.DocumentTemplate;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.pdf.DocxTemplate;
import dev.swirlit.indezy.pdf.PdfFormTemplate;
import dev.swirlit.indezy.repository.DocumentTemplateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The Word templates of a workspace's invoices and quotes (see docs/features.md#invoices): a {@code .docx} of 5 MB at
 * most, without macros, checked for malware and read for its placeholders, one per kind.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentTemplateService {

    private final DocumentTemplateRepository templates;
    private final MalwareScanner scanner;
    private final Transactions transactions;
    private UserStorageQuotaService storageQuota;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }

    /** Reads and scans the template once outside any transaction, retrying only the DB upsert on unique-key race. */
    public DocumentTemplateDto upload(Long freelanceId, DocumentTemplateKind kind, String originalName, byte[] bytes) {
        return upload(freelanceId, kind, originalName, bytes, null);
    }

    /** Reads and scans the template once outside any transaction, checking {@code version} when replacing an existing row. */
    public DocumentTemplateDto upload(Long freelanceId, DocumentTemplateKind kind, String originalName, byte[] bytes, Long version) {
        if (bytes.length == 0 || bytes.length > DocumentTemplate.MAX_BYTES) {
            throw new FieldRejectedException("file", "A template holds 5 MB at most");
        }
        DocxTemplate.Analysis analysis;
        try {
            analysis = analyse(bytes);
        } catch (IllegalArgumentException e) {
            throw new FieldRejectedException("file", e.getMessage());
        }
        scanner.scan(bytes).ifPresent(signature -> {
            log.warn("Workspace {} uploaded a template holding {}: refused", freelanceId, signature);
            throw new FieldRejectedException("file", MalwareScanner.refusal(signature));
        });
        for (int attempt = 0; ; attempt++) {
            try {
                return transactions.write(() -> {
                    DocumentTemplate template = templates.findByFreelanceIdAndKind(freelanceId, kind).orElseGet(DocumentTemplate::new);
                    if (template.getId() != null) {
                        OptimisticLocks.check(DocumentTemplate.class, template.getId(), version, template.getVersion());
                    }
                    UserStorageQuotaService quota = this.storageQuota;
                    if (quota != null) {
                        long replaced = template.getContent() == null ? 0L : template.getContent().length;
                        quota.checkWorkspaceQuota(freelanceId, bytes.length, replaced);
                    }
                    template.setFreelanceId(freelanceId);
                    template.setKind(kind);
                    template.setFileName(fileName(originalName, PdfFormTemplate.isPdf(bytes)));
                    template.setContent(bytes);
                    DocumentTemplate saved = templates.saveAndFlush(template);
                    log.info("Workspace {} set its {} template ({} placeholders, {} unknown)", freelanceId, kind, analysis.found().size(),
                        analysis.unknown().size());
                    return dto(saved, analysis);
                });
            } catch (org.springframework.dao.DataIntegrityViolationException race) {
                if (attempt >= 1) {
                    throw race;
                }
            }
        }
    }

    /** Lists uploaded templates and analyses their placeholders/fields outside any database transaction. */
    public List<DocumentTemplateDto> list(Long freelanceId) {
        List<DocumentTemplate> found = transactions.read(() -> templates.findByFreelanceId(freelanceId));
        return found.stream().sorted(Comparator.comparing(DocumentTemplate::getKind))
            .map(template -> dto(template, analyse(template.getContent()))).toList();
    }

    /** The template of a kind, as uploaded; none when there is none. */
    @Transactional(readOnly = true)
    public Optional<byte[]> content(Long freelanceId, DocumentTemplateKind kind) {
        return templates.findByFreelanceIdAndKind(freelanceId, kind).map(DocumentTemplate::getContent);
    }

    @Transactional
    public void remove(Long freelanceId, DocumentTemplateKind kind) {
        remove(freelanceId, kind, null);
    }

    @Transactional
    public void remove(Long freelanceId, DocumentTemplateKind kind, Long version) {
        templates.findByFreelanceIdAndKind(freelanceId, kind).ifPresent(template -> {
            OptimisticLocks.check(DocumentTemplate.class, template.getId(), version, template.getVersion());
            templates.delete(template);
        });
    }

    /** A Word template's placeholders, or a fillable PDF form's fields. */
    private static DocxTemplate.Analysis analyse(byte[] bytes) {
        return PdfFormTemplate.isPdf(bytes) ? PdfFormTemplate.analyse(bytes) : DocxTemplate.analyse(bytes);
    }

    private static DocumentTemplateDto dto(DocumentTemplate template, DocxTemplate.Analysis analysis) {
        return new DocumentTemplateDto(template.getKind(), template.getFileName(),
            template.getUpdatedAt() != null ? template.getUpdatedAt() : template.getCreatedAt(), analysis.found(), analysis.unknown(), analysis.missing(),
            template.getVersion());
    }

    /** The name the member gave it, made safe; without one, named for what it is, a Word template or a PDF form. */
    private static String fileName(String original, boolean pdf) {
        String fallback = pdf ? "modele.pdf" : "modele.docx";
        if (original == null || original.isBlank()) {
            return fallback;
        }
        String path = original.replace('\\', '/');
        String name = path.substring(path.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").strip();
        return name.isEmpty() ? fallback : name.length() > 200 ? name.substring(name.length() - 200) : name;
    }
}
