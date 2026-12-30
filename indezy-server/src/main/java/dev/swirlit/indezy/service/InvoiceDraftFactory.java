package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Draft invoice factory extracted from {@link InvoiceService}: lists invoiceable activity reports and creates draft
 * invoices from activity reports (including rebilled expenses), accepted quotes (balance &amp; deposit), and credit notes.
 */
final class InvoiceDraftFactory {

    private final InvoiceRepository invoices;
    private final ProjectRepository projects;
    private final FreelanceRepository freelances;
    private final ActivityReportService activityReports;
    private final ExpenseRepository expenses;
    private final InvoiceService owner;

    InvoiceDraftFactory(InvoiceRepository invoices, ProjectRepository projects, FreelanceRepository freelances,
                        ActivityReportService activityReports, ExpenseRepository expenses, InvoiceService owner) {
        this.invoices = invoices;
        this.projects = projects;
        this.freelances = freelances;
        this.activityReports = activityReports;
        this.expenses = expenses;
        this.owner = owner;
    }

    List<InvoiceDtos.InvoiceableReport> invoiceableReports(Long freelanceId) {
        Set<Long> invoiced = invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId).stream()
            .filter(invoice -> invoice.getStatus() != InvoiceStatus.CREDITED)
            .map(Invoice::getActivityReportId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<ActivityReportDto> reports = activityReports.findByFreelanceId(freelanceId).stream()
            .filter(report -> invoiceable(report) && !invoiced.contains(report.getId()))
            .toList();
        Set<Long> reportProjectIds = reports.stream().map(ActivityReportDto::getProjectId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Project> missions = reportProjectIds.isEmpty() ? Map.of() :
            projects.findWithCompaniesByIdIn(reportProjectIds)
                .stream().collect(Collectors.toMap(Project::getId, Function.identity()));
        return reports.stream()
            .filter(report -> missions.containsKey(report.getProjectId()))
            .map(report -> {
                Project project = missions.get(report.getProjectId());
                Client billed = billed(project);
                return new InvoiceDtos.InvoiceableReport(report.getId(), project.getId(), project.getRole(),
                    billed == null ? null : billed.getCompanyName(), report.getYear(), report.getMonth(), report.getStatus(),
                    BigDecimal.valueOf(report.getWorkedDays()).setScale(2, RoundingMode.HALF_UP), report.getDailyRate(),
                    report.getAmount() == null ? null : BigDecimal.valueOf(report.getAmount()).setScale(2, RoundingMode.HALF_UP));
            }).toList();
    }

    InvoiceDtos.Invoice fromReport(Long freelanceId, InvoiceDtos.FromReport request) {
        YearMonth month = YearMonth.of(request.year(), request.month());
        ActivityReportDto report = activityReports.getReport(request.projectId(), month);
        if (!invoiceable(report)) {
            throw new InvalidStateException("Only an activity report with days worked, and not rejected, can be invoiced");
        }
        if (owner.activityReportRepository() != null && report.getId() != null) {
            // Serialize concurrent draft-invoice creations for the same activity report.
            owner.activityReportRepository().findByIdForUpdate(report.getId());
        }
        invoices.findFirstByActivityReportIdAndStatusNot(report.getId(), InvoiceStatus.CREDITED).ifPresent(existing -> {
            throw new InvalidStateException("This activity report is already invoiced");
        });
        Project project = projects.findById(request.projectId())
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        if (project.getDailyRate() == null) {
            throw new InvalidStateException("The mission has no daily rate to invoice");
        }
        Client billed = billed(project);
        if (billed == null) {
            throw new InvalidStateException("The mission has no client to invoice");
        }
        DocumentLanguage language = Objects.requireNonNullElse(billed.getActivityReportLanguage(), DocumentLanguage.FR);
        BillingIdentityDto seller = BillingIdentityService.toDto(project.getFreelance());
        BigDecimal vatRate = Boolean.TRUE.equals(seller.vatExempt()) ? BigDecimal.ZERO :
            BigDecimal.valueOf(Objects.requireNonNullElse(seller.vatRate(), 20.0));
        String period = month.getMonth().getDisplayName(TextStyle.FULL, language.locale()) + " " + month.getYear();
        String description = (language == DocumentLanguage.EN ? "Services: " : "Prestation : ") + project.getRole() + " — " + period;

        Invoice invoice = new Invoice();
        invoice.setFreelanceId(freelanceId);
        invoice.setActivityReportId(report.getId());
        invoice.setClientId(billed.getId());
        invoice.setProjectId(project.getId());
        invoice.setProjectRole(project.getRole());
        invoice.setPeriodStart(month.atDay(1));
        invoice.setPeriodEnd(month.atEndOfMonth());
        invoice.setLanguage(language);
        List<InvoiceLine> lines = new ArrayList<>(List.of(new InvoiceLine(description,
            BigDecimal.valueOf(report.getWorkedDays()).setScale(2, RoundingMode.HALF_UP),
            BigDecimal.valueOf(project.getDailyRate()).setScale(2, RoundingMode.HALF_UP),
            vatRate.setScale(2, RoundingMode.HALF_UP), "DAY")));
        List<Expense> rebilled = expenses.findToRebill(project.getId(), month.atDay(1), month.atEndOfMonth());
        rebilled.forEach(expense -> lines.add(rebilling(expense, language, seller.vatExempt(), vatRate)));
        invoice.setLines(lines);
        String poNumber = owner.activePurchaseOrderNumber(invoice, month.atDay(1));
        invoice.setPurchaseOrderNumber(poNumber);
        String notes = seller.invoiceNotes();
        if (poNumber != null && (notes == null || !notes.contains(poNumber))) {
            String poLine = (language == DocumentLanguage.EN ? "Purchase order: " : "Bon de commande : ") + poNumber;
            notes = notes == null || notes.isBlank() ? poLine : poLine + "\n" + notes;
        }
        invoice.setNotes(notes);
        Invoice saved = invoices.save(invoice);
        rebilled.forEach(expense -> expense.setInvoiceId(saved.getId()));
        return owner.toDto(saved);
    }

    static InvoiceLine rebilling(Expense expense, DocumentLanguage language, boolean vatExempt, BigDecimal vatRate) {
        String date = expense.getSpentOn().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(language.locale()));
        String what = expense.getCategory().label(language) + (expense.getLabel() == null ? "" : " (" + expense.getLabel() + ")");
        String description = language == DocumentLanguage.EN ? "Expense rebilled: " + what + ", " + date :
            "Frais refacturés : " + what + " du " + date;
        BigDecimal price = vatExempt ? expense.getAmount() :
            expense.getAmount().subtract(Objects.requireNonNullElse(expense.getVat(), BigDecimal.ZERO));
        return new InvoiceLine(description, BigDecimal.ONE.setScale(2), price.setScale(2, RoundingMode.HALF_UP),
            vatRate.setScale(2, RoundingMode.HALF_UP), "C62");
    }

