package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.ContactEmailService;
import dev.swirlit.indezy.service.QuoteService;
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
class QuoteControllerTest {

    @Mock private QuoteService quotes;
    @Mock private AccessGuard accessGuard;
    @Mock private ContactEmailService contactEmails;

    private QuoteController controller;

    @BeforeEach
    void setUp() {
        controller = new QuoteController(quotes, accessGuard);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static QuoteDtos.Quote quoteDto(Long id, QuoteStatus status) {
        return new QuoteDtos.Quote(id, "D2026-0001", status, false, 2L, "Acme", 3L, "Java Lead",
            LocalDate.of(2026, 10, 1), 30, LocalDate.of(2026, 10, 31), 30, DocumentLanguage.FR, null,
            List.of(), BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, null, null, null, null, 1L,
            InvoiceCurrency.EUR, false);
    }

    @Test
    void coversEmailSendingGuardsAndAllQuoteEndpoints() {
        when(accessGuard.requireWorkspace(null)).thenReturn(7L);

        InvoiceController.EmailDocumentRequest req = new InvoiceController.EmailDocumentRequest(5L, "Devis", "Bonjour", true);
        assertThatThrownBy(() -> controller.sendByEmail(10L, req))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("unavailable");

        controller.setContactEmails(contactEmails);
        when(quotes.get(7L, 10L))
            .thenThrow(new ResourceNotFoundException("Quote not found"))
            .thenReturn(quoteDto(10L, QuoteStatus.DRAFT))
            .thenReturn(quoteDto(10L, QuoteStatus.SENT));
        assertThatThrownBy(() -> controller.sendByEmail(10L, req)).isInstanceOf(ResourceNotFoundException.class);

        assertThatThrownBy(() -> controller.sendByEmail(10L, req))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("Send/finalize");

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(99L, null, List.of()));
        when(quotes.list(7L)).thenReturn(List.of(quoteDto(10L, QuoteStatus.SENT)));
        when(quotes.renderPdf(7L, 10L)).thenReturn(new ActivityReportService.PdfFile("D2026-0001.pdf", new byte[] {1, 2}));
        ContactInteractionDto sent = mock(ContactInteractionDto.class);
        when(contactEmails.sendWithAttachment(eq(99L), eq(7L), eq(5L), any(), any())).thenReturn(sent);
        assertThat(controller.sendByEmail(10L, req)).isSameAs(sent);

        assertThat(controller.list(null, null).getBody()).hasSize(1);
        QuoteDtos.Draft draft = mock(QuoteDtos.Draft.class);
        controller.create(draft);
        verify(quotes).create(7L, draft);
        controller.update(10L, draft);
        verify(quotes).update(7L, 10L, draft);
        controller.delete(10L, null);
        verify(quotes).delete(7L, 10L, null);
        controller.send(10L, null);
        verify(quotes).send(7L, 10L, null);
        controller.extend(10L, 15, null);
        verify(quotes).extend(7L, 10L, 15, null);
        QuoteDtos.Decision dec = mock(QuoteDtos.Decision.class);
        controller.decide(10L, dec);
        verify(quotes).decide(7L, 10L, dec);
        when(quotes.invoice(7L, 10L, null)).thenReturn(mock(InvoiceDtos.Invoice.class));
        assertThat(controller.invoice(10L, null)).isNotNull();
        when(quotes.deposit(7L, 10L, null)).thenReturn(mock(InvoiceDtos.Invoice.class));
        assertThat(controller.deposit(10L, null)).isNotNull();
        assertThat(controller.pdf(10L).getBody()).containsExactly(1, 2);
        when(quotes.previewTemplate(7L)).thenReturn(new ActivityReportService.PdfFile("preview.docx", new byte[] {3}));
        assertThat(controller.templatePreview().getBody()).containsExactly(3);
        when(quotes.renderDocx(7L, 10L)).thenReturn(new ActivityReportService.PdfFile("D2026-0001.docx", new byte[] {4}));
        assertThat(controller.docx(10L).getBody()).containsExactly(4);
    }
}
