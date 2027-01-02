package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.pdf.PagePreview;
import dev.swirlit.indezy.pdf.QuotePdfRenderer;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

/**
 * Rendering, lookup, and summary helpers extracted from {@link InvoiceService} to keep the facade concise.
 */
final class InvoiceRenderingAndQueryHelper {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private InvoiceRenderingAndQueryHelper() {
    }

    record RendererConfig(InvoiceRenderingService injected, InvoiceRepository invoices, ClientRepository clients,
                          FreelanceRepository freelances, InvoicePdfRenderer pdf, Clock clock,
                          DocumentTemplateService templates, QuotePdfRenderer quotePdf,
                          DocumentTermsFileRepository termsFiles, Transactions tx) {
    }

    static InvoiceRenderingService resolveRenderer(RendererConfig config) {
        if (config.injected() != null) {
            return config.injected();
        }
        InvoiceRenderingService helper = new InvoiceRenderingService(
            config.invoices(), config.clients(), config.freelances(), config.pdf(), config.clock());
        helper.setTemplates(config.templates());
        helper.setQuotePdf(config.quotePdf());
        helper.setTermsFiles(config.termsFiles());
        helper.setTransactions(config.tx());
        return helper;
    }

    static PagePreview stylePreview(InvoiceRenderingService renderer, Long freelanceId, BillingIdentityDto identity,
                                    boolean quote, int page, DocumentLanguage language) {
        return renderer.stylePreview(freelanceId, identity, quote, page, language);
    }

    static BigDecimal creditedTotal(InvoiceRepository invoices, Invoice credited) {
        return invoices.findByCreditedInvoiceIdAndNumberIsNotNull(credited.getId()).stream()
            .map(note -> InvoiceTotals.of(note.getLines()).total()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static Invoice findOwned(InvoiceRepository invoices, Long freelanceId, Long id) {
        return invoices.findByIdAndFreelanceId(id, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
    }

    static Invoice requireDraft(InvoiceRepository invoices, Long freelanceId, Long id) {
        Invoice invoice = findOwned(invoices, freelanceId, id);
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw new InvalidStateException("An issued invoice can no longer change");
        }
        return invoice;
    }

    static InvoiceDtos.Invoice toDto(InvoiceRepository invoices, ClientRepository clients, Clock clock, Invoice invoice,
                                     Map<Long, String> names, Map<Long, BigDecimal> credited) {
        return InvoiceMapperHelper.toDto(invoice, names, credited, clients,
            inv -> creditedTotal(invoices, inv), LocalDate.now(clock.withZone(PARIS)));
    }

    static InvoiceDtos.DesSummary desSummary(InvoiceRepository invoices, Long freelanceId, int year, int month) {
        return InvoiceDesCalculator.summarize(invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId), year, month);
    }
}
