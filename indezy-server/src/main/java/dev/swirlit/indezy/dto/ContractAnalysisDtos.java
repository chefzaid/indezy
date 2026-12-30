package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.ContractPoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DTOs for the AI Contract & Purchase Order (Bon de Commande) PDF/DOCX Analyzer. */
public final class ContractAnalysisDtos {

    private ContractAnalysisDtos() {
    }

    public enum Severity {
        OK,
        WATCH,
        RISK
    }

    public record ExtractedPo(
        @Size(max = 100) String number,
        LocalDate periodStart,
        LocalDate periodEnd,
        BigDecimal dayCeiling,
        BigDecimal amountCeiling,
        @Min(0) @Max(100_000) Integer dailyRate,
        @Min(0) @Max(365) Integer paymentTermDays
    ) {
    }

    public record Finding(
        ContractPoint point,
        Severity severity,
        String title,
        String explanation,
        String quote
    ) {
    }

    public record AnalysisResult(
        String fileName,
        boolean aiPowered,
        ExtractedPo purchaseOrder,
        Integer nonSolicitationMonths,
        LocalDate missionEndDate,
        List<Finding> findings,
        String summary
    ) {
        public AnalysisResult {
            findings = findings == null ? List.of() : List.copyOf(findings);
        }
    }

    public record CheckUpdate(
        ContractPoint point,
        boolean checked,
        @Size(max = 500) String note
    ) {
    }

    public record ApplyRequest(
        boolean applyPurchaseOrder,
        @Valid ExtractedPo purchaseOrder,
        boolean applyNonSolicitation,
        @Min(0) @Max(60) Integer nonSolicitationMonths,
        boolean applyEndDate,
        LocalDate missionEndDate,
        @Size(max = 50) List<@Valid CheckUpdate> checks,
        Long version
    ) {
        public ApplyRequest {
            checks = checks == null ? List.of() : List.copyOf(checks);
        }
    }

    public record ApplyResponse(
        ProjectDto project,
        PurchaseOrderDtos.Order createdPurchaseOrder
    ) {
        public ApplyResponse {
            project = copyProject(project);
        }

        @Override
        public ProjectDto project() {
            return copyProject(project);
        }

        private static ProjectDto copyProject(ProjectDto source) {
            if (source == null) {
                return null;
            }
            ProjectDto copy = new ProjectDto();
            org.springframework.beans.BeanUtils.copyProperties(source, copy);
            return copy;
        }
    }
}
