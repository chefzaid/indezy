package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.BodyBlock;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.pdf.PagePreview;
import dev.swirlit.indezy.pdf.QuotePdfRenderer;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Renders invoices and billing previews (PDF, DOCX, style preview, and Word template preview) outside DB transactions,
 * and maps seller/buyer snapshots from billing identity and client entities.
 */
@Service
@RequiredArgsConstructor
public class InvoiceRenderingService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final InvoiceRepository invoices;
    private final ClientRepository clients;
    private final FreelanceRepository freelances;
    private final InvoicePdfRenderer pdf;
    private final Clock clock;

    private DocumentTemplateService templates;
    private QuotePdfRenderer quotePdf;
    private DocumentTermsFileRepository termsFiles;
    private Transactions tx = Transactions.inline();

    @Autowired(required = false)
    void setTemplates(DocumentTemplateService templates) {
        this.templates = templates;
    }

    @Autowired(required = false)
    void setQuotePdf(QuotePdfRenderer renderer) {
        this.quotePdf = renderer;
    }

    @Autowired(required = false)
    void setTermsFiles(DocumentTermsFileRepository termsFiles) {
        this.termsFiles = termsFiles;
    }

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    /** Renders an invoice as PDF or DOCX outside the DB write transaction. */
    public ActivityReportService.PdfFile render(Long freelanceId, Long id, boolean word) {
        record RenderData(Invoice invoice, InvoiceSeller seller, InvoiceBuyer buyer, String fileName, byte[] template) {
        }
        RenderData data = tx.read(() -> {
            Invoice invoice = invoices.findByIdAndFreelanceId(id, freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
            boolean draft = invoice.getStatus() == InvoiceStatus.DRAFT;
            InvoiceSeller seller = draft ? seller(BillingIdentityService.toDto(freelances.findById(freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Workspace not found")))) : invoice.getSeller();
            InvoiceBuyer buyer = draft ? clients.findById(invoice.getClientId()).map(InvoiceRenderingService::buyer)
                .orElseGet(InvoiceBuyer::new) : invoice.getBuyer();
            boolean english = invoice.getLanguage() == DocumentLanguage.EN;
            String name = invoice.isCreditNote() ? (english ? "credit-note" : "avoir") :
                invoice.isDeposit() ? (english ? "deposit-invoice" : "facture-acompte") :
                    (english ? "invoice" : "facture");
            String fileName = name + "-" + (draft ? (english ? "draft-" : "brouillon-") + invoice.getId() :
                invoice.getNumber()) + (word ? ".docx" : ".pdf");
            byte[] template = word && templates != null ? templates.content(freelanceId, DocumentTemplateKind.INVOICE).orElse(null) : null;
            return new RenderData(invoice, seller, buyer, fileName, template);
        });
        return new ActivityReportService.PdfFile(data.fileName(),
            word ? pdf.renderDocx(data.invoice(), data.seller(), data.buyer(), data.template()) :
                pdf.render(data.invoice(), data.seller(), data.buyer(), java.time.ZonedDateTime.now(clock.withZone(PARIS))));
    }

    /** Renders a single page of an invoice or quote style preview from unsaved billing identity settings. */
    public PagePreview stylePreview(Long freelanceId, BillingIdentityDto identity, boolean quote, int page, DocumentLanguage language) {
        DocumentLanguage lang = Objects.requireNonNullElse(language, DocumentLanguage.FR);
        boolean english = lang == DocumentLanguage.EN;
        record PreviewInput(Invoice sample, InvoiceBuyer buyer, byte[] termsPdf) {
        }
        PreviewInput input = tx.read(() -> {
            Invoice sample = new Invoice();
            sample.setStatus(InvoiceStatus.ISSUED);
            sample.setLanguage(lang);
            Optional<Invoice> latest = invoices.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId);
            InvoiceBuyer buyer = latest.map(invoice -> invoice.getStatus() == InvoiceStatus.DRAFT ? clients.findById(invoice.getClientId())
                .map(InvoiceRenderingService::buyer).orElseGet(InvoiceRenderingService::sampleBuyer) : invoice.getBuyer())
                .orElseGet(InvoiceRenderingService::sampleBuyer);
            BigDecimal sampleVat = Boolean.TRUE.equals(identity.vatExempt()) ? BigDecimal.ZERO :
                BigDecimal.valueOf(Objects.requireNonNullElse(identity.vatRate(), 20.0));
            sample.setLines(latest.map(invoice -> List.copyOf(invoice.getLines())).filter(lines -> !lines.isEmpty())
                .orElse(List.of(new InvoiceLine(english ? "Consulting (example)" : "Prestation de conseil (exemple)",
                    BigDecimal.valueOf(5), BigDecimal.valueOf(600), sampleVat))));
            LocalDate today = LocalDate.now(clock.withZone(PARIS));
            sample.setNumber(Objects.requireNonNullElse(identity.invoicePrefix(), "F") + today.getYear() + "-0042");
            sample.setIssueDate(today);
            sample.setDueDate(today.plusDays(Objects.requireNonNullElse(identity.paymentTermDays(), 30)));
            byte[] termsPdf = quote && quotePdf != null && identity.quoteTermsFileId() != null && termsFiles != null ?
                termsFiles.findByIdAndFreelanceId(identity.quoteTermsFileId(), freelanceId)
                    .map(DocumentTermsFile::getContent).orElse(null) : null;
            return new PreviewInput(sample, buyer, termsPdf);
        });
        Invoice sample = input.sample();
        InvoiceBuyer buyer = input.buyer();
        if (quote && quotePdf != null) {
            Quote sampleQuote = new Quote();
            sampleQuote.setLanguage(lang);
            sampleQuote.setStatus(QuoteStatus.SENT);
            sampleQuote.setNumber("D" + sample.getIssueDate().getYear() + "-0042");
            sampleQuote.setIssueDate(sample.getIssueDate());
            sampleQuote.setNotes(identity.quoteNotes());
            sampleQuote.setLines(sample.getLines());
            return PagePreview.of(quotePdf.render(sampleQuote, quoteSeller(identity), buyer, identity.paymentTermDays(),
                identity.quoteTerms(), input.termsPdf()), page);
        }
        sample.setNotes(identity.invoiceNotes());
        return PagePreview.of(pdf.render(sample, quote ? quoteSeller(identity) : seller(identity), buyer), page);
    }

    /** Renders the workspace's Word invoice template filled with the latest invoice or a sample one. */
    public ActivityReportService.PdfFile previewTemplate(Long freelanceId) {
        record TemplatePreviewInput(byte[] template, Long latestId, InvoiceSeller sampleSeller) {
        }
        TemplatePreviewInput input = tx.read(() -> {
            byte[] template = (templates == null ? Optional.<byte[]>empty() : templates.content(freelanceId, DocumentTemplateKind.INVOICE))
                .orElseThrow(() -> new ResourceNotFoundException("No Word template for the invoices"));
            Optional<Invoice> latest = invoices.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId);
            if (latest.isPresent()) {
                return new TemplatePreviewInput(template, latest.get().getId(), null);
            }
            InvoiceSeller seller = seller(BillingIdentityService.toDto(freelances.findById(freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Workspace not found"))));
            return new TemplatePreviewInput(template, null, seller);
        });
        if (input.latestId() != null) {
            return new ActivityReportService.PdfFile("apercu-modele-facture.docx", render(freelanceId, input.latestId(), true).content());
        }
        Invoice sample = new Invoice();
        sample.setStatus(InvoiceStatus.DRAFT);
        sample.setLanguage(DocumentLanguage.FR);
        sample.setLines(List.of(new InvoiceLine("Prestation de conseil (exemple)", BigDecimal.valueOf(5), BigDecimal.valueOf(600), BigDecimal.valueOf(20))));
        return new ActivityReportService.PdfFile("apercu-modele-facture.docx", pdf.renderDocx(sample, input.sampleSeller(), sampleBuyer(), input.template()));
    }

    /** The client of a sample document. */
    static InvoiceBuyer sampleBuyer() {
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Client exemple");
        buyer.setAddress("1 rue de l'Exemple\n75001 Paris");
        return buyer;
    }

    /** The seller as a quote states it: the invoices' style, but the quotes' own accent colour and layout when set. */
    static InvoiceSeller quoteSeller(BillingIdentityDto identity) {
        InvoiceSeller seller = seller(identity);
        if (identity.quoteAccentColor() != null) {
            seller.setAccentColor(identity.quoteAccentColor());
        }
        if (identity.quoteTheme() != null) {
            seller.setTheme(identity.quoteTheme());
        }
        return seller;
    }

    static InvoiceSeller seller(BillingIdentityDto identity) {
        InvoiceSeller seller = new InvoiceSeller();
        seller.setName(identity.legalName());
        seller.setLegalForm(identity.legalForm());
        seller.setSiret(identity.siret());
        seller.setVatNumber(identity.vatNumber());
        seller.setVatExempt(identity.vatExempt());
        seller.setShareCapital(identity.shareCapital());
        seller.setRegistration(identity.registration());
        seller.setAddress(identity.address());
        seller.setIban(identity.iban());
        seller.setBic(identity.bic());
        seller.setLatePaymentRate(identity.latePaymentRate());
        seller.setAccentColor(identity.accentColor());
        seller.setLogoId(identity.logoId());
        seller.setLetterheadId(identity.letterheadId());
        seller.setLetterheadTopMm(identity.letterheadTop());
        seller.setLetterheadBottomMm(identity.letterheadBottom());
        seller.setTheme(identity.theme());
        seller.setBodyBlocks(BodyBlock.store(identity.bodyBlocks()));
        seller.setBlockStyles(dev.swirlit.indezy.model.BlockStyle.store(identity.blockStyles()));
        seller.setLogoPlacement(identity.logoPlacement());
        seller.setLogoSize(identity.logoSize());
        seller.setHeader(identity.header());
        seller.setFont(identity.font());
        seller.setFontFileId(identity.fontFileId());
        seller.setFontFamily(identity.fontFamily());
        seller.setFooter(identity.footer());
        seller.setFooterCenter(identity.footerCenter());
        seller.setFooterRight(identity.footerRight());
        seller.setPageHeaderLeft(identity.pageHeaderLeft());
        seller.setPageHeaderRight(identity.pageHeaderRight());
        return seller;
    }

    static InvoiceBuyer buyer(Client client) {
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName(client.getCompanyName());
        String address = client.getAddress() == null ? null : client.getAddress().strip();
        String city = client.getCity() == null ? null : client.getCity().strip();
        boolean cityAlreadyInAddress = address != null && city != null && !city.isBlank() &&
            address.toLowerCase(Locale.ROOT).contains(city.toLowerCase(Locale.ROOT));
        buyer.setAddress(Stream.of(address, cityAlreadyInAddress ? null : city).filter(part -> part != null && !part.isBlank())
            .collect(Collectors.joining("\n")));
        buyer.setSiren(client.getSiren());
        buyer.setVatNumber(client.getVatNumber());
        return buyer;
    }
}
