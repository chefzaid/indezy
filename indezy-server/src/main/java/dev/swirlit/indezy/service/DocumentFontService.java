package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentFontFile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.DocumentFont;
import dev.swirlit.indezy.pdf.FontCheck;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * The font uploaded for a workspace's invoices and quotes (see docs/features.md#billing-identity): a TrueType regular
 * face of 5 MB at most and, optionally, its bold, each checked by {@link FontCheck} and for malware, since it goes into the
 * documents sent to clients. Each upload is a new file, so the documents issued with the previous one keep it; uploading
 * one chooses it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentFontService {

    private final FreelanceRepository freelances;
    private final DocumentFontFileRepository fonts;
    private final MalwareScanner scanner;
    private final Transactions transactions;
    private UserStorageQuotaService storageQuota;
    private InvoiceRepository invoices;
    private QuoteRepository quotes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDocumentReferences(InvoiceRepository invoiceRepo, QuoteRepository quoteRepo) {
        this.invoices = invoiceRepo;
        this.quotes = quoteRepo;
    }

    /** Checks and scans the faces outside any transaction (a scan can take a while), then keeps them. */
    public BillingIdentityDto upload(Long freelanceId, byte[] regular, byte[] bold) {
        return upload(freelanceId, regular, bold, null);
    }

    /** Checks and scans the faces outside any transaction, enforcing an optional workspace optimistic-lock version. */
    public BillingIdentityDto upload(Long freelanceId, byte[] regular, byte[] bold, Long version) {
        byte[][] faces = bold == null ? new byte[][] {regular} : new byte[][] {regular, bold};
        for (byte[] face : faces) {
            if (face.length == 0 || face.length > DocumentFontFile.MAX_BYTES) {
                throw new IllegalArgumentException("A font file holds 5 MB at most");
            }
        }
        String family = FontCheck.family(regular);
        if (bold != null) {
            FontCheck.family(bold);
        }
        for (byte[] face : faces) {
            scanner.scan(face).ifPresent(signature -> {
                log.warn("Workspace {} uploaded a font holding {}: refused", freelanceId, signature);
                throw new IllegalArgumentException(MalwareScanner.refusal(signature));
            });
        }
        return transactions.write(() -> keep(freelanceId, family, regular, bold, version));
    }

    private BillingIdentityDto keep(Long freelanceId, String family, byte[] regular, byte[] bold, Long version) {
        Freelance freelance = freelances.findById(freelanceId).orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        OptimisticLocks.check(Freelance.class, freelanceId, version, freelance.getVersion());
        Long oldId = freelance.getBilling() == null ? null : freelance.getBilling().getFontFileId();
        boolean deleteOld = oldId != null && isUnreferenced(oldId);
        long replacedBytes = deleteOld ? fonts.findById(oldId)
            .map(existing -> (existing.getRegular() == null ? 0L : (long) existing.getRegular().length) +
                (existing.getBold() == null ? 0L : (long) existing.getBold().length))
            .orElse(0L) : 0L;
        UserStorageQuotaService quota = this.storageQuota;
        if (quota != null) {
            quota.checkWorkspaceQuota(freelanceId, (long) regular.length + (bold == null ? 0L : bold.length), replacedBytes);
        }
        DocumentFontFile file = new DocumentFontFile();
        file.setFreelanceId(freelanceId);
        file.setFamily(family.length() > 100 ? family.substring(0, 100) : family);
        file.setRegular(regular);
        file.setBold(bold);
        DocumentFontFile saved = fonts.save(file);
        BillingIdentity billing = Objects.requireNonNullElseGet(freelance.getBilling(), BillingIdentity::new);
        billing.setFontFileId(saved.getId());
        billing.setFontFamily(saved.getFamily());
        billing.setFont(DocumentFont.CUSTOM);
        freelance.setBilling(billing);
        freelances.saveAndFlush(freelance);
        if (deleteOld) {
            fonts.deleteById(oldId);
        }
        log.info("Workspace {} set document font {} ({})", freelanceId, saved.getId(), saved.getFamily());
        return BillingIdentityService.toDto(freelance);
    }

    /** Stops using the font for the documents to come, back to the sans-serif one; unreferenced font files are reclaimed. */
    @Transactional
    public BillingIdentityDto remove(Long freelanceId) {
        return remove(freelanceId, null);
    }

    /** Stops using the font for the documents to come, enforcing an optional workspace optimistic-lock version. */
    @Transactional
    public BillingIdentityDto remove(Long freelanceId, Long version) {
        Freelance freelance = freelances.findById(freelanceId).orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
        OptimisticLocks.check(Freelance.class, freelanceId, version, freelance.getVersion());
        BillingIdentity billing = freelance.getBilling();
        if (billing != null) {
            Long oldId = billing.getFontFileId();
            billing.setFontFileId(null);
            billing.setFontFamily(null);
            if (billing.getFont() == DocumentFont.CUSTOM) {
                billing.setFont(DocumentFont.SANS);
            }
            freelances.saveAndFlush(freelance);
            if (oldId != null && isUnreferenced(oldId)) {
                fonts.deleteById(oldId);
            }
        }
        return BillingIdentityService.toDto(freelance);
    }

    private boolean isUnreferenced(Long fontFileId) {
        InvoiceRepository invoiceRepo = this.invoices;
        QuoteRepository quoteRepo = this.quotes;
        return invoiceRepo != null && quoteRepo != null &&
            !invoiceRepo.existsBySellerFontFileId(fontFileId) &&
            !quoteRepo.existsBySellerFontFileId(fontFileId);
    }
}
