package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.media.NetworkDocuments;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.pdf.PdfFormTemplate;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

/**
 * Terms and conditions of sale as a PDF, appended after each quote (see docs/features.md#quotes): a PDF of 5 MB and
 * {@value DocumentTermsFile#MAX_PAGES} pages at most, checked for malware, opened without a password. Each upload is a
 * new file, so quotes sent with the previous one keep appending it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentTermsService {

    private final FreelanceRepository freelances;
    private final DocumentTermsFileRepository files;
    private final MalwareScanner scanner;
    private final Transactions transactions;
    private UserStorageQuotaService storageQuota;
    private QuoteRepository quotes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setQuotes(QuoteRepository quoteRepo) {
        this.quotes = quoteRepo;
    }

    /** Checks and scans the terms outside any transaction, then keeps them. */
    public BillingIdentityDto upload(Long freelanceId, String originalName, byte[] bytes) {
        return upload(freelanceId, originalName, bytes, null);
    }

    /** Checks and scans the terms outside any transaction, enforcing an optional workspace optimistic-lock version. */
    public BillingIdentityDto upload(Long freelanceId, String originalName, byte[] bytes, Long version) {
        if (bytes.length == 0 || bytes.length > DocumentTermsFile.MAX_BYTES) {
            throw new IllegalArgumentException("Terms and conditions hold 5 MB at most");
        }
        String name = fileName(originalName);
        NetworkDocuments.Type type;
        try {
            type = NetworkDocuments.detect(name, bytes);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Send the terms and conditions as a PDF", e);
        }
        if (!"pdf".equals(type.extension())) {
            throw new IllegalArgumentException("Send the terms and conditions as a PDF");
        }
        scanner.scan(bytes).ifPresent(signature -> {
            log.warn("Workspace {} uploaded terms holding {}: refused", freelanceId, signature);
            throw new IllegalArgumentException(MalwareScanner.refusal(signature));
        });
        int pages;
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new IllegalArgumentException("This PDF is protected: save it without a password");
            }
            if (PdfFormTemplate.scripted(document)) {
                throw new IllegalArgumentException("This PDF runs scripts or actions: save it without them");
            }
            pages = document.getNumberOfPages();
        } catch (IOException e) {
            throw new IllegalArgumentException("This PDF cannot be opened: send it without a password", e);
        }
        if (pages == 0 || pages > DocumentTermsFile.MAX_PAGES) {
            throw new IllegalArgumentException("Terms and conditions run " + DocumentTermsFile.MAX_PAGES + " pages at most");
        }
        int counted = pages;
        return transactions.write(() -> {
            Freelance freelance = freelance(freelanceId);
            OptimisticLocks.check(Freelance.class, freelanceId, version, freelance.getVersion());
            Long oldId = freelance.getBilling() == null ? null : freelance.getBilling().getQuoteTermsFileId();
            boolean deleteOld = oldId != null && isUnreferenced(oldId);
            long replacedBytes = deleteOld ? files.findById(oldId)
                .map(existing -> existing.getContent() == null ? 0L : (long) existing.getContent().length).orElse(0L) : 0L;
            UserStorageQuotaService quota = this.storageQuota;
            if (quota != null) {
                quota.checkWorkspaceQuota(freelanceId, bytes.length, replacedBytes);
            }
            DocumentTermsFile file = new DocumentTermsFile();
            file.setFreelanceId(freelanceId);
            file.setFileName(name.isBlank() ? "cgv.pdf" : name.length() > 200 ? name.substring(name.length() - 200) : name);
            file.setPages(counted);
            file.setContent(bytes);
            DocumentTermsFile saved = files.save(file);
            BillingIdentity billing = Objects.requireNonNullElseGet(freelance.getBilling(), BillingIdentity::new);
            billing.setQuoteTermsFileId(saved.getId());
            freelance.setBilling(billing);
            freelance = freelances.saveAndFlush(freelance);
            if (deleteOld) {
                files.deleteById(oldId);
            }
            log.info("Workspace {} set terms file {} ({} pages)", freelanceId, saved.getId(), counted);
            return BillingIdentityService.toDto(freelance);
        });
    }

    /** Stops appending the file to the quotes to come; those sent with it keep it, and unreferenced blobs are reclaimed. */
    @Transactional
    public BillingIdentityDto remove(Long freelanceId) {
        return remove(freelanceId, null);
    }

    /** Stops appending the file to the quotes to come, enforcing an optional workspace optimistic-lock version. */
    @Transactional
    public BillingIdentityDto remove(Long freelanceId, Long version) {
        Freelance freelance = freelance(freelanceId);
        OptimisticLocks.check(Freelance.class, freelanceId, version, freelance.getVersion());
        if (freelance.getBilling() != null) {
            Long oldId = freelance.getBilling().getQuoteTermsFileId();
            freelance.getBilling().setQuoteTermsFileId(null);
            freelance = freelances.saveAndFlush(freelance);
            if (oldId != null && isUnreferenced(oldId)) {
                files.deleteById(oldId);
            }
        }
        return BillingIdentityService.toDto(freelance);
    }

    private boolean isUnreferenced(Long fileId) {
        QuoteRepository quoteRepo = this.quotes;
        return quoteRepo != null && !quoteRepo.existsByTermsFileId(fileId);
    }

    @Transactional(readOnly = true)
    public DocumentTermsFile get(Long freelanceId, Long id) {
        return files.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("File not found"));
    }

    /** A file by its id, for a quote that appends it; none when it is gone. */
    @Transactional(readOnly = true)
    public Optional<byte[]> content(Long id) {
        return id == null ? Optional.empty() : files.findById(id).map(DocumentTermsFile::getContent);
    }

    private static String fileName(String original) {
        if (original == null || original.isBlank()) {
            return "cgv.pdf";
        }
        String path = original.replace('\\', '/');
        String name = path.substring(path.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").strip();
        return name.isEmpty() ? "cgv.pdf" : name;
    }

    private Freelance freelance(Long freelanceId) {
        return freelances.findById(freelanceId).orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
    }
}
