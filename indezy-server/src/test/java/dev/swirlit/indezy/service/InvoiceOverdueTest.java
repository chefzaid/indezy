package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceCounterRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The invoices past their due date on the dashboard: what is left due, in euros whatever their currency. */
class InvoiceOverdueTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private final InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
    private final InvoiceService invoices = new InvoiceService(invoiceRepository, mock(InvoiceCounterRepository.class),
        mock(ClientRepository.class), mock(ProjectRepository.class), mock(FreelanceRepository.class), mock(ActivityReportService.class),
        mock(InvoicePdfRenderer.class), Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC),
        mock(ExpenseRepository.class));

    private static Invoice invoice(long id, String number, InvoiceCurrency currency, String rate, String price) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setNumber(number);
        invoice.setStatus(InvoiceStatus.ISSUED);
        invoice.setCurrency(currency);
        invoice.setExchangeRate(rate == null ? null : new BigDecimal(rate));
        invoice.setDueDate(TODAY.minusDays(10));
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Acme");
        invoice.setBuyer(buyer);
        invoice.setLines(List.of(new InvoiceLine("Audit", new BigDecimal("1.00"), new BigDecimal(price), BigDecimal.ZERO)));
        return invoice;
    }

    @Test
    void tellsWhatIsLeftDueInEurosWhateverTheCurrency() {
        Invoice dollars = invoice(1L, "F2026-0001", InvoiceCurrency.USD, "0.900000", "1000.00");
        Invoice euros = invoice(2L, "F2026-0002", InvoiceCurrency.EUR, null, "500.00");
        Invoice credit = invoice(3L, "A2026-0001", InvoiceCurrency.EUR, null, "100.00");
        credit.setKind(InvoiceKind.CREDIT_NOTE);
        when(invoiceRepository.findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(7L, InvoiceStatus.ISSUED, TODAY))
            .thenReturn(List.of(dollars, euros, credit));
        // A credit note of 200 $ issued against the 1,000 $ invoice leaves 800 $ due, 720 € at its rate.
        Invoice note = invoice(4L, "A2026-0002", InvoiceCurrency.USD, "0.900000", "200.00");
        note.setCreditedInvoiceId(1L);
        when(invoiceRepository.findByCreditedInvoiceIdInAndNumberIsNotNull(List.of(1L, 2L))).thenReturn(List.of(note));

        List<DashboardStatsDto.OverdueInvoice> overdue = invoices.overdue(7L);

        // The credit note itself is not an invoice owed.
        assertThat(overdue).extracting(DashboardStatsDto.OverdueInvoice::getNumber).containsExactly("F2026-0001", "F2026-0002");
        assertThat(overdue.get(0).getTotal()).isEqualByComparingTo("720.00");
        assertThat(overdue.get(1).getTotal()).isEqualByComparingTo("500.00");
        assertThat(overdue.get(0).getDaysLate()).isEqualTo(10);
        assertThat(overdue.get(0).getClientName()).isEqualTo("Acme");
    }
}
