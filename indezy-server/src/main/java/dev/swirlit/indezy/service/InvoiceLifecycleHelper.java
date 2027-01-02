package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * List, overdue, draft CRUD and credit-note lifecycle orchestration extracted from {@link InvoiceService}.
 */
final class InvoiceLifecycleHelper {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private InvoiceLifecycleHelper() {
    }

    static List<InvoiceDtos.Invoice> list(InvoiceService service, Long freelanceId) {
        List<Invoice> found = service.invoicesRepo().findByFreelanceIdOrderByCreatedAtDesc(freelanceId);
        // The drafts name their client as it is now: the names read at once, not one invoice at a time.
        Map<Long, String> names = new HashMap<>();
        service.clientsRepo().findAllById(found.stream()
                .filter(invoice -> invoice.getBuyer() == null || invoice.getBuyer().getName() == null)
                .map(Invoice::getClientId).filter(Objects::nonNull).distinct().toList())
            .forEach(client -> names.put(client.getId(), client.getCompanyName()));
        List<Long> creditableIds = found.stream()
            .filter(invoice -> !invoice.isCreditNote() && invoice.getStatus() != InvoiceStatus.DRAFT)
            .map(Invoice::getId).toList();
        Map<Long, BigDecimal> credited = InvoiceMapperHelper.creditedTotals(service.invoicesRepo(), creditableIds);
        return found.stream().map(invoice -> service.toDto(invoice, names, credited)).toList();
    }

    static List<DashboardStatsDto.OverdueInvoice> overdue(InvoiceService service, Long freelanceId) {
        LocalDate today = LocalDate.now(service.clock().withZone(PARIS));
        List<Invoice> overdue = service.invoicesRepo()
            .findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(freelanceId, InvoiceStatus.ISSUED, today)
            .stream().filter(invoice -> !invoice.isCreditNote()).toList();
        Map<Long, BigDecimal> credited = InvoiceMapperHelper.creditedTotals(
            service.invoicesRepo(), overdue.stream().map(Invoice::getId).toList());
        return overdue.stream()
            .map(invoice -> {
                BigDecimal due = InvoiceTotals.of(invoice.getLines()).total()
                    .subtract(credited.getOrDefault(invoice.getId(), BigDecimal.ZERO))
                    .subtract(Objects.requireNonNullElse(invoice.getPaidAmount(), BigDecimal.ZERO))
                    .max(BigDecimal.ZERO);
                return new DashboardStatsDto.OverdueInvoice(invoice.getId(), invoice.getNumber(),
                    invoice.getBuyer() != null ? invoice.getBuyer().getName() : null,
                    InvoiceDesCalculator.inEuros(invoice, due), invoice.getDueDate(),
                    ChronoUnit.DAYS.between(invoice.getDueDate(), today), invoice.getRemindedOn());
            })
            .filter(item -> item.getTotal().signum() > 0)
            .toList();
    }

    static InvoiceDtos.Invoice create(InvoiceService service, Long freelanceId, InvoiceDtos.Draft draft) {
        Invoice invoice = new Invoice();
        invoice.setFreelanceId(freelanceId);
        InvoiceMapperHelper.writeDraft(invoice, draft, service.clientsRepo(), service.projectsRepo());
        // Only fill default notes when the caller omitted notes (null), not when intentionally cleared ("").
        if (draft.notes() == null) {
            invoice.setNotes(service.freelancesRepo().findById(freelanceId)
                .map(BillingIdentityService::toDto)
                .map(BillingIdentityDto::invoiceNotes)
                .orElse(null));
        }
        Invoice saved = service.invoicesRepo().save(invoice);
        InvoiceMapperHelper.attachExpenses(service.expensesRepo(), freelanceId, saved, draft.expenseIds());
        return service.toDto(saved);
    }

    static InvoiceDtos.Invoice creditNote(InvoiceService service, Long freelanceId, Long invoiceId, Long version) {
        Invoice original = service.invoicesRepo().lockByIdAndFreelanceId(invoiceId, freelanceId)
            .or(() -> service.invoicesRepo().findByIdAndFreelanceId(invoiceId, freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
        OptimisticLocks.check(Invoice.class, invoiceId, version, original.getVersion());
        return service.draftFactory().creditNote(freelanceId, original);
    }

    static InvoiceDtos.Invoice update(InvoiceService service, Long freelanceId, Long id, InvoiceDtos.Draft draft) {
        Invoice invoice = service.draft(freelanceId, id);
        if (draft.version() != null && !draft.version().equals(invoice.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Invoice.class, id);
        }
        Long previousProjectId = invoice.getProjectId();
        InvoiceMapperHelper.writeDraft(invoice, draft, service.clientsRepo(), service.projectsRepo());
        if (draft.expenseIds() != null || (previousProjectId != null && !Objects.equals(previousProjectId, invoice.getProjectId()))) {
            service.expensesRepo().release(invoice.getId());
        }
        Invoice saved = service.invoicesRepo().saveAndFlush(invoice);
        InvoiceMapperHelper.attachExpenses(service.expensesRepo(), freelanceId, saved, draft.expenseIds());
        return service.toDto(saved);
    }

    static void delete(InvoiceService service, Long freelanceId, Long id, Long version) {
        Invoice invoice = service.draft(freelanceId, id);
        OptimisticLocks.check(invoice, version);
        service.invoicesRepo().delete(invoice);
        service.expensesRepo().release(id);
        if (service.projectMilestonesRepo() != null) {
            service.projectMilestonesRepo().releaseInvoice(id);
        }
    }
}
