package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.pdf.InvoicePdfRenderer;
import dev.swirlit.indezy.pdf.PagePreview;
import dev.swirlit.indezy.pdf.QuotePdfRenderer;
import dev.swirlit.indezy.push.PushService;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceCounterRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectMilestoneRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * A workspace's invoices (see docs/features.md#invoices): drafts written by hand or made of a month's activity report,
 * issued with the next number of the year and the seller and buyer frozen as they are, then paid. An issued invoice can
 * no longer change or be deleted.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InvoiceService {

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
    private ProjectMilestoneRepository projectMilestones;
    private DocumentTermsFileRepository termsFiles;
    private ActivityReportRepository activityReportRepository;
    private PushService pushService;
    private UserRepository userRepository;
    private Transactions tx = Transactions.inline();
    private InvoiceRenderingService rendering;
    private QuotePdfRenderer quotePdf;

    @Autowired(required = false)
    void setActivityReportRepository(ActivityReportRepository repo) {
        this.activityReportRepository = repo;
    }

    ActivityReportRepository activityReportRepository() {
        return this.activityReportRepository;
    }

    InvoiceDraftFactory draftFactory() {
        return new InvoiceDraftFactory(invoices, projects, freelances, activityReports, expenses, this);
    }

    ProjectRepository projectsRepo() {
        return projects;
    }

    private InvoiceIssuanceService issuance() {
        return new InvoiceIssuanceService(this);
    }

    InvoiceRepository invoicesRepo() {
        return invoices;
    }

    InvoiceCounterRepository countersRepo() {
        return counters;
    }

    ClientRepository clientsRepo() {
        return clients;
    }

    FreelanceRepository freelancesRepo() {
        return freelances;
    }

    ExpenseRepository expensesRepo() {
        return expenses;
    }

    PurchaseOrderRepository purchaseOrdersRepo() {
        return purchaseOrders;
    }

    ProjectMilestoneRepository projectMilestonesRepo() {
        return projectMilestones;
    }

    WebhookPublisher webhooksPublisher() {
        return webhooks;
    }

    Clock clock() {
        return clock;
    }

    PushService pushService() {
        return pushService;
    }

    UserRepository userRepo() {
        return userRepository;
    }

    @Autowired(required = false)
    void setTemplates(DocumentTemplateService templates) {
        this.templates = templates;
    }

    @Autowired(required = false)
    void setPurchaseOrders(PurchaseOrderRepository purchaseOrders) {
        this.purchaseOrders = purchaseOrders;
    }

    @Autowired(required = false)
    void setTermsFiles(DocumentTermsFileRepository termsFiles) {
        this.termsFiles = termsFiles;
    }

    @Autowired(required = false)
    void setProjectMilestones(ProjectMilestoneRepository repo) {
        this.projectMilestones = repo;
    }

    @Autowired
    void setWebhooks(WebhookPublisher webhooks) {
        this.webhooks = webhooks;
    }

    @Autowired(required = false)
    void setPushNotifications(PushService push, UserRepository userRepo) {
        this.pushService = push;
        this.userRepository = userRepo;
    }

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    @Autowired(required = false)
    void setRendering(InvoiceRenderingService rendering) {
        this.rendering = rendering;
    }

    @Autowired(required = false)
    void setQuotePdf(QuotePdfRenderer renderer) {
        this.quotePdf = renderer;
    }

    @Transactional(readOnly = true)
    public List<InvoiceDtos.Invoice> list(Long freelanceId) {
        return InvoiceLifecycleHelper.list(this, freelanceId);
    }

    @Transactional(readOnly = true)
    public InvoiceDtos.Invoice get(Long freelanceId, Long id) {
        return toDto(invoice(freelanceId, id));
    }

    @Transactional(readOnly = true)
    public List<DashboardStatsDto.OverdueInvoice> overdue(Long freelanceId) {
        return InvoiceLifecycleHelper.overdue(this, freelanceId);
    }

    @Transactional
    public InvoiceDtos.Invoice create(Long freelanceId, InvoiceDtos.Draft draft) {
        return InvoiceLifecycleHelper.create(this, freelanceId, draft);
    }

    @Transactional(readOnly = true)
    public List<InvoiceDtos.InvoiceableReport> invoiceableReports(Long freelanceId) {
        return draftFactory().invoiceableReports(freelanceId);
    }

    @Transactional
    public InvoiceDtos.Invoice fromReport(Long freelanceId, InvoiceDtos.FromReport request) {
        return draftFactory().fromReport(freelanceId, request);
    }

    static InvoiceLine rebilling(Expense expense, DocumentLanguage language, boolean vatExempt, BigDecimal vatRate) {
        return InvoiceDraftFactory.rebilling(expense, language, vatExempt, vatRate);
    }

    @Transactional
    public InvoiceDtos.Invoice fromQuote(Long freelanceId, Quote quote) {
        return draftFactory().fromQuote(freelanceId, quote);
    }

    @Transactional
    public InvoiceDtos.Invoice depositFromQuote(Long freelanceId, Quote quote) {
        return draftFactory().depositFromQuote(freelanceId, quote);
    }

    @Transactional
    public InvoiceDtos.Invoice creditNote(Long freelanceId, Long invoiceId) {
        return creditNote(freelanceId, invoiceId, null);
    }

    @Transactional
    public InvoiceDtos.Invoice creditNote(Long freelanceId, Long invoiceId, Long version) {
        return InvoiceLifecycleHelper.creditNote(this, freelanceId, invoiceId, version);
    }

    @Transactional
    public InvoiceDtos.Invoice update(Long freelanceId, Long id, InvoiceDtos.Draft draft) {
        return InvoiceLifecycleHelper.update(this, freelanceId, id, draft);
    }

    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        InvoiceLifecycleHelper.delete(this, freelanceId, id, version);
    }

    @RetriedOnRace
    @Transactional
    public InvoiceDtos.Invoice issue(Long freelanceId, Long id, InvoiceDtos.Issue request) {
        return issuance().issue(freelanceId, id, request);
    }

    @Transactional
    public InvoiceDtos.Invoice pay(Long freelanceId, Long id, InvoiceDtos.Payment payment) {
        return issuance().pay(freelanceId, id, payment);
    }

    String activePurchaseOrderNumber(Invoice invoice, LocalDate onDate) {
        return issuance().activePurchaseOrderNumber(invoice, onDate);
    }

    @Transactional
    public InvoiceDtos.Invoice reminded(Long freelanceId, Long id) {
        return issuance().reminded(freelanceId, id);
    }

    @Transactional
    public InvoiceDtos.Invoice reminded(Long freelanceId, Long id, Long version) {
        return issuance().reminded(freelanceId, id, version);
    }

    private InvoiceRenderingService renderer() {
        return InvoiceRenderingAndQueryHelper.resolveRenderer(new InvoiceRenderingAndQueryHelper.RendererConfig(
            rendering, invoices, clients, freelances, pdf, clock, templates, quotePdf, termsFiles, tx));
    }

    /** The invoice's PDF: as issued, or, for a draft, with the seller and the client as they are now. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile renderPdf(Long freelanceId, Long id) {
        return renderer().render(freelanceId, id, false);
    }

    /** The invoice as a Word file, a copy laid out like the PDF: the invoice sent stays the PDF (Factur-X). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile renderDocx(Long freelanceId, Long id) {
        return renderer().render(freelanceId, id, true);
    }

    /** A page (from 1) of the preview in the form's style (invoice or quote). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PagePreview stylePreview(Long freelanceId, BillingIdentityDto identity, boolean quote, int page) {
        return stylePreview(freelanceId, identity, quote, page, DocumentLanguage.FR);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PagePreview stylePreview(Long freelanceId, BillingIdentityDto identity, boolean quote, int page,
                                    DocumentLanguage language) {
        return InvoiceRenderingAndQueryHelper.stylePreview(renderer(), freelanceId, identity, quote, page, language);
    }

    /** The invoices' Word template filled with the latest invoice, or with a sample one before the first. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile previewTemplate(Long freelanceId) {
        return renderer().previewTemplate(freelanceId);
    }

    static InvoiceBuyer sampleBuyer() {
        return InvoiceRenderingService.sampleBuyer();
    }

    BigDecimal creditedTotal(Invoice credited) {
        return InvoiceRenderingAndQueryHelper.creditedTotal(invoices, credited);
    }

    static List<InvoiceLine> lines(List<InvoiceDtos.Line> lines) {
        return InvoiceMapperHelper.lines(lines);
    }

    Invoice invoice(Long freelanceId, Long id) {
        return InvoiceRenderingAndQueryHelper.findOwned(invoices, freelanceId, id);
    }

    Invoice draft(Long freelanceId, Long id) {
        return InvoiceRenderingAndQueryHelper.requireDraft(invoices, freelanceId, id);
    }

    static InvoiceSeller quoteSeller(BillingIdentityDto identity) {
        return InvoiceRenderingService.quoteSeller(identity);
    }

    static InvoiceSeller seller(BillingIdentityDto identity) {
        return InvoiceRenderingService.seller(identity);
    }

    static InvoiceBuyer buyer(Client client) {
        return InvoiceRenderingService.buyer(client);
    }

    InvoiceDtos.Invoice toDto(Invoice invoice) {
        return toDto(invoice, null, null);
    }

    InvoiceDtos.Invoice toDto(Invoice invoice, Map<Long, String> names, Map<Long, BigDecimal> credited) {
        return InvoiceRenderingAndQueryHelper.toDto(invoices, clients, clock, invoice, names, credited);
    }

    /** Monthly Déclaration Européenne de Services (DES) summary aggregating intra-EU reverse-charge invoices in EUR by buyer VAT. */
    @Transactional(readOnly = true)
    public InvoiceDtos.DesSummary desSummary(Long freelanceId, int year, int month) {
        return InvoiceRenderingAndQueryHelper.desSummary(invoices, freelanceId, year, month);
    }

    static InvoiceDtos.LateFees lateFees(Invoice invoice, BigDecimal amountDue, LocalDate today) {
        return InvoiceMapperHelper.lateFees(invoice, amountDue, today);
    }
}