    InvoiceDtos.Invoice fromQuote(Long freelanceId, Quote quote) {
        List<Invoice> deposits = invoices.findByQuoteId(quote.getId()).stream()
            .filter(invoice -> invoice.isDeposit() && invoice.getStatus() != InvoiceStatus.CREDITED).toList();
        if (deposits.stream().anyMatch(deposit -> deposit.getStatus() == InvoiceStatus.DRAFT)) {
            throw new InvalidStateException("Issue the deposit invoice before invoicing the balance");
        }
        List<InvoiceLine> lines = new ArrayList<>(quote.getLines().stream()
            .map(line -> new InvoiceLine(line.getDescription(), line.getQuantity(), line.getUnitPrice(), line.getVatRate(),
                line.getUnitCode() == null ? "C62" : line.getUnitCode()))
            .toList());
        boolean english = quote.getLanguage() == DocumentLanguage.EN;
        for (Invoice deposit : deposits) {
            String date = deposit.getIssueDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(quote.getLanguage().locale()));
            String description = english ? "Deposit invoiced, No. " + deposit.getNumber() + " of " + date :
                "Acompte facturé N° " + deposit.getNumber() + " du " + date;
            deposit.getLines().forEach(line -> lines.add(new InvoiceLine(description,
                line.getQuantity().negate().setScale(2, RoundingMode.HALF_UP), line.getUnitPrice(),
                line.getVatRate(), "C62")));
        }
        if (InvoiceTotals.of(lines).total().signum() <= 0) {
            throw new InvalidStateException("The deposit already covers the full quote");
        }
        return owner.toDto(invoices.save(billing(freelanceId, quote, InvoiceKind.INVOICE, lines)));
    }

    InvoiceDtos.Invoice depositFromQuote(Long freelanceId, Quote quote) {
        Map<BigDecimal, BigDecimal> byRate = InvoiceTotals.deposit(quote.getLines(), quote.getDepositPercent());
        boolean english = quote.getLanguage() == DocumentLanguage.EN;
        String description = english ? quote.getDepositPercent() + "% deposit on quote No. " + quote.getNumber() :
            "Acompte de " + quote.getDepositPercent() + " % sur le devis N° " + quote.getNumber();
        List<InvoiceLine> lines = byRate.entrySet().stream().map(rate -> new InvoiceLine(byRate.size() == 1 ? description :
                description + (english ? " — VAT " : " — TVA ") + rate.getKey().stripTrailingZeros().toPlainString() + " %",
            BigDecimal.ONE.setScale(2), rate.getValue(), rate.getKey(), "C62")).toList();
        return owner.toDto(invoices.save(billing(freelanceId, quote, InvoiceKind.DEPOSIT, lines)));
    }

    InvoiceDtos.Invoice creditNote(Long freelanceId, Invoice original) {
        if (original.isCreditNote() || original.getStatus() == InvoiceStatus.DRAFT || original.getStatus() == InvoiceStatus.CREDITED) {
            throw new InvalidStateException("Only an issued invoice not cancelled yet can be credited");
        }
        Invoice note = new Invoice();
        note.setFreelanceId(freelanceId);
        note.setKind(InvoiceKind.CREDIT_NOTE);
        note.setCreditedInvoiceId(original.getId());
        note.setCreditedNumber(original.getNumber());
        note.setCreditedIssueDate(original.getIssueDate());
        note.setClientId(original.getClientId());
        note.setProjectId(original.getProjectId());
        note.setProjectRole(original.getProjectRole());
        note.setPeriodStart(original.getPeriodStart());
        note.setPeriodEnd(original.getPeriodEnd());
        note.setLanguage(original.getLanguage());
        // In the currency, rate and VAT treatment of its invoice (so intra-EU credit notes net in DES declarations).
        note.setCurrency(original.getCurrency());
        note.setExchangeRate(original.getExchangeRate());
        note.setVatTreatment(original.getVatTreatment());
        note.setLines(original.getLines());
        return owner.toDto(invoices.save(note));
    }

    private Invoice billing(Long freelanceId, Quote quote, InvoiceKind kind, List<InvoiceLine> lines) {
        Invoice invoice = new Invoice();
        invoice.setFreelanceId(freelanceId);
        invoice.setKind(kind);
        invoice.setQuoteId(quote.getId());
        invoice.setQuoteNumber(quote.getNumber());
        invoice.setClientId(quote.getClientId());
        invoice.setProjectId(quote.getProjectId());
        invoice.setProjectRole(quote.getProjectRole());
        invoice.setLanguage(quote.getLanguage());
        invoice.setCurrency(quote.getCurrency());
        invoice.setLines(lines);
        freelances.findById(freelanceId)
            .map(BillingIdentityService::toDto)
            .map(BillingIdentityDto::invoiceNotes)
            .ifPresent(invoice::setNotes);
        return invoice;
    }

    private static boolean invoiceable(ActivityReportDto report) {
        return report.getId() != null && report.getWorkedDays() > 0 && report.getStatus() != ActivityReportStatus.REJECTED;
    }

    private static Client billed(Project project) {
        return project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
    }
}
