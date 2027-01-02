package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.MissionPortalDtos.CraDecisionRequest;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalComplianceDoc;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalCra;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalInvoice;
import dev.swirlit.indezy.dto.MissionPortalDtos.PortalPurchaseOrder;
import dev.swirlit.indezy.dto.MissionPortalDtos.PublicPortal;
import dev.swirlit.indezy.dto.MissionPortalDtos.SellerBrand;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.MissionPortalLink;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.ProjectRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Handles public token reads, CRA approvals/rejections, and PDF/compliance document serving for
 * {@link MissionPortalService}.
 */
final class MissionPortalPublicHelper {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    record Deps(MissionPortalLinkRepository links, ProjectRepository projects, FreelanceRepository freelances,
                ActivityReportRepository reports, InvoiceRepository invoices, ComplianceDocumentRepository complianceDocs,
                PurchaseOrderService purchaseOrders, ActivityReportService activityReportService,
                InvoiceService invoiceService, Clock clock, WebhookService webhooks,
                ActivityReportEmails activityReportEmails, Transactions tx) {
    }

    private final Deps deps;
    private final Function<String, MissionPortalLink> tokenValidator;

    MissionPortalPublicHelper(Deps deps, Function<String, MissionPortalLink> tokenValidator) {
        this.deps = deps;
        this.tokenValidator = tokenValidator;
    }

