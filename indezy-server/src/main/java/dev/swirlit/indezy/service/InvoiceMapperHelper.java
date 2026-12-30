package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Draft writing, line normalization, credit-note aggregation, late-fee calculation, and DTO mapping helpers extracted
 * from {@link InvoiceService}.
 */
final class InvoiceMapperHelper {

    /** The year the statutory interest counts in (art. L441-10: an annual rate, applied per day late). */
    private static final int DAYS_PER_YEAR = 365;
    private static final int PERCENT = 100;

    private InvoiceMapperHelper() {
    }

    static void writeDraft(
            Invoice invoice,
            InvoiceDtos.Draft draft,
            ClientRepository clients,
            ProjectRepository projects) {
        if (invoice.isCreditNote() && !invoice.getClientId().equals(draft.clientId())) {
            throw new InvalidStateException("A credit note goes to the client of its invoice");
        }
        Client client = clients.findById(draft.clientId()).filter(found -> found.getFreelance() != null &&
                invoice.getFreelanceId().equals(found.getFreelance().getId()))
            .orElseThrow(() -> new ResourceNotFoundException("Client not found"));
        invoice.setClientId(client.getId());
        if (draft.projectId() != null) {
            Project project = projects.findById(draft.projectId()).filter(found -> found.getFreelance() != null &&
                    invoice.getFreelanceId().equals(found.getFreelance().getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
            invoice.setProjectId(project.getId());
            invoice.setProjectRole(project.getRole());
        } else if (invoice.getActivityReportId() == null) {
            invoice.setProjectId(null);
            invoice.setProjectRole(null);
        }
        if (draft.periodStart() != null && draft.periodEnd() != null && draft.periodEnd().isBefore(draft.periodStart())) {
            throw new IllegalArgumentException("The period ends before it starts");
        }
        invoice.setPeriodStart(draft.periodStart());
        invoice.setPeriodEnd(draft.periodEnd());
        invoice.setLanguage(Objects.requireNonNullElse(draft.language(), DocumentLanguage.FR));
        invoice.setNotes(draft.notes() == null || draft.notes().isBlank() ? null : draft.notes().strip());
        invoice.setLines(lines(draft.lines()));
        if (!invoice.isCreditNote()) {
            InvoiceCurrency currency = Objects.requireNonNullElse(draft.currency(), InvoiceCurrency.EUR);
            invoice.setCurrency(currency);
            invoice.setExchangeRate(currency == InvoiceCurrency.EUR ? null : draft.exchangeRate());
            invoice.setVatTreatment(draft.vatTreatment());
        }
    }

    static List<InvoiceLine> lines(List<InvoiceDtos.Line> lines) {
        if (lines.stream().anyMatch(line -> line.quantity().signum() == 0)) {
            throw new IllegalArgumentException("A line's quantity cannot be zero");
        }
        return lines.stream().map(line -> new InvoiceLine(line.description().strip(),
            line.quantity().setScale(2, RoundingMode.HALF_UP),
            line.unitPrice().setScale(2, RoundingMode.HALF_UP),
            line.vatRate().setScale(2, RoundingMode.HALF_UP),
            line.unitCode() == null || line.unitCode().isBlank() ? null : line.unitCode().strip())).toList();
    }

    static void attachExpenses(ExpenseRepository expenses, Long freelanceId, Invoice saved, List<Long> expenseIds) {
        if (saved.isCreditNote() || expenseIds == null || expenseIds.isEmpty()) {
            return;
        }
        for (Expense expense : expenses.findAllById(expenseIds)) {
            if (freelanceId.equals(expense.getFreelanceId()) && expense.isRebillable() &&
                    (expense.getInvoiceId() == null || saved.getId().equals(expense.getInvoiceId()))) {
                expense.setInvoiceId(saved.getId());
            }
        }
    }

    static Map<Long, BigDecimal> creditedTotals(InvoiceRepository invoices, List<Long> invoiceIds) {
        if (invoiceIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> totals = new HashMap<>();
        for (Invoice note : invoices.findByCreditedInvoiceIdInAndNumberIsNotNull(invoiceIds)) {
            if (note.getCreditedInvoiceId() != null) {
                totals.merge(note.getCreditedInvoiceId(), InvoiceTotals.of(note.getLines()).total(), BigDecimal::add);
            }
        }
        return totals;
    }

    static InvoiceDtos.Invoice toDto(
            Invoice invoice,
            Map<Long, String> names,
            Map<Long, BigDecimal> credited,
            ClientRepository clients,
            Function<Invoice, BigDecimal> creditedTotalLookup,
            LocalDate today) {
        InvoiceTotals totals = InvoiceTotals.of(invoice.getLines());
        InvoiceTotals euros = InvoiceTotals.inEuros(invoice);
        String clientName = invoice.getBuyer() != null && invoice.getBuyer().getName() != null ? invoice.getBuyer().getName() :
            names != null ? names.get(invoice.getClientId()) : clients.findById(invoice.getClientId()).map(Client::getCompanyName).orElse(null);
        BigDecimal creditedAmount = invoice.isCreditNote() || invoice.getStatus() == InvoiceStatus.DRAFT ? BigDecimal.ZERO :
            credited != null ? credited.getOrDefault(invoice.getId(), BigDecimal.ZERO) : creditedTotalLookup.apply(invoice);
        BigDecimal netTotal = totals.total().subtract(creditedAmount).max(BigDecimal.ZERO);
        BigDecimal paidAmount = invoice.isCreditNote() || invoice.getStatus() == InvoiceStatus.DRAFT || invoice.getStatus() == InvoiceStatus.CREDITED ?
            BigDecimal.ZERO : invoice.getStatus() == InvoiceStatus.PAID ? netTotal :
            Objects.requireNonNullElse(invoice.getPaidAmount(), BigDecimal.ZERO);
        BigDecimal remainingAmount = invoice.isCreditNote() || invoice.getStatus() == InvoiceStatus.CREDITED || invoice.getStatus() == InvoiceStatus.PAID ?
            BigDecimal.ZERO : invoice.getStatus() == InvoiceStatus.DRAFT ? totals.total() :
            netTotal.subtract(paidAmount).max(BigDecimal.ZERO);
        boolean overdue = !invoice.isCreditNote() && invoice.getStatus() == InvoiceStatus.ISSUED && invoice.getDueDate() != null &&
            invoice.getDueDate().isBefore(today) && remainingAmount.signum() > 0;
        return new InvoiceDtos.Invoice(invoice.getId(), Objects.requireNonNullElse(invoice.getKind(), InvoiceKind.INVOICE),
            invoice.getNumber(), invoice.getStatus(), overdue, invoice.getCreditedInvoiceId(), invoice.getCreditedNumber(), invoice.getQuoteId(),
            invoice.getQuoteNumber(), invoice.getClientId(), clientName,
            invoice.getProjectId(), invoice.getProjectRole(), invoice.getActivityReportId(), invoice.getIssueDate(), invoice.getDueDate(),
            invoice.getPeriodStart(), invoice.getPeriodEnd(), invoice.getLanguage(), invoice.getNotes(), invoice.getLines().stream()
            .map(line -> new InvoiceDtos.Line(line.getDescription(), line.getQuantity(), line.getUnitPrice(), line.getVatRate(), line.getUnitCode())).toList(),
            totals.excludingVat(), totals.vat(), totals.total(), invoice.getPaidOn(), invoice.getCreatedAt(),
            overdue ? lateFees(invoice, remainingAmount, today) : null, invoice.getCurrency(),
            invoice.getExchangeRate(), euros == null ? null : euros.excludingVat(), euros == null ? null : euros.total(), invoice.getRemindedOn(),
            invoice.getVersion(), creditedAmount, paidAmount, remainingAmount, invoice.getVatTreatment());
    }

    static InvoiceDtos.LateFees lateFees(Invoice invoice, BigDecimal amountDue, LocalDate today) {
        long daysLate = ChronoUnit.DAYS.between(invoice.getDueDate(), today);
        Double rate = invoice.getSeller() == null ? null : invoice.getSeller().getLatePaymentRate();
        BigDecimal interest = rate == null ? null : amountDue.multiply(BigDecimal.valueOf(rate)).multiply(BigDecimal.valueOf(daysLate))
            .divide(BigDecimal.valueOf((long) DAYS_PER_YEAR * PERCENT), 2, RoundingMode.HALF_UP);
        return new InvoiceDtos.LateFees(daysLate, amountDue, rate, interest, InvoiceService.RECOVERY_INDEMNITY);
    }
}
