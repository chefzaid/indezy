package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.MissionPortalDtos.CraDecisionRequest;
import dev.swirlit.indezy.dto.MissionPortalDtos.CreateRequest;
import dev.swirlit.indezy.dto.MissionPortalDtos.CreatedLink;
import dev.swirlit.indezy.dto.MissionPortalDtos.LinkDto;
import dev.swirlit.indezy.dto.MissionPortalDtos.PatchRequest;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalComplianceDoc;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalCra;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalInvoice;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalPurchaseOrder;
import dev.swirlit.indezy.dto.MissionPortalDtos.PublicPortal;
import dev.swirlit.indezy.dto.MissionPortalDtos.SellerBrand;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.MissionPortalLink;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Manages passwordless per-mission magic links uniting CRAs, issued Factur-X invoices, Purchase Order balances,
 * live non-expired compliance documents, and testimonial access without exposing private notes or margins.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MissionPortalService {

    static final int MAX_ACTIVE_PER_PROJECT = 10;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final MissionPortalLinkRepository links;
    private final ProjectRepository projects;
    private final FreelanceRepository freelances;
    private final ActivityReportRepository reports;
    private final InvoiceRepository invoices;
    private final ComplianceDocumentRepository complianceDocs;
    private final PurchaseOrderService purchaseOrders;
    private final ActivityReportService activityReportService;
    private final InvoiceService invoiceService;
    private final Clock clock;
    private UserRepository users;
    private ResendMailer mailer;
    private MailProperties mailProperties;
    private WebhookService webhooks;
    private ActivityReportEmails activityReportEmails;
    private Transactions tx = Transactions.inline();

    @Autowired(required = false)
    void setMailProperties(MailProperties props) {
        this.mailProperties = props;
    }

    @Autowired(required = false)
    void setUsers(UserRepository userRepo) {
        this.users = userRepo;
    }

    @Autowired(required = false)
    void setMailer(ResendMailer mailSender) {
        this.mailer = mailSender;
    }

    @Autowired(required = false)
    void setDecisionHooks(WebhookService webhookService, ActivityReportEmails reportEmails, Transactions transactions) {
        this.webhooks = webhookService;
        this.activityReportEmails = reportEmails;
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    @Transactional(readOnly = true)
    public List<LinkDto> list(Long freelanceId, Long projectId) {
        requireProject(freelanceId, projectId);
        return links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(projectId, freelanceId).stream()
            .map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public List<LinkDto> export(Long freelanceId) {
        return links.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream()
            .map(this::toDto).toList();
    }

    @Transactional
    public CreatedLink create(Long freelanceId, Long projectId, CreateRequest request) {
        Project project = requireProject(freelanceId, projectId);
        long activeCount = links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(projectId, freelanceId).stream()
            .filter(this::isActive).count();
        if (activeCount >= MAX_ACTIVE_PER_PROJECT) {
            throw new InvalidStateException("Up to " + MAX_ACTIVE_PER_PROJECT + " active portal links per mission");
        }
        String rawToken = Tokens.random();
        MissionPortalLink entity = new MissionPortalLink();
        entity.setProjectId(project.getId());
        entity.setFreelanceId(freelanceId);
        entity.setTokenHash(Tokens.sha256Hex(rawToken));
        entity.setLabel(request.label().strip());
        entity.setRecipientEmail(blankToNull(request.recipientEmail()));
        entity.setExpiresAt(request.expiresAt());
        entity.setShowCras(!Boolean.FALSE.equals(request.showCras()));
        // Default invoices OFF when the mission has an ESN middleman unless explicitly requested
        boolean defaultInvoices = project.getMiddleman() == null;
        entity.setShowInvoices(request.showInvoices() == null ? defaultInvoices : request.showInvoices());
        entity.setShowCompliancePack(!Boolean.FALSE.equals(request.showCompliancePack()));
        entity.setShowPurchaseOrders(!Boolean.FALSE.equals(request.showPurchaseOrders()));
        entity.setAllowTestimonial(!Boolean.FALSE.equals(request.allowTestimonial()));
        MissionPortalLink saved = links.save(entity);

        if (Boolean.TRUE.equals(request.sendEmail()) && saved.getRecipientEmail() != null && mailer != null) {
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            sendPortalEmail(project, saved, rawToken);
                        }
                    });
            } else {
                sendPortalEmail(project, saved, rawToken);
            }
        }
        return new CreatedLink(toDto(saved), rawToken);
    }

    @Transactional
    public LinkDto patch(Long freelanceId, Long projectId, Long id, PatchRequest request) {
        MissionPortalLink entity = links.findByIdAndProjectIdAndFreelanceId(id, projectId, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Mission portal link not found"));
        OptimisticLocks.check(MissionPortalLink.class, id, request.version(), entity.getVersion());
        if (request.label() != null && !request.label().isBlank()) {
            entity.setLabel(request.label().strip());
        }
        if (request.recipientEmail() != null) {
            entity.setRecipientEmail(blankToNull(request.recipientEmail()));
        }
        if (Boolean.TRUE.equals(request.clearExpiry())) {
            entity.setExpiresAt(null);
        } else if (request.expiresAt() != null) {
            entity.setExpiresAt(request.expiresAt());
        }
        if (request.showCras() != null) {
            entity.setShowCras(request.showCras());
        }
        if (request.showInvoices() != null) {
            entity.setShowInvoices(request.showInvoices());
        }
        if (request.showCompliancePack() != null) {
            entity.setShowCompliancePack(request.showCompliancePack());
        }
        if (request.showPurchaseOrders() != null) {
            entity.setShowPurchaseOrders(request.showPurchaseOrders());
        }
        if (request.allowTestimonial() != null) {
            entity.setAllowTestimonial(request.allowTestimonial());
        }
        return toDto(links.saveAndFlush(entity));
    }

    @Transactional
    public CreatedLink rotate(Long freelanceId, Long projectId, Long id) {
        return rotate(freelanceId, projectId, id, null);
    }

    @Transactional
    public CreatedLink rotate(Long freelanceId, Long projectId, Long id, Long version) {
        MissionPortalLink entity = links.findByIdAndProjectIdAndFreelanceId(id, projectId, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Mission portal link not found"));
        OptimisticLocks.check(MissionPortalLink.class, entity.getId(), version, entity.getVersion());
        if (entity.getRevokedAt() != null) {
            long activeCount = links.findByProjectIdAndFreelanceIdOrderByCreatedAtDescIdDesc(projectId, freelanceId).stream()
                .filter(this::isActive).count();
            if (activeCount >= MAX_ACTIVE_PER_PROJECT) {
                throw new InvalidStateException("Up to " + MAX_ACTIVE_PER_PROJECT + " active portal links per mission");
            }
        }
        String rawToken = Tokens.random();
        entity.setTokenHash(Tokens.sha256Hex(rawToken));
        entity.setRevokedAt(null);
        return new CreatedLink(toDto(links.saveAndFlush(entity)), rawToken);
    }

    @Transactional
    public void revoke(Long freelanceId, Long projectId, Long id) {
        revoke(freelanceId, projectId, id, null);
    }

    @Transactional
    public void revoke(Long freelanceId, Long projectId, Long id, Long version) {
        MissionPortalLink entity = links.findByIdAndProjectIdAndFreelanceId(id, projectId, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Mission portal link not found"));
        OptimisticLocks.check(MissionPortalLink.class, entity.getId(), version, entity.getVersion());
        if (entity.getRevokedAt() == null) {
            entity.setRevokedAt(clock.instant());
            links.saveAndFlush(entity);
        }
    }

    /** Public portal payload for a valid, non-revoked, non-expired link whose owner account is active. */
    @Transactional
    public PublicPortal open(String token) {
        MissionPortalLink link = requireValidToken(token);
        links.recordOpen(link.getId(), clock.instant());

        Project project = projects.findById(link.getProjectId())
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), link.getFreelanceId()))
            .orElseThrow(() -> new ResourceNotFoundException("Link invalid or expired"));
        Freelance freelance = freelances.findById(link.getFreelanceId())
            .orElseThrow(() -> new ResourceNotFoundException("Link invalid or expired"));
        LocalDate today = LocalDate.now(clock.withZone(PARIS));

        SellerBrand seller = sellerBrand(freelance);
        List<PortalCra> cras = link.isShowCras() ? loadCras(project.getId()) : List.of();
        List<PortalInvoice> invs = link.isShowInvoices() ? loadInvoices(project.getId()) : List.of();
        List<PortalPurchaseOrder> pos = link.isShowPurchaseOrders() ? loadPurchaseOrders(link.getFreelanceId(), project.getId()) : List.of();
        List<PortalComplianceDoc> docs = link.isShowCompliancePack() ? loadLiveComplianceDocs(link.getFreelanceId(), today) : List.of();

        return new PublicPortal(
            link.getLabel(),
            seller,
            project.getRole(),
            project.getClient() != null ? project.getClient().getCompanyName() : null,
            project.getStartDate(),
            project.lastDay(),
            link.isShowCras(),
            link.isShowInvoices(),
            link.isShowCompliancePack(),
            link.isShowPurchaseOrders(),
            link.isAllowTestimonial(),
            cras,
            invs,
            pos,
            docs
        );
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile craPdf(String token, Long reportId) {
        record CraKey(Long projectId, YearMonth period) {
        }
        CraKey key = tx.read(() -> {
            MissionPortalLink link = requireValidToken(token);
            if (!link.isShowCras()) {
                throw new ResourceNotFoundException("Not available");
            }
            ActivityReport report = reports.findById(reportId)
                .filter(r -> r.getProject() != null && Objects.equals(r.getProject().getId(), link.getProjectId()) &&
                    r.getStatus() != ActivityReportStatus.DRAFT)
                .orElseThrow(() -> new ResourceNotFoundException("Activity report not found"));
            return new CraKey(link.getProjectId(), YearMonth.of(report.getReportYear(), report.getReportMonth()));
        });
        return activityReportService.renderPdf(key.projectId(), key.period());
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PortalCra decideCra(String token, Long reportId, CraDecisionRequest decision) {
        String comment = blankToNull(decision.comment());
        PortalCra result = tx.write(() -> {
            MissionPortalLink link = requireValidToken(token);
            if (!link.isShowCras()) {
                throw new ResourceNotFoundException("Not available");
            }
            ActivityReport report = reports.findById(reportId)
                .filter(r -> r.getProject() != null && Objects.equals(r.getProject().getId(), link.getProjectId()) &&
                    r.getStatus() != ActivityReportStatus.DRAFT)
                .orElseThrow(() -> new ResourceNotFoundException("Activity report not found"));
            if (report.getStatus() != ActivityReportStatus.SUBMITTED) {
                throw new InvalidStateException("Only submitted activity reports can be decided");
            }
            if (!decision.approved() && comment == null) {
                throw new IllegalArgumentException(dev.swirlit.indezy.constants.ErrorMessages.ACTIVITY_REPORT_REJECTION_REASON_REQUIRED);
            }
            report.setStatus(decision.approved() ? ActivityReportStatus.VALIDATED : ActivityReportStatus.REJECTED);
            report.setValidatorName(decision.validatorName().strip());
            report.setDecisionComment(comment);
            report.setDecidedAt(clock.instant());
            ActivityReport saved = reports.saveAndFlush(report);
            if (webhooks != null) {
                webhooks.publish(link.getFreelanceId(),
                    decision.approved() ? dev.swirlit.indezy.model.enums.WebhookEvent.ACTIVITY_REPORT_APPROVED :
                        dev.swirlit.indezy.model.enums.WebhookEvent.ACTIVITY_REPORT_REJECTED,
                    WebhookPayloads.report(saved));
            }
            return toPortalCra(saved);
        });
        if (activityReportEmails != null) {
            activityReportEmails.sendDecisionByReportId(reportId);
        }
        return result;
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile invoicePdf(String token, Long invoiceId) {
        record InvoiceKey(Long freelanceId, Long invoiceId) {
        }
        InvoiceKey key = tx.read(() -> {
            MissionPortalLink link = requireValidToken(token);
            if (!link.isShowInvoices()) {
                throw new ResourceNotFoundException("Not available");
            }
            Invoice inv = invoices.findByIdAndFreelanceId(invoiceId, link.getFreelanceId())
                .filter(i -> Objects.equals(i.getProjectId(), link.getProjectId()) && i.getStatus() != InvoiceStatus.DRAFT)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
            return new InvoiceKey(link.getFreelanceId(), inv.getId());
        });
        return invoiceService.renderPdf(key.freelanceId(), key.invoiceId());
    }

    @Transactional(readOnly = true)
    public ComplianceDocumentService.StoredFile complianceDoc(String token, Long docId) {
        MissionPortalLink link = requireValidToken(token);
        if (!link.isShowCompliancePack()) {
            throw new ResourceNotFoundException("Not available");
        }
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        return complianceDocs.findByIdAndFreelanceId(docId, link.getFreelanceId())
            .filter(d -> d.getExpiresOn() == null || !d.getExpiresOn().isBefore(today))
            .map(ComplianceDocumentService.StoredFile::of)
            .orElseThrow(() -> new ResourceNotFoundException("Document not found"));
    }

    private List<PortalCra> loadCras(Long projectId) {
        return reports.findByProjectIdOrderByReportYearDescReportMonthDesc(projectId).stream()
            .filter(r -> r.getStatus() != ActivityReportStatus.DRAFT)
            .map(MissionPortalService::toPortalCra)
            .toList();
    }

    private static PortalCra toPortalCra(ActivityReport r) {
        BigDecimal worked = BigDecimal.valueOf(ActivityDay.workedDays(r.getDays())).setScale(2, RoundingMode.HALF_UP);
        return new PortalCra(r.getId(), r.getReportYear(), r.getReportMonth(), r.getStatus(),
            worked, r.getValidatorName(), r.getDecidedAt(), r.getDecisionComment());
    }

    private List<PortalInvoice> loadInvoices(Long projectId) {
        return invoices.findByProjectId(projectId).stream()
            .filter(i -> i.getStatus() != InvoiceStatus.DRAFT && i.getNumber() != null)
            .map(i -> new PortalInvoice(i.getId(), i.getNumber(), i.getStatus(), i.getIssueDate(), i.getDueDate(),
                totalTtc(i), i.getCurrency()))
            .toList();
    }

    private List<PortalPurchaseOrder> loadPurchaseOrders(Long freelanceId, Long projectId) {
        return purchaseOrders.list(freelanceId, projectId).stream()
            .map((PurchaseOrderDtos.Order o) -> new PortalPurchaseOrder(
                o.id(), o.number(), o.periodStart(),
                o.usage() != null && o.usage().periodEnd() != null ? o.usage().periodEnd() : o.periodEnd(),
                o.usage() != null ? o.usage().dayCeiling() : o.dayCeiling(),
                o.usage() != null ? o.usage().workedDays() : BigDecimal.ZERO,
                o.usage() != null ? o.usage().amountCeiling() : o.amountCeiling(),
                o.usage() != null ? o.usage().amount() : BigDecimal.ZERO,
                o.usage() != null ? o.usage().level() : PurchaseOrderDtos.Level.OK
            ))
            .toList();
    }

    private List<PortalComplianceDoc> loadLiveComplianceDocs(Long freelanceId, LocalDate today) {
        return complianceDocs.findSummaries(freelanceId).stream()
            .filter(d -> d.getExpiresOn() == null || !d.getExpiresOn().isBefore(today))
            .map(d -> new PortalComplianceDoc(d.getId(), d.getType(), d.getLabel(), d.getFileName(),
                d.getIssuedOn(), d.getExpiresOn(), d.getSizeBytes()))
            .toList();
    }

    private MissionPortalLink requireValidToken(String token) {
        if (token == null || token.isBlank()) {
            throw new ResourceNotFoundException("Link invalid or expired");
        }
        return links.findByTokenHash(Tokens.sha256Hex(token.strip()))
            .filter(this::isActive)
            .filter(link -> ownerActive(link.getFreelanceId()))
            .orElseThrow(() -> new ResourceNotFoundException("Link invalid or expired"));
    }

    private boolean isActive(MissionPortalLink link) {
        return link.getRevokedAt() == null && (link.getExpiresAt() == null || link.getExpiresAt().isAfter(clock.instant()));
    }

    private boolean ownerActive(Long freelanceId) {
        UserRepository repo = this.users;
        if (repo == null) {
            return true;
        }
        return freelances.findById(freelanceId)
            .flatMap(f -> repo.findByEmail(f.getEmail()))
            .map(User::isActive)
            .orElse(false);
    }

    private Project requireProject(Long freelanceId, Long projectId) {
        return projects.findById(projectId)
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
    }

    private void sendPortalEmail(Project project, MissionPortalLink link, String rawToken) {
        ResendMailer sender = this.mailer;
        if (sender == null || !sender.configured()) {
            return;
        }
        try {
            String configuredUrl = mailProperties != null ? mailProperties.appUrl().strip() : "";
            String base = configuredUrl.isBlank() ? "https://indezy.swirlit.dev" : configuredUrl;
            String url = base + "/mission-portal/" + rawToken;
            String subject = "Portail mission — " + project.getRole();
            String body = "Bonjour,\n\nVous pouvez consulter les documents de la mission \"" + project.getRole() +
                "\" via ce lien sécurisé :\n" + url + "\n\nBien cordialement.";
            String safeRole = HtmlUtils.htmlEscape(project.getRole() != null ? project.getRole() : "");
            String safeUrl = HtmlUtils.htmlEscape(url);
            String html = "<p>Bonjour,</p><p>Vous pouvez consulter les documents de la mission <strong>" +
                safeRole + "</strong> via ce lien sécurisé :</p><p><a href=\"" + safeUrl + "\">" + safeUrl + "</a></p>";
            sender.send(new Email(link.getRecipientEmail(), subject, html, body, java.util.Map.of(), "mission-portal-" + link.getId()));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted emailing mission portal link {}: {}", link.getId(), ex.getMessage());
        } catch (RuntimeException ex) {
            log.warn("Failed to email mission portal link {}: {}", link.getId(), ex.getMessage());
        }
    }

    private LinkDto toDto(MissionPortalLink l) {
        return new LinkDto(l.getId(), l.getProjectId(), l.getLabel(), l.getRecipientEmail(), l.getExpiresAt(),
            l.getRevokedAt(), isActive(l), l.isShowCras(), l.isShowInvoices(), l.isShowCompliancePack(),
            l.isShowPurchaseOrders(), l.isAllowTestimonial(), l.getOpenCount(), l.getLastOpenedAt(),
            l.getCreatedAt(), l.getVersion());
    }

    private static SellerBrand sellerBrand(Freelance f) {
        BillingIdentity b = f.getBilling();
        String name = b != null && b.getLegalName() != null && !b.getLegalName().isBlank() ?
            b.getLegalName() :
            Stream.of(f.getFirstName(), f.getLastName()).filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" "));
        return new SellerBrand(name, b != null ? b.getAccentColor() : null, b != null ? b.getSiret() : null, f.getEmail());
    }

    private static BigDecimal totalTtc(Invoice inv) {
        BigDecimal sum = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (InvoiceLine line : inv.getLines()) {
            BigDecimal q = line.getQuantity() == null ? BigDecimal.ONE : line.getQuantity();
            BigDecimal p = line.getUnitPrice() == null ? BigDecimal.ZERO : line.getUnitPrice();
            BigDecimal r = line.getVatRate() == null ? BigDecimal.ZERO : line.getVatRate();
            BigDecimal ht = q.multiply(p).setScale(2, RoundingMode.HALF_UP);
            BigDecimal vat = ht.multiply(r).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            sum = sum.add(ht).add(vat);
        }
        return inv.isCreditNote() ? sum.negate() : sum;
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.strip();
    }
}
