package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.AccountingExportService;
import dev.swirlit.indezy.service.BankReconciliationService;
import dev.swirlit.indezy.service.BillingIdentityService;
import dev.swirlit.indezy.service.ContactEmailService;
import dev.swirlit.indezy.service.EcbExchangeRateService;
import dev.swirlit.indezy.service.InvoicePaymentDelays;
import dev.swirlit.indezy.service.ContributionService;
import dev.swirlit.indezy.service.InvoiceService;
import dev.swirlit.indezy.service.RevenueCeilingService;
import dev.swirlit.indezy.service.TaxCalendarService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** A workspace's invoices: drafts, issuing, payment and PDF. Each one answers 404 to another workspace. */
@RestController
@RequestMapping("/invoices")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Invoices", description = "Invoices to clients, from drafts to payment")
public class InvoiceController {

    private final InvoiceService invoices;
    private final AccountingExportService accountingExport;
    private final InvoicePaymentDelays paymentDelays;
    private final AccessGuard accessGuard;
    private final BillingIdentityService billingIdentity;
    private final BankReconciliationService reconciliation;
    private final RevenueCeilingService ceilings;
    private final ContributionService contributions;
    private final TaxCalendarService taxCalendar;
    private ContactEmailService contactEmails;
    private EcbExchangeRateService ecbRates;

    @Autowired(required = false)
    void setContactEmails(ContactEmailService service) {
        this.contactEmails = service;
    }

    @Autowired(required = false)
    void setEcbRates(EcbExchangeRateService service) {
        this.ecbRates = service;
    }

    /** Request to email a rendered invoice/quote PDF to a contact through Indezy. */
    public record EmailDocumentRequest(@NotNull Long contactId,
                                       @NotBlank @Size(max = ContactEmailService.SUBJECT_MAX) String subject,
                                       @NotBlank @Size(max = ContactEmailService.BODY_MAX) String body,
                                       Boolean copy) {
        @Override
        public String toString() {
            return "EmailDocumentRequest[contactId=" + contactId + "]";
        }
    }

    @Operation(summary = "The workspace's invoices, newest first")
    @GetMapping("/by-freelance/{freelanceId}")
    public ResponseEntity<List<InvoiceDtos.Invoice>> list(@PathVariable Long freelanceId,
                                                          @RequestParam(required = false) @Min(0) Integer page,
                                                          @RequestParam(required = false) @Min(1) @Max(OptionalPagination.MAX_SIZE) Integer size) {
        accessGuard.requireFreelance(freelanceId);
        return OptionalPagination.slice(invoices.list(freelanceId), page, size);
    }

    @Operation(summary = "One invoice")
    @GetMapping("/{id}")
    public InvoiceDtos.Invoice get(@PathVariable Long id) {
        return invoices.get(workspace(), id);
    }

    @Operation(summary = "Write a draft by hand")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceDtos.Invoice create(@Valid @RequestBody InvoiceDtos.Draft draft) {
        return invoices.create(workspace(), draft);
    }

    /** The year's revenue received against the micro-entreprise ceiling and the VAT franchise thresholds. */
    @Operation(summary = "The year's revenue received against the micro-entreprise ceiling and the VAT franchise thresholds")
    @GetMapping("/ceilings")
    public RevenueCeilingService.Ceilings ceilings(@RequestParam(required = false) @Min(2000) @Max(2100) Integer year) {
        return ceilings.ceilings(workspace(), year);
    }

    /** The URSSAF contributions on the year's revenue received, with each declaration's deadline for a micro-entreprise. */
    @Operation(summary = "The URSSAF contributions on the year's revenue received, and each declaration's deadline for a micro-entreprise")
    @GetMapping("/contributions")
    public ContributionService.Estimate contributions(@RequestParam(required = false) @Min(2000) @Max(2100) Integer year) {
        return contributions.estimate(workspace(), year);
    }

