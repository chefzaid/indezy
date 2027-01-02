package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.DocumentTermsFile;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.QuoteCounter;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.pdf.QuotePdfRenderer;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.QuoteCounterRepository;
import dev.swirlit.indezy.repository.QuoteRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Quote PDF/DOCX rendering, template previewing, sequential numbering, and DTO mapping helpers extracted from
 * {@link QuoteService}.
 */
final class QuoteRenderingAndMapperHelper {

    private QuoteRenderingAndMapperHelper() {
    }

    record RenderContext(
        Transactions tx,
        ClientRepository clients,
        QuoteRepository quotes,
        DocumentTemplateService templates,
        DocumentTermsFileRepository termsFiles,
        QuotePdfRenderer pdf,
        Function<Long, BillingIdentityDto> identityLoader
    ) {
    }

    static ActivityReportService.PdfFile previewTemplate(
        Long freelanceId,
        RenderContext ctx,
        Function<Long, ActivityReportService.PdfFile> docxRenderer
    ) {
        record PreviewInput(byte[] template, Long latestId, BillingIdentityDto identity) {
        }
        PreviewInput input = ctx.tx().read(() -> {
            byte[] template = (ctx.templates() == null ? Optional.<byte[]>empty() : ctx.templates().content(freelanceId, DocumentTemplateKind.QUOTE))
                .orElseThrow(() -> new ResourceNotFoundException("No Word template for the quotes"));
            Optional<Quote> latest = ctx.quotes().findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId);
            if (latest.isPresent()) {
                return new PreviewInput(template, latest.get().getId(), null);
            }
            return new PreviewInput(template, null, ctx.identityLoader().apply(freelanceId));
        });
        if (input.latestId() != null) {
            return new ActivityReportService.PdfFile("apercu-modele-devis.docx", docxRenderer.apply(input.latestId()).content());
        }
        Quote sample = new Quote();
        sample.setLanguage(DocumentLanguage.FR);
        sample.setLines(List.of(new InvoiceLine("Prestation de conseil (exemple)", BigDecimal.valueOf(5), BigDecimal.valueOf(600),
            BigDecimal.valueOf(20))));
        BillingIdentityDto identity = input.identity();
        return new ActivityReportService.PdfFile("apercu-modele-devis.docx", ctx.pdf().renderDocx(sample, InvoiceService.quoteSeller(identity),
            InvoiceService.sampleBuyer(), identity.paymentTermDays(), identity.quoteTerms(), identity.quoteTermsFileId() != null, input.template()));
    }

    static ActivityReportService.PdfFile render(
        Long freelanceId,
        boolean word,
        RenderContext ctx,
        Supplier<Quote> quoteLoader
    ) {
        record RenderData(Quote quote, InvoiceSeller seller, InvoiceBuyer buyer, Integer paymentTermDays,
                          String terms, boolean hasTermsFile, String fileName, byte[] template, byte[] termsPdf) {
        }
        RenderData data = ctx.tx().read(() -> {
            Quote quote = quoteLoader.get();
            boolean draft = quote.getStatus() == QuoteStatus.DRAFT;
            BillingIdentityDto identity = draft ? ctx.identityLoader().apply(freelanceId) : null;
            InvoiceSeller seller = draft ? InvoiceService.quoteSeller(identity) : quote.getSeller();
            InvoiceBuyer buyer = draft ? ctx.clients().findById(quote.getClientId()).map(InvoiceService::buyer).orElseGet(InvoiceBuyer::new) :
                quote.getBuyer();
            Integer paymentTermDays = draft ? identity.paymentTermDays() : quote.getPaymentTermDays();
            boolean english = quote.getLanguage() == DocumentLanguage.EN;
            String fileName = (english ? "quote-" : "devis-") + (draft ? (english ? "draft-" : "brouillon-") + quote.getId() : quote.getNumber()) +
                (word ? ".docx" : ".pdf");
            Long termsFile = draft ? identity.quoteTermsFileId() : quote.getTermsFileId();
            String terms = draft ? identity.quoteTerms() : quote.getTerms();
            byte[] template = word && ctx.templates() != null ? ctx.templates().content(freelanceId, DocumentTemplateKind.QUOTE).orElse(null) : null;
            byte[] termsPdf = !word && termsFile != null && ctx.termsFiles() != null ?
                ctx.termsFiles().findByIdAndFreelanceId(termsFile, freelanceId).map(DocumentTermsFile::getContent).orElse(null) : null;
            return new RenderData(quote, seller, buyer, paymentTermDays, terms, termsFile != null, fileName, template, termsPdf);
        });
        if (word) {
            return new ActivityReportService.PdfFile(data.fileName(),
                ctx.pdf().renderDocx(data.quote(), data.seller(), data.buyer(), data.paymentTermDays(), data.terms(), data.hasTermsFile(), data.template()));
        }
        return new ActivityReportService.PdfFile(data.fileName(),
            ctx.pdf().render(data.quote(), data.seller(), data.buyer(), data.paymentTermDays(), data.terms(), data.termsPdf()));
    }

    static String nextNumber(QuoteCounterRepository counters, Long freelanceId, int year) {
        QuoteCounter counter = counters.findByFreelanceIdAndYear(freelanceId, year).orElseGet(() -> {
            QuoteCounter created = new QuoteCounter();
            created.setFreelanceId(freelanceId);
            created.setYear(year);
            return counters.saveAndFlush(created);
        });
        counter.setLastNumber(counter.getLastNumber() + 1);
        return String.format("%s%d-%04d", QuoteService.PREFIX, year, counter.getLastNumber());
    }

    static QuoteDtos.Quote toDto(Quote quote, List<Invoice> billing, Map<Long, String> names,
                                 ClientRepository clients, LocalDate today) {
        Long invoiceId = billing.stream()
            .filter(invoice -> invoice.getKind() == InvoiceKind.INVOICE && invoice.getStatus() != InvoiceStatus.CREDITED)
            .map(Invoice::getId).findFirst().orElse(null);
        Long depositInvoiceId = billing.stream().filter(invoice -> invoice.isDeposit() && invoice.getStatus() != InvoiceStatus.CREDITED)
            .map(Invoice::getId).findFirst().orElse(null);
        InvoiceTotals totals = InvoiceTotals.of(quote.getLines());
        BigDecimal depositedTotal = billing.stream()
            .filter(invoice -> invoice.isDeposit() && invoice.getStatus() != InvoiceStatus.CREDITED)
            .map(invoice -> InvoiceTotals.of(invoice.getLines()).total())
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean fullyDeposited = depositInvoiceId != null &&
            (depositedTotal.compareTo(totals.total()) >= 0 || Integer.valueOf(100).equals(quote.getDepositPercent()));
        String clientName = quote.getBuyer() != null && quote.getBuyer().getName() != null ? quote.getBuyer().getName() :
            names != null ? names.get(quote.getClientId()) : clients.findById(quote.getClientId()).map(Client::getCompanyName).orElse(null);
        boolean expired = quote.getStatus() == QuoteStatus.SENT && quote.getValidUntil() != null && quote.getValidUntil().isBefore(today);
        return new QuoteDtos.Quote(quote.getId(), quote.getNumber(), quote.getStatus(), expired, quote.getClientId(), clientName,
            quote.getProjectId(), quote.getProjectRole(), quote.getIssueDate(), quote.getValidityDays(), quote.getValidUntil(),
            quote.getDepositPercent(), quote.getLanguage(), quote.getNotes(), quote.getLines().stream()
            .map(line -> new InvoiceDtos.Line(line.getDescription(), line.getQuantity(), line.getUnitPrice(), line.getVatRate(), line.getUnitCode())).toList(),
            totals.excludingVat(), totals.vat(), totals.total(), quote.getDecidedOn(), invoiceId, depositInvoiceId, quote.getCreatedAt(),
            quote.getVersion(), quote.getCurrency(), fullyDeposited);
    }
}
