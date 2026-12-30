package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceCounter;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceCounterRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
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
import java.util.stream.Stream;

/**
 * A workspace's invoices (see docs/features.md#invoices): drafts written by hand or made of a month's activity report,
 * issued with the next number of the year and the seller and buyer frozen as they are, then paid. An issued invoice can
 * no longer change or be deleted.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InvoiceService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    /** The year the statutory interest counts in (art. L441-10: an annual rate, applied per day late). */
    private static final int DAYS_PER_YEAR = 365;
    private static final int PERCENT = 100;
    /** The fixed recovery indemnity owed by a professional buyer for each invoice paid late (art. D441-5). */
    static final BigDecimal RECOVERY_INDEMNITY = new BigDecimal("40.00");

    private final InvoiceRepository invoices;
    private final InvoiceCounterRepository counters;
    private final ClientRepository clients;
    private final ProjectRepository projects;
    private final FreelanceRepository freelances;
    private final ActivityReportService activityReports;
    private final InvoicePdfRenderer pdf;
    private final Clock clock;
    private final ExpenseRepository expenses;
    private WebhookPublisher webhooks = WebhookPublisher.NONE;
    private DocumentTemplateService templates;
    private PurchaseOrderRepository purchaseOrders;
    private dev.swirlit.indezy.repository.ProjectMilestoneRepository projectMilestones;
    private dev.swirlit.indezy.repository.DocumentTermsFileRepository termsFiles;
    private dev.swirlit.indezy.repository.ActivityReportRepository activityReportRepository;

    @Autowired(required = false)
    void setActivityReportRepository(dev.swirlit.indezy.repository.ActivityReportRepository repo) {
        this.activityReportRepository = repo;
    }

    /** The Word templates; without them, as in unit tests, Word copies take the built-in layout. */
    @Autowired(required = false)
    void setTemplates(DocumentTemplateService templates) {
        this.templates = templates;
    }

    /** Purchase orders for Factur-X BT-13 (BuyerOrderReferencedDocument). */
    @Autowired(required = false)
    void setPurchaseOrders(PurchaseOrderRepository purchaseOrders) {
        this.purchaseOrders = purchaseOrders;
    }

    /** Terms and conditions PDFs for quote style previews. */
    @Autowired(required = false)
    void setTermsFiles(dev.swirlit.indezy.repository.DocumentTermsFileRepository termsFiles) {
        this.termsFiles = termsFiles;
    }

    /** Project milestones unlinked when a drafted milestone invoice is deleted. */
    @Autowired(required = false)
    void setProjectMilestones(dev.swirlit.indezy.repository.ProjectMilestoneRepository repo) {
        this.projectMilestones = repo;
    }

    /** Tells the workspace's webhooks of the changes; none until Spring sets it (unit tests build the service by hand). */
    @Autowired
    void setWebhooks(WebhookPublisher webhooks) {
        this.webhooks = webhooks;
    }

    @Transactional(readOnly = true)
    public List<InvoiceDtos.Invoice> list(Long freelanceId) {
        List<Invoice> found = invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId);
        // The drafts name their client as it is now: the names read at once, not one invoice at a time.
        Map<Long, String> names = new java.util.HashMap<>();
        clients.findAllById(found.stream().filter(invoice -> invoice.getBuyer() == null || invoice.getBuyer().getName() == null)
            .map(Invoice::getClientId).filter(Objects::nonNull).distinct().toList())
            .forEach(client -> names.put(client.getId(), client.getCompanyName()));
        List<Long> creditableIds = found.stream()
            .filter(invoice -> !invoice.isCreditNote() && invoice.getStatus() != InvoiceStatus.DRAFT)
            .map(Invoice::getId).toList();
        Map<Long, BigDecimal> credited = creditedTotals(creditableIds);
        return found.stream().map(invoice -> toDto(invoice, names, credited)).toList();
    }

    @Transactional(readOnly = true)
    public InvoiceDtos.Invoice get(Long freelanceId, Long id) {
        return toDto(invoice(freelanceId, id));
    }

    /**
     * The workspace's issued invoices past their due date, the oldest due first, for the dashboard and the weekly digest,
     * each with what its issued credit notes leave due.
     */
    @Transactional(readOnly = true)
    public List<DashboardStatsDto.OverdueInvoice> overdue(Long freelanceId) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        List<Invoice> overdue = invoices.findByFreelanceIdAndStatusAndDueDateBeforeOrderByDueDateAsc(freelanceId, InvoiceStatus.ISSUED, today)
            .stream().filter(invoice -> !invoice.isCreditNote()).toList();
        Map<Long, BigDecimal> credited = creditedTotals(overdue.stream().map(Invoice::getId).toList());
        return overdue.stream()
            .map(invoice -> {
                BigDecimal due = InvoiceTotals.of(invoice.getLines()).total()
                    .subtract(credited.getOrDefault(invoice.getId(), BigDecimal.ZERO))
                    .subtract(Objects.requireNonNullElse(invoice.getPaidAmount(), BigDecimal.ZERO))
                    .max(BigDecimal.ZERO);
                return new DashboardStatsDto.OverdueInvoice(invoice.getId(), invoice.getNumber(),
                    invoice.getBuyer() != null ? invoice.getBuyer().getName() : null,
                    inEuros(invoice, due), invoice.getDueDate(),
                    ChronoUnit.DAYS.between(invoice.getDueDate(), today), invoice.getRemindedOn());
            })
            .filter(item -> item.getTotal().signum() > 0)
            .toList();
    }

    /** A draft written by hand, for one of the workspace's clients (and missions, when named). */
    @Transactional
    public InvoiceDtos.Invoice create(Long freelanceId, InvoiceDtos.Draft draft) {
        Invoice invoice = new Invoice();
        invoice.setFreelanceId(freelanceId);
        write(invoice, draft);
        // Only fill default notes when the caller omitted notes (null), not when intentionally cleared ("").
        if (draft.notes() == null) {
            invoice.setNotes(freelances.findById(freelanceId).map(BillingIdentityService::toDto).map(BillingIdentityDto::invoiceNotes).orElse(null));
        }
        Invoice saved = invoices.save(invoice);
        attachExpenses(freelanceId, saved, draft.expenseIds());
        return toDto(saved);
    }

    /**
     * The workspace's activity reports that can become an invoice, latest month first: a month with days worked, not
     * rejected and not invoiced yet, with its mission, whom it bills (the ESN, else the client) and its amount before VAT.
     */
    @Transactional(readOnly = true)
    public List<InvoiceDtos.InvoiceableReport> invoiceableReports(Long freelanceId) {
        Set<Long> invoiced = invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId).stream()
            .filter(invoice -> invoice.getStatus() != InvoiceStatus.CREDITED)
            .map(Invoice::getActivityReportId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<ActivityReportDto> reports = activityReports.findByFreelanceId(freelanceId).stream()
            .filter(report -> invoiceable(report) && !invoiced.contains(report.getId()))
            .toList();
        Map<Long, Project> missions = projects.findAllById(reports.stream().map(ActivityReportDto::getProjectId).collect(Collectors.toSet()))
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

    /**
     * A draft of a month's activity report: the days worked at the mission's daily rate, billed to the ESN when the
     * mission has one, else to the client, in the language of its activity reports, followed by the mission's expenses
     * of the month to rebill, not rebilled yet. Any month with days worked can be invoiced, validated or not (clients
     * often approve in their own tools), except a rejected one. One invoice per report.
     */
    @Transactional
    public InvoiceDtos.Invoice fromReport(Long freelanceId, InvoiceDtos.FromReport request) {
        YearMonth month = YearMonth.of(request.year(), request.month());
        ActivityReportDto report = activityReports.getReport(request.projectId(), month);
        if (!invoiceable(report)) {
            throw new InvalidStateException("Only an activity report with days worked, and not rejected, can be invoiced");
        }
        if (activityReportRepository != null && report.getId() != null) {
            // Serialize concurrent draft-invoice creations for the same activity report.
            activityReportRepository.findByIdForUpdate(report.getId());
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
        String period = month.getMonth().getDisplayName(TextStyle.FULL, language.locale()) + " " +
            month.getYear();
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
        String poNumber = activePurchaseOrderNumber(invoice, month.atDay(1));
        invoice.setPurchaseOrderNumber(poNumber);
        String notes = seller.invoiceNotes();
        if (poNumber != null && (notes == null || !notes.contains(poNumber))) {
            String poLine = (language == DocumentLanguage.EN ? "Purchase order: " : "Bon de commande : ") + poNumber;
            notes = notes == null || notes.isBlank() ? poLine : poLine + "\n" + notes;
        }
        invoice.setNotes(notes);
        Invoice saved = invoices.save(invoice);
        rebilled.forEach(expense -> expense.setInvoiceId(saved.getId()));
        return toDto(saved);
    }

    /**
     * A line rebilling an expense to the client: its amount before VAT, at the invoice's VAT rate, when the seller charges
     * VAT (and recovers the expense's); its whole amount without VAT when exempt, as no VAT was recovered.
     */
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

    /**
     * A draft billing an accepted quote: its client, mission, language and lines, stating the quote's number, less each
     * issued deposit invoice of the quote, line for line (a credited one is not taken off).
     */
    @Transactional
    public InvoiceDtos.Invoice fromQuote(Long freelanceId, Quote quote) {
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
        return toDto(invoices.save(billing(freelanceId, quote, InvoiceKind.INVOICE, lines)));
    }

    /**
     * The deposit invoice of an accepted quote: its share of the quote's amount before VAT, one line per VAT rate the
     * quote's lines have, so the deposit bears their VAT as they do.
     */
    @Transactional
    public InvoiceDtos.Invoice depositFromQuote(Long freelanceId, Quote quote) {
        Map<BigDecimal, BigDecimal> byRate = InvoiceTotals.deposit(quote.getLines(), quote.getDepositPercent());
        boolean english = quote.getLanguage() == DocumentLanguage.EN;
        String description = english ? quote.getDepositPercent() + "% deposit on quote No. " + quote.getNumber() :
            "Acompte de " + quote.getDepositPercent() + " % sur le devis N° " + quote.getNumber();
        List<InvoiceLine> lines = byRate.entrySet().stream().map(rate -> new InvoiceLine(byRate.size() == 1 ? description :
                description + (english ? " — VAT " : " — TVA ") + rate.getKey().stripTrailingZeros().toPlainString() + " %",
            BigDecimal.ONE.setScale(2), rate.getValue(), rate.getKey(), "C62")).toList();
        return toDto(invoices.save(billing(freelanceId, quote, InvoiceKind.DEPOSIT, lines)));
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

    /** A saved month with days worked that was not rejected. */
    private static boolean invoiceable(ActivityReportDto report) {
        return report.getId() != null && report.getWorkedDays() > 0 && report.getStatus() != ActivityReportStatus.REJECTED;
    }

    /** Whom a mission bills: its ESN when it has one, else its client. */
    private static Client billed(Project project) {
        return project.getMiddleman() != null ? project.getMiddleman() : project.getClient();
    }

    /**
     * A draft credit note of an issued invoice: its client, mission, period, language and lines, to reduce for a partial
     * credit. It is issued in the same numbering, and an invoice its issued credit notes cover in full reads as credited.
     */
    @Transactional
    public InvoiceDtos.Invoice creditNote(Long freelanceId, Long invoiceId) {
        Invoice original = invoice(freelanceId, invoiceId);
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
        return toDto(invoices.save(note));
    }

    @Transactional
    public InvoiceDtos.Invoice update(Long freelanceId, Long id, InvoiceDtos.Draft draft) {
        Invoice invoice = draft(freelanceId, id);
        if (draft.version() != null && !draft.version().equals(invoice.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Invoice.class, id);
        }
        Long previousProjectId = invoice.getProjectId();
        write(invoice, draft);
        if (draft.expenseIds() != null || (previousProjectId != null && !Objects.equals(previousProjectId, invoice.getProjectId()))) {
            expenses.release(invoice.getId());
        }
        Invoice saved = invoices.saveAndFlush(invoice);
        attachExpenses(freelanceId, saved, draft.expenseIds());
        return toDto(saved);
    }

    /** Links selected unbilled rebillable expenses from any month/project onto this draft invoice in one batch read. */
    private void attachExpenses(Long freelanceId, Invoice saved, List<Long> expenseIds) {
        if (saved.isCreditNote() || expenseIds == null || expenseIds.isEmpty()) {
            return;
        }
        for (dev.swirlit.indezy.model.Expense expense : expenses.findAllById(expenseIds)) {
            if (freelanceId.equals(expense.getFreelanceId()) && expense.isRebillable() &&
                    (expense.getInvoiceId() == null || saved.getId().equals(expense.getInvoiceId()))) {
                expense.setInvoiceId(saved.getId());
            }
        }
    }

    @Transactional
    public void delete(Long freelanceId, Long id) {
        invoices.delete(draft(freelanceId, id));
        expenses.release(id);
        if (projectMilestones != null) {
            projectMilestones.releaseInvoice(id);
        }
    }

    /**
     * Issues a draft: the next number of the year (the workspace's counter locked meanwhile, so numbers neither skip nor
     * repeat), the issue and due dates, and the seller and buyer frozen as they are now. The year's first invoice issued
     * at the same moment as another (two tabs) creates the year's counter twice: tried once more, it takes the next number.
     */
    @RetriedOnRace
    @Transactional
    public InvoiceDtos.Invoice issue(Long freelanceId, Long id, InvoiceDtos.Issue request) {
        Invoice invoice = draft(freelanceId, id);
        BillingIdentityDto seller = BillingIdentityService.toDto(freelances.findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Workspace not found")));
        if (!Boolean.TRUE.equals(seller.complete())) {
            throw new InvalidStateException("Complete the billing identity before issuing an invoice");
        }
        Client client = clients.findById(invoice.getClientId())
            .orElseThrow(() -> new InvalidStateException("The invoice's client no longer exists"));
        if (client.getAddress() == null || client.getAddress().isBlank()) {
            throw new InvalidStateException("The client needs an address to be invoiced");
        }
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        LocalDate issued = request == null || request.issueDate() == null ? today : request.issueDate();
        if (issued.isAfter(today)) {
            throw new IllegalArgumentException("An invoice cannot be issued at a later date");
        }
        if (Boolean.TRUE.equals(seller.vatExempt()) && invoice.getLines().stream().anyMatch(line -> line.getVatRate().signum() > 0)) {
            throw new InvalidStateException("A VAT-exempt seller cannot issue an invoice with VAT");
        }
        if (invoice.getVatTreatment() == VatTreatment.EU_REVERSE_CHARGE) {
            if (client.getVatNumber() == null || client.getVatNumber().isBlank()) {
                throw new InvalidStateException("An intra-EU reverse-charge invoice requires the buyer's EU VAT number");
            }
            if (invoice.getLines().stream().anyMatch(line -> line.getVatRate().signum() > 0)) {
                throw new InvalidStateException("An intra-EU reverse-charge invoice must have 0% VAT on all lines");
            }
        }
        if (invoice.getVatTreatment() == VatTreatment.NON_EU_EXPORT &&
                invoice.getLines().stream().anyMatch(line -> line.getVatRate().signum() > 0)) {
            throw new InvalidStateException("A non-EU export invoice must have 0% VAT on all lines");
        }
        if (!invoice.isCreditNote() && InvoiceTotals.of(invoice.getLines()).total().signum() < 0) {
            throw new InvalidStateException("An invoice cannot total less than zero: issue a credit note instead");
        }
        if (invoice.getCurrency() != InvoiceCurrency.EUR && invoice.getExchangeRate() == null) {
            throw new InvalidStateException("An invoice in " + invoice.getCurrency() + " needs its rate to the euro at the issue date");
        }
        // Acquire the year counter lock before checking latest issue date so concurrent issues serialize chronologically.
        InvoiceCounter counter = lockCounter(freelanceId, issued.getYear());
        invoices.findLatestIssueDate(freelanceId).filter(issued::isBefore).ifPresent(latest -> {
            throw new InvalidStateException("An invoice cannot be dated before the last one issued, on " + latest);
        });
        Invoice credited = invoice.isCreditNote() ? creditable(freelanceId, invoice) : null;
        counter.setLastNumber(counter.getLastNumber() + 1);
        invoice.setNumber(String.format("%s%d-%04d", seller.invoicePrefix(), issued.getYear(), counter.getLastNumber()));
        invoice.setIssueDate(issued);
        // A credit note is not paid: it has no due date.
        invoice.setDueDate(invoice.isCreditNote() ? null : issued.plusDays(seller.paymentTermDays()));
        invoice.setSeller(seller(seller));
        invoice.setBuyer(buyer(client));
        if (invoice.getPurchaseOrderNumber() == null) {
            invoice.setPurchaseOrderNumber(activePurchaseOrderNumber(invoice, issued));
        }
        invoice.setStatus(InvoiceStatus.ISSUED);
        if (credited != null) {
            BigDecimal originalTotal = InvoiceTotals.of(credited.getLines()).total();
            BigDecimal totalCredited = creditedTotal(credited);
            if (totalCredited.compareTo(originalTotal) >= 0) {
                credited.setStatus(InvoiceStatus.CREDITED);
                expenses.release(credited.getId());
                if (projectMilestones != null) {
                    projectMilestones.releaseInvoice(credited.getId());
                }
            } else if (credited.getStatus() == InvoiceStatus.ISSUED && credited.getPaidAmount() != null &&
                    credited.getPaidAmount().compareTo(originalTotal.subtract(totalCredited).max(BigDecimal.ZERO)) >= 0) {
                credited.setStatus(InvoiceStatus.PAID);
                if (credited.getPaidOn() == null) {
                    credited.setPaidOn(issued);
                }
            }
        }
        log.info("Workspace {} issued invoice {}", freelanceId, invoice.getId());
        webhooks.publish(freelanceId, invoice.isCreditNote() ? WebhookEvent.CREDIT_NOTE_ISSUED : WebhookEvent.INVOICE_ISSUED,
            WebhookPayloads.invoice(invoice));
        if (invoice.isCreditNote()) {
            webhooks.publish(freelanceId, WebhookEvent.INVOICE_ISSUED, WebhookPayloads.invoice(invoice));
        }
        return toDto(invoices.saveAndFlush(invoice));
    }

    /** Records a full or partial payment of an issued invoice, or clears payments when {@code paidOn} is null. */
    @Transactional
    public InvoiceDtos.Invoice pay(Long freelanceId, Long id, InvoiceDtos.Payment payment) {
        Invoice invoice = invoice(freelanceId, id);
        if (invoice.getStatus() == InvoiceStatus.DRAFT) {
            throw new InvalidStateException("A draft cannot be paid: issue it first");
        }
        if (invoice.isCreditNote() || invoice.getStatus() == InvoiceStatus.CREDITED) {
            throw new InvalidStateException("A credit note, or an invoice it cancelled, is not paid");
        }
        LocalDate paidOn = payment == null ? null : payment.paidOn();
        if (paidOn == null) {
            invoice.setPaidOn(null);
            invoice.setPaidAmount(null);
            invoice.setStatus(InvoiceStatus.ISSUED);
            return toDto(invoices.saveAndFlush(invoice));
        }
        if (invoice.getIssueDate() != null && paidOn.isBefore(invoice.getIssueDate())) {
            throw new IllegalArgumentException("The payment date cannot be before the invoice issue date");
        }
        if (paidOn.isAfter(LocalDate.now(clock.withZone(PARIS)))) {
            throw new IllegalArgumentException("The payment date cannot be in the future");
        }
        BigDecimal netTotal = InvoiceTotals.of(invoice.getLines()).total().subtract(creditedTotal(invoice)).max(BigDecimal.ZERO);
        BigDecimal amount = payment.amount();
        if (amount == null) {
            boolean newlyPaid = invoice.getStatus() != InvoiceStatus.PAID;
            invoice.setPaidAmount(netTotal);
            invoice.setPaidOn(paidOn);
            invoice.setStatus(InvoiceStatus.PAID);
            if (newlyPaid) {
                webhooks.publish(freelanceId, WebhookEvent.INVOICE_PAID, WebhookPayloads.invoice(invoice));
                pushInvoice(freelanceId, invoice, true);
            }
            return toDto(invoices.saveAndFlush(invoice));
        }
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Payment amount must be positive");
        }
        BigDecimal alreadyPaid = Objects.requireNonNullElse(invoice.getPaidAmount(), BigDecimal.ZERO);
        BigDecimal nextPaid = alreadyPaid.add(amount.setScale(2, RoundingMode.HALF_UP));
        if (nextPaid.compareTo(netTotal) > 0) {
            throw new IllegalArgumentException("Payment exceeds the remaining amount due: " + netTotal.subtract(alreadyPaid).max(BigDecimal.ZERO));
        }
        boolean newlyPaid = invoice.getStatus() != InvoiceStatus.PAID;
        invoice.setPaidAmount(nextPaid);
        invoice.setPaidOn(paidOn);
        if (nextPaid.compareTo(netTotal) >= 0) {
            invoice.setStatus(InvoiceStatus.PAID);
            if (newlyPaid) {
                webhooks.publish(freelanceId, WebhookEvent.INVOICE_PAID, WebhookPayloads.invoice(invoice));
                pushInvoice(freelanceId, invoice, true);
            }
        } else {
            invoice.setStatus(InvoiceStatus.ISSUED);
        }
        return toDto(invoices.saveAndFlush(invoice));
    }

    /** Finds the active purchase order number for the invoice's mission and period/issue date, for Factur-X BT-13. */
    private String activePurchaseOrderNumber(Invoice invoice, LocalDate onDate) {
        if (purchaseOrders == null || invoice.getProjectId() == null) {
            return null;
        }
        List<PurchaseOrder> orders = purchaseOrders.findByProjectIdOrderByIdAsc(invoice.getProjectId());
        if (orders.isEmpty()) {
            return null;
        }
        LocalDate ref = invoice.getPeriodStart() != null ? invoice.getPeriodStart() : onDate;
        List<PurchaseOrder> roots = orders.stream().filter(order -> !order.isAmendment()).toList();
        for (int i = roots.size() - 1; i >= 0; i--) {
            PurchaseOrder po = roots.get(i);
            boolean afterStart = po.getPeriodStart() == null || !ref.isBefore(po.getPeriodStart());
            LocalDate effectiveEnd = orders.stream()
                .filter(amend -> po.getId().equals(amend.getAmendsId()) && amend.getPeriodEnd() != null)
                .map(PurchaseOrder::getPeriodEnd)
                .max(LocalDate::compareTo)
                .orElse(po.getPeriodEnd());
            boolean beforeEnd = effectiveEnd == null || !ref.isAfter(effectiveEnd);
            if (afterStart && beforeEnd) {
                return po.getNumber();
            }
        }
        return roots.isEmpty() ? orders.get(orders.size() - 1).getNumber() : roots.get(roots.size() - 1).getNumber();
    }

    private dev.swirlit.indezy.push.PushService pushService;
    private dev.swirlit.indezy.repository.UserRepository userRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPushNotifications(dev.swirlit.indezy.push.PushService push, dev.swirlit.indezy.repository.UserRepository userRepo) {
        this.pushService = push;
        this.userRepository = userRepo;
    }

    private void pushInvoice(Long freelanceId, Invoice invoice, boolean paid) {
        var push = this.pushService;
        var userRepo = this.userRepository;
        if (push == null || userRepo == null) {
            return;
        }
        freelances.findById(freelanceId)
            .map(dev.swirlit.indezy.model.Freelance::getEmail)
            .flatMap(userRepo::findByEmail)
            .ifPresent(user -> {
                String number = Objects.toString(invoice.getNumber(), "#" + invoice.getId());
                Map<DocumentLanguage, String[]> texts = paid ?
                    Map.of(
                        DocumentLanguage.FR, new String[]{"Facture payée", "La facture " + number + " est réglée."},
                        DocumentLanguage.EN, new String[]{"Invoice paid", "Invoice " + number + " has been paid."}) :
                    Map.of(
                        DocumentLanguage.FR, new String[]{"Facture en retard", "Relance enregistrée pour la facture " + number + "."},
                        DocumentLanguage.EN, new String[]{"Overdue invoice", "Reminder logged for invoice " + number + "."});
                push.notify(dev.swirlit.indezy.push.PushEvent.INVOICES, List.of(user.getId()), texts, "/invoices");
            });
    }

    /** Records that the client was reminded of an overdue invoice today, from Indezy. */
    @Transactional
    public InvoiceDtos.Invoice reminded(Long freelanceId, Long id) {
        Invoice invoice = invoice(freelanceId, id);
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        if (invoice.isCreditNote() || invoice.getStatus() != InvoiceStatus.ISSUED || invoice.getDueDate() == null || !invoice.getDueDate().isBefore(today)) {
            throw new InvalidStateException("Only an overdue invoice is reminded of");
        }
        invoice.setRemindedOn(today);
        webhooks.publish(freelanceId, WebhookEvent.INVOICE_OVERDUE, WebhookPayloads.invoice(invoice));
        pushInvoice(freelanceId, invoice, false);
        return toDto(invoices.saveAndFlush(invoice));
    }

    private Transactions tx = Transactions.inline();

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    /** The invoice's PDF: as issued, or, for a draft, with the seller and the client as they are now. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile renderPdf(Long freelanceId, Long id) {
        return render(freelanceId, id, false);
    }

    /** The invoice as a Word file, a copy laid out like the PDF: the invoice sent stays the PDF (Factur-X). */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile renderDocx(Long freelanceId, Long id) {
        return render(freelanceId, id, true);
    }

    /**
     * A page (from 1) of the preview, with the count: an invoice in the form's style, or with {@code quote} a quote in the
     * quotes' own colour and layout, its notes, signature box and terms as the form sets them; the latest invoice's
     * client and lines, or a sample's before the first, numbered and dated as if issued today; saved or not.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public dev.swirlit.indezy.pdf.PagePreview stylePreview(Long freelanceId, BillingIdentityDto identity, boolean quote, int page) {
        return stylePreview(freelanceId, identity, quote, page, DocumentLanguage.FR);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public dev.swirlit.indezy.pdf.PagePreview stylePreview(Long freelanceId, BillingIdentityDto identity, boolean quote, int page,
                                                           DocumentLanguage language) {
        DocumentLanguage lang = Objects.requireNonNullElse(language, DocumentLanguage.FR);
        boolean english = lang == DocumentLanguage.EN;
        record PreviewInput(Invoice sample, InvoiceBuyer buyer, byte[] termsPdf) {
        }
        PreviewInput input = tx.read(() -> {
            Invoice sample = new Invoice();
            sample.setStatus(InvoiceStatus.ISSUED);
            sample.setLanguage(lang);
            java.util.Optional<Invoice> latest = invoices.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId);
            InvoiceBuyer buyer = latest.map(invoice -> invoice.getStatus() == InvoiceStatus.DRAFT ? clients.findById(invoice.getClientId())
                .map(InvoiceService::buyer).orElseGet(InvoiceService::sampleBuyer) : invoice.getBuyer()).orElseGet(InvoiceService::sampleBuyer);
            BigDecimal sampleVat = Boolean.TRUE.equals(identity.vatExempt()) ? BigDecimal.ZERO :
                BigDecimal.valueOf(Objects.requireNonNullElse(identity.vatRate(), 20.0));
            sample.setLines(latest.map(invoice -> List.copyOf(invoice.getLines())).filter(lines -> !lines.isEmpty())
                .orElse(List.of(new InvoiceLine(english ? "Consulting (example)" : "Prestation de conseil (exemple)",
                    BigDecimal.valueOf(5), BigDecimal.valueOf(600), sampleVat))));
            LocalDate today = LocalDate.now(clock.withZone(PARIS));
            sample.setNumber(Objects.requireNonNullElse(identity.invoicePrefix(), "F") + today.getYear() + "-0042");
            sample.setIssueDate(today);
            sample.setDueDate(today.plusDays(Objects.requireNonNullElse(identity.paymentTermDays(), 30)));
            byte[] termsPdf = quote && quotePdf != null && identity.quoteTermsFileId() != null && termsFiles != null ?
                termsFiles.findByIdAndFreelanceId(identity.quoteTermsFileId(), freelanceId)
                    .map(dev.swirlit.indezy.model.DocumentTermsFile::getContent).orElse(null) : null;
            return new PreviewInput(sample, buyer, termsPdf);
        });
        Invoice sample = input.sample();
        InvoiceBuyer buyer = input.buyer();
        if (quote && quotePdf != null) {
            Quote sampleQuote = new Quote();
            sampleQuote.setLanguage(lang);
            sampleQuote.setStatus(dev.swirlit.indezy.model.enums.QuoteStatus.SENT);
            sampleQuote.setNumber("D" + sample.getIssueDate().getYear() + "-0042");
            sampleQuote.setIssueDate(sample.getIssueDate());
            sampleQuote.setNotes(identity.quoteNotes());
            sampleQuote.setLines(sample.getLines());
            return dev.swirlit.indezy.pdf.PagePreview.of(quotePdf.render(sampleQuote, quoteSeller(identity), buyer, identity.paymentTermDays(),
                identity.quoteTerms(), input.termsPdf()), page);
        }
        sample.setNotes(identity.invoiceNotes());
        return dev.swirlit.indezy.pdf.PagePreview.of(pdf.render(sample, quote ? quoteSeller(identity) : seller(identity), buyer), page);
    }

    private dev.swirlit.indezy.pdf.QuotePdfRenderer quotePdf;

    /** The quotes' renderer, for a quote's preview; without it, a quote is previewed as an invoice in its style. */
    @Autowired(required = false)
    void setQuotePdf(dev.swirlit.indezy.pdf.QuotePdfRenderer renderer) {
        this.quotePdf = renderer;
    }

    /** The invoices' Word template filled with the latest invoice, or with a sample one before the first. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile previewTemplate(Long freelanceId) {
        record TemplatePreviewInput(byte[] template, Long latestId, InvoiceSeller sampleSeller) {
        }
        TemplatePreviewInput input = tx.read(() -> {
            byte[] template = (templates == null ? java.util.Optional.<byte[]>empty() : templates.content(freelanceId, DocumentTemplateKind.INVOICE))
                .orElseThrow(() -> new ResourceNotFoundException("No Word template for the invoices"));
            java.util.Optional<Invoice> latest = invoices.findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId);
            if (latest.isPresent()) {
                return new TemplatePreviewInput(template, latest.get().getId(), null);
            }
            InvoiceSeller seller = seller(BillingIdentityService.toDto(freelances.findById(freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Workspace not found"))));
            return new TemplatePreviewInput(template, null, seller);
        });
        if (input.latestId() != null) {
            return new ActivityReportService.PdfFile("apercu-modele-facture.docx", render(freelanceId, input.latestId(), true).content());
        }
        Invoice sample = new Invoice();
        sample.setStatus(InvoiceStatus.DRAFT);
        sample.setLanguage(DocumentLanguage.FR);
        sample.setLines(List.of(new InvoiceLine("Prestation de conseil (exemple)", BigDecimal.valueOf(5), BigDecimal.valueOf(600), BigDecimal.valueOf(20))));
        return new ActivityReportService.PdfFile("apercu-modele-facture.docx", pdf.renderDocx(sample, input.sampleSeller(), sampleBuyer(), input.template()));
    }

    /** The client of a sample document. */
    static InvoiceBuyer sampleBuyer() {
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Client exemple");
        buyer.setAddress("1 rue de l'Exemple\n75001 Paris");
        return buyer;
    }

    private ActivityReportService.PdfFile render(Long freelanceId, Long id, boolean word) {
        record RenderData(Invoice invoice, InvoiceSeller seller, InvoiceBuyer buyer, String fileName, byte[] template) {
        }
        RenderData data = tx.read(() -> {
            Invoice invoice = invoice(freelanceId, id);
            boolean draft = invoice.getStatus() == InvoiceStatus.DRAFT;
            InvoiceSeller seller = draft ? seller(BillingIdentityService.toDto(freelances.findById(freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Workspace not found")))) : invoice.getSeller();
            InvoiceBuyer buyer = draft ? clients.findById(invoice.getClientId()).map(InvoiceService::buyer).orElseGet(InvoiceBuyer::new) :
                invoice.getBuyer();
            boolean english = invoice.getLanguage() == DocumentLanguage.EN;
            String name = invoice.isCreditNote() ? (english ? "credit-note" : "avoir") :
                invoice.isDeposit() ? (english ? "deposit-invoice" : "facture-acompte") :
                    (english ? "invoice" : "facture");
            String fileName = name + "-" + (draft ? (invoice.getLanguage() == DocumentLanguage.EN ? "draft-" : "brouillon-") + invoice.getId() :
                invoice.getNumber()) + (word ? ".docx" : ".pdf");
            byte[] template = word && templates != null ? templates.content(freelanceId, DocumentTemplateKind.INVOICE).orElse(null) : null;
            return new RenderData(invoice, seller, buyer, fileName, template);
        });
        return new ActivityReportService.PdfFile(data.fileName(),
            word ? pdf.renderDocx(data.invoice(), data.seller(), data.buyer(), data.template()) :
                pdf.render(data.invoice(), data.seller(), data.buyer()));
    }

    /** The invoice a credit note credits (row-locked to prevent concurrent over-crediting). */
    private Invoice creditable(Long freelanceId, Invoice note) {
        Invoice credited = invoices.lockByIdAndFreelanceId(note.getCreditedInvoiceId(), freelanceId)
            .or(() -> invoices.findByIdAndFreelanceId(note.getCreditedInvoiceId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
        if (credited.getStatus() == InvoiceStatus.CREDITED) {
            throw new InvalidStateException("The invoice is already cancelled by its credit notes");
        }
        BigDecimal noteTotal = InvoiceTotals.of(note.getLines()).total();
        if (noteTotal.signum() <= 0) {
            throw new InvalidStateException("A credit note must credit a positive amount");
        }
        BigDecimal left = InvoiceTotals.of(credited.getLines()).total().subtract(creditedTotal(credited));
        if (noteTotal.compareTo(left) > 0) {
            throw new InvalidStateException("A credit note cannot credit more than what is left of its invoice: " + left);
        }
        return credited;
    }

    /** What the issued credit notes of an invoice credit, in all. */
    private BigDecimal creditedTotal(Invoice credited) {
        return invoices.findByCreditedInvoiceIdAndNumberIsNotNull(credited.getId()).stream()
            .map(note -> InvoiceTotals.of(note.getLines()).total()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private InvoiceCounter lockCounter(Long freelanceId, int year) {
        return counters.findByFreelanceIdAndYear(freelanceId, year).orElseGet(() -> {
            InvoiceCounter created = new InvoiceCounter();
            created.setFreelanceId(freelanceId);
            created.setYear(year);
            return counters.saveAndFlush(created);
        });
    }

    private void write(Invoice invoice, InvoiceDtos.Draft draft) {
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

    /** The lines as written, trimmed and to the cent; a quantity of zero bills nothing and is refused. */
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

    private Invoice invoice(Long freelanceId, Long id) {
        return invoices.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
    }

    private Invoice draft(Long freelanceId, Long id) {
        Invoice invoice = invoice(freelanceId, id);
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw new InvalidStateException("An issued invoice can no longer change");
        }
        return invoice;
    }

    /** The seller as a quote states it: the invoices' style, but the quotes' own accent colour and layout when set. */
    static InvoiceSeller quoteSeller(BillingIdentityDto identity) {
        InvoiceSeller seller = seller(identity);
        if (identity.quoteAccentColor() != null) {
            seller.setAccentColor(identity.quoteAccentColor());
        }
        if (identity.quoteTheme() != null) {
            seller.setTheme(identity.quoteTheme());
        }
        return seller;
    }

    static InvoiceSeller seller(BillingIdentityDto identity) {
        InvoiceSeller seller = new InvoiceSeller();
        seller.setName(identity.legalName());
        seller.setLegalForm(identity.legalForm());
        seller.setSiret(identity.siret());
        seller.setVatNumber(identity.vatNumber());
        seller.setVatExempt(identity.vatExempt());
        seller.setShareCapital(identity.shareCapital());
        seller.setRegistration(identity.registration());
        seller.setAddress(identity.address());
        seller.setIban(identity.iban());
        seller.setBic(identity.bic());
        seller.setLatePaymentRate(identity.latePaymentRate());
        seller.setAccentColor(identity.accentColor());
        seller.setLogoId(identity.logoId());
        seller.setLetterheadId(identity.letterheadId());
        seller.setLetterheadTopMm(identity.letterheadTop());
        seller.setLetterheadBottomMm(identity.letterheadBottom());
        seller.setTheme(identity.theme());
        seller.setBodyBlocks(dev.swirlit.indezy.model.enums.BodyBlock.store(identity.bodyBlocks()));
        seller.setBlockStyles(dev.swirlit.indezy.model.BlockStyle.store(identity.blockStyles()));
        seller.setLogoPlacement(identity.logoPlacement());
        seller.setLogoSize(identity.logoSize());
        seller.setHeader(identity.header());
        seller.setFont(identity.font());
        seller.setFontFileId(identity.fontFileId());
        seller.setFontFamily(identity.fontFamily());
        seller.setFooter(identity.footer());
        seller.setFooterCenter(identity.footerCenter());
        seller.setFooterRight(identity.footerRight());
        seller.setPageHeaderLeft(identity.pageHeaderLeft());
        seller.setPageHeaderRight(identity.pageHeaderRight());
        return seller;
    }

    static InvoiceBuyer buyer(Client client) {
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName(client.getCompanyName());
        String address = client.getAddress() == null ? null : client.getAddress().strip();
        String city = client.getCity() == null ? null : client.getCity().strip();
        boolean cityAlreadyInAddress = address != null && city != null && !city.isBlank() &&
            address.toLowerCase(java.util.Locale.ROOT).contains(city.toLowerCase(java.util.Locale.ROOT));
        buyer.setAddress(Stream.of(address, cityAlreadyInAddress ? null : city).filter(part -> part != null && !part.isBlank())
            .collect(Collectors.joining("\n")));
        buyer.setSiren(client.getSiren());
        buyer.setVatNumber(client.getVatNumber());
        return buyer;
    }

    /** Batch-loads issued credit note totals keyed by credited invoice ID in one query. */
    private Map<Long, BigDecimal> creditedTotals(List<Long> invoiceIds) {
        if (invoiceIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> totals = new java.util.HashMap<>();
        for (Invoice note : invoices.findByCreditedInvoiceIdInAndNumberIsNotNull(invoiceIds)) {
            if (note.getCreditedInvoiceId() != null) {
                totals.merge(note.getCreditedInvoiceId(), InvoiceTotals.of(note.getLines()).total(), BigDecimal::add);
            }
        }
        return totals;
    }

    private InvoiceDtos.Invoice toDto(Invoice invoice) {
        return toDto(invoice, null, null);
    }

    /** The invoice as the pages show it, its client's name and credit note totals taken from maps when read beforehand. */
    private InvoiceDtos.Invoice toDto(Invoice invoice, Map<Long, String> names, Map<Long, BigDecimal> credited) {
        InvoiceTotals totals = InvoiceTotals.of(invoice.getLines());
        InvoiceTotals euros = InvoiceTotals.inEuros(invoice);
        String clientName = invoice.getBuyer() != null && invoice.getBuyer().getName() != null ? invoice.getBuyer().getName() :
            names != null ? names.get(invoice.getClientId()) : clients.findById(invoice.getClientId()).map(Client::getCompanyName).orElse(null);
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        BigDecimal creditedAmount = invoice.isCreditNote() || invoice.getStatus() == InvoiceStatus.DRAFT ? BigDecimal.ZERO :
            credited != null ? credited.getOrDefault(invoice.getId(), BigDecimal.ZERO) : creditedTotal(invoice);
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

    /** Monthly Déclaration Européenne de Services (DES) summary aggregating intra-EU reverse-charge invoices in EUR by buyer VAT. */
    @Transactional(readOnly = true)
    public InvoiceDtos.DesSummary desSummary(Long freelanceId, int year, int month) {
        return InvoiceDesCalculator.summarize(invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId), year, month);
    }

    /** An amount of the invoice's currency in euros, at its rate. */
    private static BigDecimal inEuros(Invoice invoice, BigDecimal amount) {
        return InvoiceDesCalculator.inEuros(invoice, amount);
    }

    /** The interest and indemnity an overdue invoice is owed today, on what is left to pay of it. */
    static InvoiceDtos.LateFees lateFees(Invoice invoice, BigDecimal amountDue, LocalDate today) {
        long daysLate = ChronoUnit.DAYS.between(invoice.getDueDate(), today);
        Double rate = invoice.getSeller() == null ? null : invoice.getSeller().getLatePaymentRate();
        BigDecimal interest = rate == null ? null : amountDue.multiply(BigDecimal.valueOf(rate)).multiply(BigDecimal.valueOf(daysLate))
            .divide(BigDecimal.valueOf(DAYS_PER_YEAR * PERCENT), 2, RoundingMode.HALF_UP);
        return new InvoiceDtos.LateFees(daysLate, amountDue, rate, interest, RECOVERY_INDEMNITY);
    }
}
