package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ContactEmailService;
import dev.swirlit.indezy.service.QuoteService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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

/** A workspace's quotes: drafts, sending, the client's answer, the invoice and the PDF. Each one answers 404 to another workspace. */
@RestController
@RequestMapping("/quotes")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Quotes", description = "Quotes for fixed-price work, from drafts to the invoice")
public class QuoteController {

    private final QuoteService quotes;
    private final AccessGuard accessGuard;
    private ContactEmailService contactEmails;

    @Autowired(required = false)
    void setContactEmails(ContactEmailService service) {
        this.contactEmails = service;
    }

    @Operation(summary = "The workspace's quotes, newest first")
    @GetMapping
    public ResponseEntity<List<QuoteDtos.Quote>> list(
            @RequestParam(required = false) @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(10_000) Integer page,
                                                      @RequestParam(required = false) @jakarta.validation.constraints.Min(1)
                                                      @jakarta.validation.constraints.Max(OptionalPagination.MAX_SIZE) Integer size) {
        return OptionalPagination.slice(quotes.list(workspace()), page, size);
    }

    @Operation(summary = "Write a draft")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public QuoteDtos.Quote create(@Valid @RequestBody QuoteDtos.Draft draft) {
        return quotes.create(workspace(), draft);
    }

    @Operation(summary = "Change a draft")
    @PutMapping("/{id}")
    public QuoteDtos.Quote update(@PathVariable Long id, @Valid @RequestBody QuoteDtos.Draft draft) {
        return quotes.update(workspace(), id, draft);
    }

    @Operation(summary = "Delete a draft")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, @RequestParam(required = false) Long version) {
        quotes.delete(workspace(), id, version);
    }

    @Operation(summary = "Send a draft with the next quote number of the year")
    @PostMapping("/{id}/send")
    public QuoteDtos.Quote send(@PathVariable Long id, @Valid @RequestBody(required = false) QuoteDtos.Send request) {
        return quotes.send(workspace(), id, request);
    }

    @Operation(summary = "Send a quote by email with its PDF (and attached terms) automatically attached")
    @PostMapping("/{id}/email")
    public ContactInteractionDto sendByEmail(@PathVariable Long id,
                                             @Valid @RequestBody InvoiceController.EmailDocumentRequest request) {
        ContactEmailService mailer = this.contactEmails;
        if (mailer == null) {
            throw new InvalidStateException("Email service is unavailable");
        }
        Long workspace = workspace();
        accessGuard.requireContact(request.contactId());
        QuoteDtos.Quote quote = quotes.get(workspace, id);
        if (quote.status() == QuoteStatus.DRAFT) {
            throw new InvalidStateException("Send/finalize the quote before emailing it");
        }
        ActivityReportService.PdfFile pdf = quotes.renderPdf(workspace, id);
        return mailer.sendWithAttachment(SecurityUtils.getCurrentUserId(), workspace, request.contactId(),
            new ContactEmailService.Message(quote.projectId(), request.subject(), request.body(), false,
                Boolean.TRUE.equals(request.copy()), quote.language(), false, null, null, null, null, null, false),
            new Email.Attachment(pdf.fileName(), MediaType.APPLICATION_PDF_VALUE, pdf.content()));
    }

    @Operation(summary = "Extend the validity of a sent or expired quote from today")
    @PostMapping("/{id}/extend")
    public QuoteDtos.Quote extend(@PathVariable Long id,
                                  @RequestParam(required = false) @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(365) Integer validityDays,
                                  @RequestParam(required = false) Long version) {
        return quotes.extend(workspace(), id, validityDays, version);
    }

    @Operation(summary = "Record that the client accepted or refused a sent quote")
    @PutMapping("/{id}/decision")
    public QuoteDtos.Quote decide(@PathVariable Long id, @Valid @RequestBody QuoteDtos.Decision decision) {
        return quotes.decide(workspace(), id, decision);
    }

    @Operation(summary = "Draft the invoice of an accepted quote")
    @PostMapping("/{id}/invoice")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceDtos.Invoice invoice(@PathVariable Long id, @RequestParam(required = false) Long version) {
        return quotes.invoice(workspace(), id, version);
    }

    @Operation(summary = "Draft the deposit invoice of an accepted quote that asks one")
    @PostMapping("/{id}/deposit")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceDtos.Invoice deposit(@PathVariable Long id, @RequestParam(required = false) Long version) {
        return quotes.deposit(workspace(), id, version);
    }

    @Operation(summary = "The quote as a PDF")
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable Long id) {
        return PdfResponses.attachment(quotes.renderPdf(workspace(), id));
    }

    @Operation(summary = "The Word template filled with the latest document, or a sample before the first")
    @GetMapping("/template-preview")
    public ResponseEntity<byte[]> templatePreview() {
        ActivityReportService.PdfFile file = quotes.previewTemplate(workspace());
        return PdfResponses.copy(file);
    }

    @Operation(summary = "The quote as a Word file laid out like its PDF")
    @GetMapping("/{id}/docx")
    public ResponseEntity<byte[]> docx(@PathVariable Long id) {
        ActivityReportService.PdfFile file = quotes.renderDocx(workspace(), id);
        return PdfResponses.copy(file);
    }

    private Long workspace() {
        return accessGuard.requireWorkspace(null);
    }
}
