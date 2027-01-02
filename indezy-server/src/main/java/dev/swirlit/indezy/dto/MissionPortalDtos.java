package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.ComplianceDocumentType;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** DTOs for the Unified Client / ESN Mission Portal (owner management + public portal view). */
public final class MissionPortalDtos {

    private MissionPortalDtos() {
    }

    public record CreateRequest(
        @NotBlank @Size(max = 120) String label,
        @Email @Size(max = 190) String recipientEmail,
        Instant expiresAt,
        Boolean showCras,
        Boolean showInvoices,
        Boolean showCompliancePack,
        Boolean showPurchaseOrders,
        Boolean allowTestimonial,
        Boolean sendEmail
    ) {
        @Override
        public String toString() {
            return "CreateRequest[label=" + label + "]";
        }
    }

    public record PatchRequest(
        @Size(max = 120) String label,
        @Email @Size(max = 190) String recipientEmail,
        Instant expiresAt,
        Boolean clearExpiry,
        Boolean showCras,
        Boolean showInvoices,
        Boolean showCompliancePack,
        Boolean showPurchaseOrders,
        Boolean allowTestimonial,
        Long version
    ) {
        @Override
        public String toString() {
            return "PatchRequest[label=" + label + "]";
        }
    }

    public record LinkDto(
        Long id,
        Long projectId,
        String label,
        String recipientEmail,
        Instant expiresAt,
        Instant revokedAt,
        boolean active,
        boolean showCras,
        boolean showInvoices,
        boolean showCompliancePack,
        boolean showPurchaseOrders,
        boolean allowTestimonial,
        int openCount,
        Instant lastOpenedAt,
        LocalDateTime createdAt,
        Long version
    ) {
        @Override
        public String toString() {
            return "LinkDto[id=" + id + ", projectId=" + projectId + ", active=" + active + "]";
        }
    }

    public record CreatedLink(LinkDto link, String token) {
        @Override
        public String toString() {
            return "CreatedLink[link=" + link + "]";
        }
    }

    public record SellerBrand(String name, String accentColor, String siret, String email) {
        @Override
        public String toString() {
            return "SellerBrand[name=" + name + "]";
        }
    }

    public record PortalCra(
        Long id,
        int year,
        int month,
        ActivityReportStatus status,
        BigDecimal workedDays,
        String validatorName,
        Instant decidedAt,
        String decisionComment
    ) {
        @Override
        public String toString() {
            return "PortalCra[id=" + id + ", year=" + year + ", month=" + month + ", status=" + status + "]";
        }
    }

    public record PortalInvoice(
        Long id,
        String number,
        InvoiceStatus status,
        LocalDate issueDate,
        LocalDate dueDate,
        BigDecimal totalTtc,
        InvoiceCurrency currency
    ) {
    }

    public record PortalPurchaseOrder(
        Long id,
        String number,
        LocalDate periodStart,
        LocalDate periodEnd,
        BigDecimal dayCeiling,
        BigDecimal workedDays,
        BigDecimal amountCeiling,
        BigDecimal consumedAmount,
        PurchaseOrderDtos.Level level
    ) {
    }

    public record PortalComplianceDoc(
        Long id,
        ComplianceDocumentType type,
        String label,
        String fileName,
        LocalDate issuedOn,
        LocalDate expiresOn,
        long sizeBytes
    ) {
    }

    public record PublicPortal(
        String label,
        SellerBrand seller,
        String missionRole,
        String clientName,
        LocalDate startDate,
        LocalDate endDate,
        boolean showCras,
        boolean showInvoices,
        boolean showCompliancePack,
        boolean showPurchaseOrders,
        boolean allowTestimonial,
        List<PortalCra> cras,
        List<PortalInvoice> invoices,
        List<PortalPurchaseOrder> purchaseOrders,
        List<PortalComplianceDoc> complianceDocuments
    ) {
        public PublicPortal {
            cras = cras == null ? List.of() : List.copyOf(cras);
            invoices = invoices == null ? List.of() : List.copyOf(invoices);
            purchaseOrders = purchaseOrders == null ? List.of() : List.copyOf(purchaseOrders);
            complianceDocuments = complianceDocuments == null ? List.of() : List.copyOf(complianceDocuments);
        }

        @Override
        public String toString() {
            return "PublicPortal[cras=" + cras.size() + ", invoices=" + invoices.size() + "]";
        }
    }

    public record CraDecisionRequest(
        boolean approved,
        @NotBlank @Size(max = 120) String validatorName,
        @Size(max = 1000) String comment
    ) {
        @Override
        public String toString() {
            return "CraDecisionRequest[approved=" + approved + "]";
        }
    }
}
