package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.pdf.PagePreview;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.AccountingExportService;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.BankReconciliationService;
import dev.swirlit.indezy.service.BillingIdentityService;
import dev.swirlit.indezy.service.ContactEmailService;
import dev.swirlit.indezy.service.ContributionService;
import dev.swirlit.indezy.service.EcbExchangeRateService;
import dev.swirlit.indezy.service.InvoicePaymentDelays;
import dev.swirlit.indezy.service.InvoiceService;
import dev.swirlit.indezy.service.RevenueCeilingService;
import dev.swirlit.indezy.service.TaxCalendarService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceControllerTest {

    @Mock private InvoiceService invoices;
    @Mock private AccountingExportService accountingExport;
    @Mock private InvoicePaymentDelays paymentDelays;
    @Mock private AccessGuard accessGuard;
    @Mock private BillingIdentityService billingIdentity;
    @Mock private BankReconciliationService reconciliation;
    @Mock private RevenueCeilingService ceilings;
    @Mock private ContributionService contributions;
    @Mock private TaxCalendarService taxCalendar;
    @Mock private ContactEmailService contactEmails;
    @Mock private EcbExchangeRateService ecbRates;

    private InvoiceController controller;

    @BeforeEach
    void setUp() {
        controller = new InvoiceController(invoices, accountingExport, paymentDelays, accessGuard,
            billingIdentity, reconciliation, ceilings, contributions, taxCalendar);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static InvoiceDtos.Invoice invoiceDto(InvoiceStatus status) {
        return new InvoiceDtos.Invoice(10L, InvoiceKind.INVOICE, "F2026-0001", status, false, null, null,
            null, null, 2L, "Acme", 3L, "Java Lead", null, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31),
            null, null, DocumentLanguage.FR, null, List.of(), BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN,
            null, null, null, InvoiceCurrency.EUR, BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN, null, 1L,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.TEN, VatTreatment.STANDARD_FR);
    }

    @Test
    void coversExchangeRateFallbacksEmailSendingGuardsAndAllEndpoints() {
        when(accessGuard.requireWorkspace(null)).thenReturn(7L);

        // exchangeRate when ecbRates == null (both explicit date and null date) + when wired
        LocalDate customDate = LocalDate.of(2026, 10, 15);
        InvoiceDtos.ExchangeRateQuote fallbackWithDate = controller.exchangeRate(InvoiceCurrency.USD, customDate);
        assertThat(fallbackWithDate.date()).isEqualTo(customDate);
        assertThat(fallbackWithDate.source()).isEqualTo("FALLBACK");
        assertThat(controller.exchangeRate(InvoiceCurrency.GBP, null).source()).isEqualTo("FALLBACK");

        controller.setEcbRates(ecbRates);
        InvoiceDtos.ExchangeRateQuote ecbQuote = new InvoiceDtos.ExchangeRateQuote(InvoiceCurrency.USD, customDate,
            new BigDecimal("0.92"), "ECB");
        when(ecbRates.quote(InvoiceCurrency.USD, customDate)).thenReturn(ecbQuote);
        assertThat(controller.exchangeRate(InvoiceCurrency.USD, customDate)).isEqualTo(ecbQuote);

        // sendByEmail when contactEmails == null -> InvalidStateException
        InvoiceController.EmailDocumentRequest req = new InvoiceController.EmailDocumentRequest(5L, "Facture", "Bonjour", true);
        assertThat(req.toString()).isEqualTo("EmailDocumentRequest[contactId=5]");
        assertThatThrownBy(() -> controller.sendByEmail(10L, req)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("unavailable");

        // sendByEmail with DRAFT invoice -> InvalidStateException
        controller.setContactEmails(contactEmails);
        when(invoices.get(7L, 10L)).thenReturn(invoiceDto(InvoiceStatus.DRAFT));
        assertThatThrownBy(() -> controller.sendByEmail(10L, req)).isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("Issue the invoice");

        // sendByEmail with ISSUED invoice -> renders PDF and delegates to mailer
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(99L, null, List.of()));
        when(invoices.get(7L, 10L)).thenReturn(invoiceDto(InvoiceStatus.ISSUED));
        when(invoices.renderPdf(7L, 10L)).thenReturn(new ActivityReportService.PdfFile("F2026-0001.pdf", new byte[] {1, 2}));
        ContactInteractionDto sent = mock(ContactInteractionDto.class);
        when(contactEmails.sendWithAttachment(eq(99L), eq(7L), eq(5L), any(), any())).thenReturn(sent);
        assertThat(controller.sendByEmail(10L, req)).isSameAs(sent);

        // Remaining endpoints
        when(invoices.list(7L)).thenReturn(List.of());
        assertThat(controller.list(7L, null, null).getBody()).isEmpty();
        assertThat(controller.get(10L).status()).isEqualTo(InvoiceStatus.ISSUED);
        InvoiceDtos.Draft draft = mock(InvoiceDtos.Draft.class);
        when(invoices.create(7L, draft)).thenReturn(invoiceDto(InvoiceStatus.DRAFT));
        assertThat(controller.create(draft).status()).isEqualTo(InvoiceStatus.DRAFT);
        controller.ceilings(2026);
        verify(ceilings).ceilings(7L, 2026);
        controller.contributions(2026);
        verify(contributions).estimate(7L, 2026);
        controller.taxCalendar();
        verify(taxCalendar).upcoming(7L);
        controller.desSummary(2026, 10);
        verify(invoices).desSummary(7L, 2026, 10);
        controller.paymentDelays();
        verify(paymentDelays).byClient(7L);
        controller.invoiceableReports();
        verify(invoices).invoiceableReports(7L);
        InvoiceDtos.FromReport fromReport = new InvoiceDtos.FromReport(3L, 2026, 10);
        controller.fromReport(fromReport);
        verify(accessGuard).requireProject(3L);
        verify(invoices).fromReport(7L, fromReport);
        controller.creditNote(10L, null);
        verify(invoices).creditNote(7L, 10L, null);
        controller.update(10L, draft);
        verify(invoices).update(7L, 10L, draft);
        controller.delete(10L, null);
        verify(invoices).delete(7L, 10L, null);
        controller.issue(10L, null);
        verify(invoices).issue(7L, 10L, null);
        controller.pay(10L, null);
        verify(invoices).pay(7L, 10L, null);
        controller.reminded(10L, null);
        verify(invoices).reminded(7L, 10L);
        controller.reconcile(new InvoiceDtos.Statement("date;amount"));
        verify(reconciliation).match(7L, "date;amount");
        assertThat(controller.pdf(10L).getBody()).containsExactly(1, 2);

        BillingIdentityDto idDto = mock(BillingIdentityDto.class);
        when(billingIdentity.previewed(7L, idDto)).thenReturn(idDto);
        when(invoices.stylePreview(7L, idDto, false, 1, DocumentLanguage.FR)).thenReturn(new PagePreview(new byte[] {9}, 2));
        assertThat(controller.stylePreview(idDto, false, 1, DocumentLanguage.FR).getHeaders().getFirst("X-Preview-Pages")).isEqualTo("2");

        when(invoices.previewTemplate(7L)).thenReturn(new ActivityReportService.PdfFile("preview.docx", new byte[] {3}));
        assertThat(controller.templatePreview().getBody()).containsExactly(3);
        when(invoices.renderDocx(7L, 10L)).thenReturn(new ActivityReportService.PdfFile("F2026-0001.docx", new byte[] {4}));
        assertThat(controller.docx(10L).getBody()).containsExactly(4);
        when(accountingExport.export(7L, 2026, AccountingExportService.Format.FEC, DocumentLanguage.FR))
            .thenReturn(new AccountingExportService.ExportFile("fec.txt", "text/plain", new byte[] {5}));
        assertThat(controller.export(2026, AccountingExportService.Format.FEC, DocumentLanguage.FR).getBody()).containsExactly(5);
    }
}
