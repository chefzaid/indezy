package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.media.NetworkImages;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.DocumentLogo;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

/**
 * The logo on a workspace's invoices and quotes (see docs/features.md#billing-identity): a PNG or JPEG of 2 MB at most,
 * drawn anew (which drops what else it carries) at most {@value DocumentLogo#LONGEST_SIDE} pixels on its longest side.
 * Each upload is a new logo, so the documents issued with the previous one keep printing it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentLogoService {

    private final FreelanceRepository freelances;
    private final DocumentLogoRepository logos;
    private Transactions transactions;
    private UserStorageQuotaService storageQuota;
    private MalwareScanner malwareScanner;
    private InvoiceRepository invoices;
    private QuoteRepository quotes;

    @Autowired(required = false)
    void setMalwareScanner(MalwareScanner scanner) {
        this.malwareScanner = scanner;
    }

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        this.transactions = transactions;
    }

    @Autowired(required = false)
    void setStorageQuota(UserStorageQuotaService quota) {
        this.storageQuota = quota;
    }

    @Autowired(required = false)
    void setDocumentReferences(InvoiceRepository invoiceRepo, QuoteRepository quoteRepo) {
        this.invoices = invoiceRepo;
        this.quotes = quoteRepo;
    }

    /** Decodes and resizes the logo outside any DB transaction, then persists in a short write transaction. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public BillingIdentityDto upload(Long freelanceId, byte[] bytes) {
        return upload(freelanceId, bytes, null);
    }

    /** Decodes, scans, and resizes the logo outside any DB transaction, then persists with optional optimistic-lock check. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public BillingIdentityDto upload(Long freelanceId, byte[] bytes, Long version) {
        if (bytes.length == 0 || bytes.length > DocumentLogo.UPLOAD_MAX_BYTES) {
            throw new IllegalArgumentException("A logo holds 2 MB at most");
        }
        MalwareScanner scanner = this.malwareScanner;
        if (scanner != null) {
            scanner.scan(bytes).ifPresent(signature -> {
                log.warn("Workspace {} uploaded a logo holding {}: refused", freelanceId, signature);
                throw new IllegalArgumentException(MalwareScanner.refusal(signature));
            });
        }
        NetworkImages.Image made;
        try {
            BufferedImage read = ImageIO.read(new ByteArrayInputStream(NetworkImages.process(bytes).content()));
            if (read == null) {
                throw new IllegalArgumentException("This image cannot be read: send a PNG or a JPEG");
            }
            made = NetworkImages.write(read, DocumentLogo.LONGEST_SIDE);
        } catch (IOException e) {
            throw new IllegalArgumentException("This image cannot be read: send a PNG or a JPEG", e);
        }
        Transactions tx = this.transactions;
        return tx != null ? tx.write(() -> persistLogo(freelanceId, made, version)) : persistLogo(freelanceId, made, version);
    }

    private BillingIdentityDto persistLogo(Long freelanceId, NetworkImages.Image made, Long version) {
        Freelance freelance = freelance(freelanceId);
        OptimisticLocks.check(freelance, version);
        Long oldId = freelance.getBilling() == null ? null : freelance.getBilling().getLogoId();
        boolean deleteOld = oldId != null && isUnreferenced(oldId);
        long replacedBytes = deleteOld ? logos.findById(oldId)
            .map(existing -> existing.getContent() == null ? 0L : (long) existing.getContent().length).orElse(0L) : 0L;
        UserStorageQuotaService quota = this.storageQuota;
        if (quota != null) {
            quota.checkWorkspaceQuota(freelanceId, made.content().length, replacedBytes);
        }
        DocumentLogo logo = new DocumentLogo();
        logo.setFreelanceId(freelanceId);
        logo.setContentType(made.contentType());
        logo.setContent(made.content());
        logo.setWidth(made.width());
        logo.setHeight(made.height());
        DocumentLogo saved = logos.save(logo);
        BillingIdentity billing = Objects.requireNonNullElseGet(freelance.getBilling(), BillingIdentity::new);
        billing.setLogoId(saved.getId());
        freelance.setBilling(billing);
        freelances.saveAndFlush(freelance);
        if (deleteOld) {
            logos.deleteById(oldId);
        }
        log.info("Workspace {} set document logo {}", freelanceId, saved.getId());
        return BillingIdentityService.toDto(freelance);
    }

    /** Takes the logo off the documents to come; those issued with it keep it, and unreferenced logos are reclaimed. */
    @Transactional
    public BillingIdentityDto remove(Long freelanceId) {
        return remove(freelanceId, null);
    }

    /** Takes the logo off the documents to come, enforcing an optional optimistic-lock version on the workspace. */
    @Transactional
    public BillingIdentityDto remove(Long freelanceId, Long version) {
        Freelance freelance = freelance(freelanceId);
        OptimisticLocks.check(freelance, version);
        if (freelance.getBilling() != null) {
            Long oldId = freelance.getBilling().getLogoId();
            freelance.getBilling().setLogoId(null);
            freelances.saveAndFlush(freelance);
            if (oldId != null && isUnreferenced(oldId)) {
                logos.deleteById(oldId);
            }
        }
        return BillingIdentityService.toDto(freelance);
    }

    private boolean isUnreferenced(Long logoId) {
        InvoiceRepository invoiceRepo = this.invoices;
        QuoteRepository quoteRepo = this.quotes;
        return invoiceRepo != null && quoteRepo != null &&
            !invoiceRepo.existsBySellerLogoId(logoId) &&
            !quoteRepo.existsBySellerLogoId(logoId);
    }

    /** One of the workspace's logos, to show or print. */
    @Transactional(readOnly = true)
    public DocumentLogo get(Long freelanceId, Long id) {
        return logos.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Logo not found"));
    }

    /** A logo by its id, for a document that prints it; none when it is gone. */
    @Transactional(readOnly = true)
    public Optional<DocumentLogo> find(Long id) {
        return id == null ? Optional.empty() : logos.findById(id);
    }

    private Freelance freelance(Long freelanceId) {
        return freelances.findById(freelanceId).orElseThrow(() -> new ResourceNotFoundException("Workspace not found"));
    }
}
