package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.ExpenseDtos;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.util.BillingText;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Restores the billing identity, invoice, quote, and expense GDPR export sections idempotently for
 * {@link WorkspaceExtendedImportRun}.
 */
final class WorkspaceBillingImportSections {

    private final Long freelanceId;
    private final ImportExtendedWriters extended;
    private final Validator validator;
    private final boolean apply;
    private final Map<Long, Long> clientIds;
    private final Map<Long, Long> projectIds;

    WorkspaceBillingImportSections(Long freelanceId, ImportExtendedWriters extended, Validator validator, boolean apply,
                                   Map<Long, Long> clientIds, Map<Long, Long> projectIds) {
        this.freelanceId = freelanceId;
        this.extended = extended;
        this.validator = validator;
        this.apply = apply;
        this.clientIds = clientIds;
        this.projectIds = projectIds;
    }

    void run(List<WorkspaceImportReport.Section> sections, WorkspaceImportFile file) {
        sections.add(billing(file));
        sections.add(invoices(file.invoices()));
        sections.add(quotes(file.quotes()));
        sections.add(expenses(file.expenses()));
    }

    private WorkspaceImportReport.Section billing(WorkspaceImportFile file) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.BILLING);
        if (!file.hasBillingData()) {
            return section.build();
        }
        BillingIdentityDto incoming = file.billing();
        String label = blank(incoming.legalName()) != null ? incoming.legalName() : "Billing identity";
        BillingIdentityDto existing = extended.getBilling().get(freelanceId);
        if (blank(existing.legalName()) != null || blank(existing.siret()) != null) {
            section.duplicate(label);
            return section.build();
        }
        if (blank(incoming.iban()) != null && !BillingText.isIban(incoming.iban())) {
            section.invalid(label, "Invalid IBAN");
            return section.build();
        }
        String err = violations(incoming);
        if (!err.isEmpty()) {
            section.invalid(label, err);
            return section.build();
        }
        if (apply) {
            extended.getBilling().importIdentity(freelanceId, incoming);
        }
        section.add(label);
        return section.build();
    }

    private WorkspaceImportReport.Section invoices(List<InvoiceDtos.Invoice> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.INVOICES);
        Set<String> existing = new HashSet<>();
        for (InvoiceDtos.Invoice current : extended.getInvoices().list(freelanceId)) {
            if (blank(current.number()) != null) {
                existing.add("num:" + current.number().strip());
            }
            existing.add(invoiceStructKey(String.valueOf(current.clientId()), current.periodStart(), current.periodEnd(), current.lines()));
        }
        for (InvoiceDtos.Invoice inv : items) {
            String label = blank(inv.number()) != null ? inv.number() : Objects.toString(inv.clientName(), "Invoice");
            if (inv.kind() == InvoiceKind.CREDIT_NOTE) {
                section.invalid(label, "Credit notes are linked to issued invoices and cannot be imported standalone");
                continue;
            }
            Long mappedClient = inv.clientId() == null ? null : clientIds.get(inv.clientId());
            if (mappedClient == null) {
                section.invalid(label, "Its client is not in the file");
                continue;
            }
            String structKey = invoiceStructKey(keyId(inv.clientId(), mappedClient), inv.periodStart(), inv.periodEnd(), inv.lines());
            boolean dup = (blank(inv.number()) != null && existing.contains("num:" + inv.number().strip())) || existing.contains(structKey);
            if (dup) {
                section.duplicate(label);
                continue;
            }
            Long mappedProject = inv.projectId() == null ? null : projectIds.get(inv.projectId());
            InvoiceDtos.Draft draft = new InvoiceDtos.Draft(mappedClient, mappedProject, inv.periodStart(), inv.periodEnd(),
                inv.language(), inv.notes(), inv.lines(), inv.currency(), inv.exchangeRate(), null, null, inv.vatTreatment());
            String err = violations(draft);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getInvoices().create(freelanceId, draft);
            }
            if (blank(inv.number()) != null) {
                existing.add("num:" + inv.number().strip());
            }
            existing.add(structKey);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section quotes(List<QuoteDtos.Quote> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.QUOTES);
        Set<String> existing = new HashSet<>();
        for (QuoteDtos.Quote current : extended.getQuotes().list(freelanceId)) {
            if (blank(current.number()) != null) {
                existing.add("num:" + current.number().strip());
            }
            existing.add(quoteStructKey(String.valueOf(current.clientId()), current.validityDays(), current.lines()));
        }
        for (QuoteDtos.Quote quote : items) {
            String label = blank(quote.number()) != null ? quote.number() : Objects.toString(quote.clientName(), "Quote");
            Long mappedClient = quote.clientId() == null ? null : clientIds.get(quote.clientId());
            if (mappedClient == null) {
                section.invalid(label, "Its client is not in the file");
                continue;
            }
            String structKey = quoteStructKey(keyId(quote.clientId(), mappedClient), quote.validityDays(), quote.lines());
            boolean dup = (blank(quote.number()) != null && existing.contains("num:" + quote.number().strip())) || existing.contains(structKey);
            if (dup) {
                section.duplicate(label);
                continue;
            }
            Long mappedProject = quote.projectId() == null ? null : projectIds.get(quote.projectId());
            QuoteDtos.Draft draft = new QuoteDtos.Draft(mappedClient, mappedProject, quote.language(),
                quote.validityDays() > 0 ? quote.validityDays() : null, quote.depositPercent(), quote.notes(),
                quote.lines(), null, quote.currency());
            String err = violations(draft);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getQuotes().create(freelanceId, draft);
            }
            if (blank(quote.number()) != null) {
                existing.add("num:" + quote.number().strip());
            }
            existing.add(structKey);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section expenses(List<ExpenseDtos.Expense> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.EXPENSES);
        Set<String> existing = extended.getExpenses().list(freelanceId, null).stream()
            .map(WorkspaceBillingImportSections::expenseKey).collect(Collectors.toCollection(HashSet::new));
        for (ExpenseDtos.Expense expense : items) {
            String label = blank(expense.label()) != null ? expense.label() :
                (expense.category() + " " + Objects.toString(expense.spentOn(), ""));
            String key = expenseKey(expense);
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            Long rawMappedProject = expense.projectId() == null ? null : projectIds.get(expense.projectId());
            boolean hasProject = rawMappedProject != null;
            Long mappedProject = Objects.equals(rawMappedProject, WorkspaceImportRun.PENDING) ? null : rawMappedProject;
            boolean safeRebillable = Boolean.TRUE.equals(expense.rebillable()) && hasProject;
            ExpenseDtos.Draft draft = new ExpenseDtos.Draft(expense.spentOn(), expense.label(), expense.category(),
                expense.amount(), expense.vat(), expense.vatRate(), mappedProject, expense.notes(), null,
                safeRebillable, expense.distanceKm(), null);
            String err = violations(draft);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getExpenses().importExported(freelanceId, expense, mappedProject);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private static String keyId(Long fileId, Long mappedId) {
        return mappedId == WorkspaceImportRun.PENDING ? "new:" + fileId : String.valueOf(mappedId);
    }

    private static String invoiceStructKey(String clientKey, LocalDate periodStart, LocalDate periodEnd,
                                           List<InvoiceDtos.Line> lines) {
        String lineSig = lines.stream()
            .map(l -> ImportWorkspaceIndex.name(l.description()) + ":" + l.quantity() + ":" + l.unitPrice())
            .collect(Collectors.joining(";"));
        return clientKey + "|" + periodStart + "|" + periodEnd + "|" + lineSig;
    }

    private static String quoteStructKey(String clientKey, int validityDays, List<InvoiceDtos.Line> lines) {
        String lineSig = lines.stream()
            .map(l -> ImportWorkspaceIndex.name(l.description()) + ":" + l.quantity() + ":" + l.unitPrice())
            .collect(Collectors.joining(";"));
        return clientKey + "|" + validityDays + "|" + lineSig;
    }

    private static String expenseKey(ExpenseDtos.Expense expense) {
        return expense.spentOn() + "|" + expense.category() + "|" + expense.amount() + "|" + ImportWorkspaceIndex.name(expense.label());
    }

    private <T> String violations(T item) {
        Set<ConstraintViolation<T>> found = validator.validate(item);
        return found.stream().map(ConstraintViolation::getMessage).sorted().collect(Collectors.joining(", "));
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