    /** The CFE and VAT deadlines of the next twelve months, with the VAT estimated from the payments received. */
    @Operation(summary = "The CFE and VAT deadlines of the next twelve months, the VAT estimated from the payments received")
    @GetMapping("/tax-calendar")
    public List<TaxCalendarService.Deadline> taxCalendar() {
        return taxCalendar.upcoming(workspace());
    }

    private java.time.Clock clock = java.time.Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Operation(summary = "ECB reference exchange rate (1 unit of currency in EUR)")
    @GetMapping("/exchange-rate")
    public InvoiceDtos.ExchangeRateQuote exchangeRate(@RequestParam InvoiceCurrency currency,
                                                      @RequestParam(required = false) java.time.LocalDate date) {
        accessGuard.requireWorkspace(null);
        EcbExchangeRateService service = this.ecbRates;
        if (service == null) {
            return new InvoiceDtos.ExchangeRateQuote(currency,
                date != null ? date : java.time.LocalDate.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)),
                java.math.BigDecimal.ONE, "FALLBACK");
        }
        return service.quote(currency, date);
    }

    @Operation(summary = "Monthly Déclaration Européenne de Services (DES) summary for EU reverse-charge invoices")
    @GetMapping("/des/{year}/{month}")
    public InvoiceDtos.DesSummary desSummary(@PathVariable @Min(2000) @Max(2100) int year,
                                             @PathVariable @Min(1) @Max(12) int month) {
        return invoices.desSummary(workspace(), year, month);
    }

    @Operation(summary = "How each client pays: its paid invoices, average days to payment and past the due date")
    @GetMapping("/payment-delays")
    public List<InvoiceDtos.PaymentDelay> paymentDelays() {
        return paymentDelays.byClient(workspace());
    }

    @Operation(summary = "The activity reports that can be invoiced: days worked, not rejected, not invoiced yet")
    @GetMapping("/invoiceable-reports")
    public List<InvoiceDtos.InvoiceableReport> invoiceableReports() {
        return invoices.invoiceableReports(workspace());
    }

    @Operation(summary = "Draft the invoice of a month's activity report")
    @PostMapping("/from-report")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceDtos.Invoice fromReport(@Valid @RequestBody InvoiceDtos.FromReport request) {
        accessGuard.requireProject(request.projectId());
        return invoices.fromReport(workspace(), request);
    }

    @Operation(summary = "Draft a credit note of an issued invoice")
    @PostMapping("/{id}/credit-note")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceDtos.Invoice creditNote(@PathVariable Long id, @RequestParam(required = false) Long version) {
        return invoices.creditNote(workspace(), id, version);
    }

    @Operation(summary = "Change a draft")
    @PutMapping("/{id}")
    public InvoiceDtos.Invoice update(@PathVariable Long id, @Valid @RequestBody InvoiceDtos.Draft draft) {
        return invoices.update(workspace(), id, draft);
    }

    @Operation(summary = "Delete a draft")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, @RequestParam(required = false) Long version) {
        invoices.delete(workspace(), id, version);
    }

    @Operation(summary = "Issue a draft with the next number of the year")
    @PostMapping("/{id}/issue")
    public InvoiceDtos.Invoice issue(@PathVariable Long id, @Valid @RequestBody(required = false) InvoiceDtos.Issue request) {
        return invoices.issue(workspace(), id, request);
    }

    @Operation(summary = "Record when an issued invoice was paid, or that it is not")
    @PutMapping("/{id}/payment")
    public InvoiceDtos.Invoice pay(@PathVariable Long id, @Valid @RequestBody(required = false) InvoiceDtos.Payment payment) {
        return invoices.pay(workspace(), id, payment);
    }

    @Operation(summary = "Send an issued invoice (or credit note) by email with its Factur-X PDF attached")
    @PostMapping("/{id}/email")
    public ContactInteractionDto sendByEmail(@PathVariable Long id, @Valid @RequestBody EmailDocumentRequest request) {
        ContactEmailService mailer = this.contactEmails;
        if (mailer == null) {
            throw new InvalidStateException("Email service is unavailable");
        }
        Long workspace = workspace();
        accessGuard.requireContact(request.contactId());
        InvoiceDtos.Invoice invoice = invoices.get(workspace, id);
        if (invoice.status() == InvoiceStatus.DRAFT) {
            throw new InvalidStateException("Issue the invoice before emailing it");
        }
        ActivityReportService.PdfFile pdf = invoices.renderPdf(workspace, id);
        return mailer.sendWithAttachment(SecurityUtils.getCurrentUserId(), workspace, request.contactId(),
            new ContactEmailService.Message(invoice.projectId(), request.subject(), request.body(), false,
                Boolean.TRUE.equals(request.copy()), invoice.language(), false, null, null, null, null, null, false),
            new Email.Attachment(pdf.fileName(), MediaType.APPLICATION_PDF_VALUE, pdf.content()));
    }

    @Operation(summary = "Record that the client was reminded of an overdue invoice today")
    @PostMapping("/{id}/reminded")
    public InvoiceDtos.Invoice reminded(@PathVariable Long id, @RequestParam(required = false) Long version) {
        return version == null ? invoices.reminded(workspace(), id) : invoices.reminded(workspace(), id, version);
    }

    @Operation(summary = "Match a bank statement's credits with the invoices awaiting payment",
        description = "The statement is the bank's CSV export; nothing is recorded, each match kept is then marked paid")
    @PostMapping("/reconciliation")
    public List<BankReconciliationService.Match> reconcile(@Valid @RequestBody InvoiceDtos.Statement statement) {
        return reconciliation.match(workspace(), statement.content());
    }

    @Operation(summary = "The invoice as a PDF")
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable Long id) {
        return PdfResponses.attachment(invoices.renderPdf(workspace(), id));
    }

    @Operation(summary = "A page of an invoice in the style the billing form sets, saved or not, as an image",
        description = "With quote=true, a quote in the quotes' own accent colour and layout; page from 1; X-Preview-Pages gives the count")
    @PostMapping(value = "/style-preview", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> stylePreview(@Valid @RequestBody BillingIdentityDto identity,
                                               @RequestParam(defaultValue = "false") boolean quote,
                                               @RequestParam(defaultValue = "1") @Min(1) @Max(50) int page,
                                               @RequestParam(defaultValue = "FR") DocumentLanguage language) {
        Long workspace = workspace();
        dev.swirlit.indezy.pdf.PagePreview preview = invoices.stylePreview(workspace, billingIdentity.previewed(workspace, identity),
            quote, page, language);
        return ResponseEntity.ok().header(org.springframework.http.HttpHeaders.CACHE_CONTROL, "no-store")
            .header("X-Preview-Pages", String.valueOf(preview.pages())).contentType(MediaType.IMAGE_PNG).body(preview.png());
    }

    @Operation(summary = "The Word template filled with the latest document, or a sample before the first")
    @GetMapping("/template-preview")
    public ResponseEntity<byte[]> templatePreview() {
        ActivityReportService.PdfFile file = invoices.previewTemplate(workspace());
        return PdfResponses.copy(file);
    }

    @Operation(summary = "The invoice as a Word file laid out like its PDF")
    @GetMapping("/{id}/docx")
    public ResponseEntity<byte[]> docx(@PathVariable Long id) {
        ActivityReportService.PdfFile file = invoices.renderDocx(workspace(), id);
        return PdfResponses.copy(file);
    }

    @Operation(summary = "A year of issued invoices for the accountant",
        description = "FEC journal entries (sales and bank), or the register of invoices and credit notes as CSV")
    @GetMapping("/export/{year}")
    public ResponseEntity<byte[]> export(@PathVariable @Min(2000) @Max(2100) int year,
                                         @RequestParam(defaultValue = "FEC") AccountingExportService.Format format,
                                         @RequestParam(defaultValue = "FR") DocumentLanguage language) {
        AccountingExportService.ExportFile file = accountingExport.export(workspace(), year, format, language);
        return PdfResponses.attachment(file.fileName(), file.contentType(), file.content());
    }

    private Long workspace() {
        return accessGuard.requireWorkspace(null);
    }
}