    PublicPortal open(String token) {
        MissionPortalLink link = tokenValidator.apply(token);
        deps.links().recordOpen(link.getId(), deps.clock().instant());

        Project project = deps.projects().findById(link.getProjectId())
            .filter(p -> p.getFreelance() != null && Objects.equals(p.getFreelance().getId(), link.getFreelanceId()))
            .orElseThrow(() -> new ResourceNotFoundException("Link invalid or expired"));
        Freelance freelance = deps.freelances().findById(link.getFreelanceId())
            .orElseThrow(() -> new ResourceNotFoundException("Link invalid or expired"));
        LocalDate today = LocalDate.now(deps.clock().withZone(PARIS));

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

    ActivityReportService.PdfFile craPdf(String token, Long reportId) {
        record CraKey(Long projectId, YearMonth period) {
        }
        CraKey key = deps.tx().read(() -> {
            MissionPortalLink link = tokenValidator.apply(token);
            if (!link.isShowCras()) {
                throw new ResourceNotFoundException("Not available");
            }
            ActivityReport report = deps.reports().findById(reportId)
                .filter(r -> r.getProject() != null && Objects.equals(r.getProject().getId(), link.getProjectId()) &&
                    r.getStatus() != ActivityReportStatus.DRAFT)
                .orElseThrow(() -> new ResourceNotFoundException("Activity report not found"));
            return new CraKey(link.getProjectId(), YearMonth.of(report.getReportYear(), report.getReportMonth()));
        });
        return deps.activityReportService().renderPdf(key.projectId(), key.period());
    }

    PortalCra decideCra(String token, Long reportId, CraDecisionRequest decision) {
        String comment = blankToNull(decision.comment());
        PortalCra result = deps.tx().write(() -> {
            MissionPortalLink link = tokenValidator.apply(token);
            if (!link.isShowCras()) {
                throw new ResourceNotFoundException("Not available");
            }
            ActivityReport report = deps.reports().findById(reportId)
                .filter(r -> r.getProject() != null && Objects.equals(r.getProject().getId(), link.getProjectId()) &&
                    r.getStatus() != ActivityReportStatus.DRAFT)
                .orElseThrow(() -> new ResourceNotFoundException("Activity report not found"));
            if (report.getStatus() != ActivityReportStatus.SUBMITTED) {
                throw new InvalidStateException("Only submitted activity reports can be decided");
            }
            if (!decision.approved() && comment == null) {
                throw new IllegalArgumentException(ErrorMessages.ACTIVITY_REPORT_REJECTION_REASON_REQUIRED);
            }
            report.setStatus(decision.approved() ? ActivityReportStatus.VALIDATED : ActivityReportStatus.REJECTED);
            report.setValidatorName(decision.validatorName().strip());
            report.setDecisionComment(comment);
            report.setDecidedAt(deps.clock().instant());
            ActivityReport saved = deps.reports().saveAndFlush(report);
            if (deps.webhooks() != null) {
                deps.webhooks().publish(link.getFreelanceId(),
                    decision.approved() ? WebhookEvent.ACTIVITY_REPORT_APPROVED : WebhookEvent.ACTIVITY_REPORT_REJECTED,
                    WebhookPayloads.report(saved));
            }
            return toPortalCra(saved);
        });
        if (deps.activityReportEmails() != null) {
            deps.activityReportEmails().sendDecisionByReportId(reportId);
        }
        return result;
    }

    ActivityReportService.PdfFile invoicePdf(String token, Long invoiceId) {
        record InvoiceKey(Long freelanceId, Long invoiceId) {
        }
        InvoiceKey key = deps.tx().read(() -> {
            MissionPortalLink link = tokenValidator.apply(token);
            if (!link.isShowInvoices()) {
                throw new ResourceNotFoundException("Not available");
            }
            Invoice inv = deps.invoices().findByIdAndFreelanceId(invoiceId, link.getFreelanceId())
                .filter(i -> Objects.equals(i.getProjectId(), link.getProjectId()) && i.getStatus() != InvoiceStatus.DRAFT)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found"));
            return new InvoiceKey(link.getFreelanceId(), inv.getId());
        });
        return deps.invoiceService().renderPdf(key.freelanceId(), key.invoiceId());
    }

    ComplianceDocumentService.StoredFile complianceDoc(String token, Long docId) {
        MissionPortalLink link = tokenValidator.apply(token);
        if (!link.isShowCompliancePack()) {
            throw new ResourceNotFoundException("Not available");
        }
        LocalDate today = LocalDate.now(deps.clock().withZone(PARIS));
        return deps.complianceDocs().findByIdAndFreelanceId(docId, link.getFreelanceId())
            .filter(d -> d.getExpiresOn() == null || !d.getExpiresOn().isBefore(today))
            .map(ComplianceDocumentService.StoredFile::of)
            .orElseThrow(() -> new ResourceNotFoundException("Document not found"));
    }

    private List<PortalCra> loadCras(Long projectId) {
        return deps.reports().findByProjectIdOrderByReportYearDescReportMonthDesc(projectId).stream()
            .filter(r -> r.getStatus() != ActivityReportStatus.DRAFT)
            .map(MissionPortalPublicHelper::toPortalCra)
            .toList();
    }

    private static PortalCra toPortalCra(ActivityReport r) {
        BigDecimal worked = BigDecimal.valueOf(ActivityDay.workedDays(r.getDays())).setScale(2, RoundingMode.HALF_UP);
        return new PortalCra(r.getId(), r.getReportYear(), r.getReportMonth(), r.getStatus(),
            worked, r.getValidatorName(), r.getDecidedAt(), r.getDecisionComment());
    }

    private List<PortalInvoice> loadInvoices(Long projectId) {
        return deps.invoices().findByProjectId(projectId).stream()
            .filter(i -> i.getStatus() != InvoiceStatus.DRAFT && i.getNumber() != null)
            .map(i -> new PortalInvoice(i.getId(), i.getNumber(), i.getStatus(), i.getIssueDate(), i.getDueDate(),
                totalTtc(i), i.getCurrency()))
            .toList();
    }

    private List<PortalPurchaseOrder> loadPurchaseOrders(Long freelanceId, Long projectId) {
        return deps.purchaseOrders().list(freelanceId, projectId).stream()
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
        return deps.complianceDocs().findSummaries(freelanceId).stream()
            .filter(d -> d.getExpiresOn() == null || !d.getExpiresOn().isBefore(today))
            .map(d -> new PortalComplianceDoc(d.getId(), d.getType(), d.getLabel(), d.getFileName(),
                d.getIssuedOn(), d.getExpiresOn(), d.getSizeBytes()))
            .toList();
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
