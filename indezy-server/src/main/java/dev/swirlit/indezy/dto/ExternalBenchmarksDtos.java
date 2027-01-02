package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Dual-lens external company benchmarks: French open-data signals (INSEE Sirene + Egapro), smart external lookup
 * links, private user-captured Glassdoor snapshots, and the CDI vs. Freelance Reality Gap banner — strictly kept
 * separate from Indezy freelancer reviews.
 */
public final class ExternalBenchmarksDtos {

    private ExternalBenchmarksDtos() {
    }

    /** A smart pre-filled deep link to an external public company site. */
    public record ExternalLink(String code, String label, String url) {

        @Override
        public String toString() {
            return "ExternalLink[label=" + label + "]";
        }
    }

    /** Free, keyless French public open-data profile (recherche-entreprises.api.gouv.fr + Egapro). */
    public record OpenDataProfile(
        String siren,
        String companyName,
        String headcountCode,
        String headcountLabel,
        String creationDate,
        String nafCode,
        String legalForm,
        List<String> idccCodes,
        String conventionLabel,
        boolean ess,
        boolean societeMission,
        Integer egaproScore,
        Integer egaproYear) {

        public OpenDataProfile {
            idccCodes = idccCodes == null ? List.of() : List.copyOf(idccCodes);
        }

        @Override
        public String toString() {
            return "OpenDataProfile[nafCode=" + nafCode + ", egaproScore=" + egaproScore + "]";
        }
    }

    /** Private user-captured external snapshot (e.g. Glassdoor summary saved from the browser extension). */
    public record Snapshot(
        Long id,
        Long clientId,
        String companyName,
        String source,
        BigDecimal overallRating,
        BigDecimal cultureRating,
        BigDecimal workLifeRating,
        BigDecimal managementRating,
        BigDecimal compensationRating,
        Integer recommendPercent,
        Integer ceoApprovalPercent,
        Integer reviewCount,
        String sourceUrl,
        LocalDateTime capturedAt,
        String notes,
        Long version) {
        @Override
        public String toString() {
            return "Snapshot[id=" + id + ", clientId=" + clientId + ", source=" + source + "]";
        }
    }

    /** Payload to save or update a private Glassdoor/external snapshot on a client. */
    public record SnapshotRequest(
        @Size(max = 32) String source,
        @NotNull @DecimalMin("1.0") @DecimalMax("5.0") BigDecimal overallRating,
        @DecimalMin("1.0") @DecimalMax("5.0") BigDecimal cultureRating,
        @DecimalMin("1.0") @DecimalMax("5.0") BigDecimal workLifeRating,
        @DecimalMin("1.0") @DecimalMax("5.0") BigDecimal managementRating,
        @DecimalMin("1.0") @DecimalMax("5.0") BigDecimal compensationRating,
        @Min(0) @Max(100) Integer recommendPercent,
        @Min(0) @Max(100) Integer ceoApprovalPercent,
        @Min(0) @Max(5000000) Integer reviewCount,
        @Size(max = ExternalCompanySnapshot.URL_MAX) String sourceUrl,
        @Size(max = ExternalCompanySnapshot.NOTES_MAX) String notes,
        Long version) {
    }

    /**
     * Highlights divergence between salaried employee ratings (Glassdoor snapshot) and Indezy freelancer mission
     * reviews (>= 3 reviews) without ever blending the two into a single score.
     */
    public record RealityGap(
        String direction,
        double externalRating,
        double indezyRating,
        int indezyReviewCount,
        double delta) {
    }

    /** Full External Public Benchmarks panel response for a workspace client. */
    public record Benchmarks(
        Long clientId,
        String companyName,
        String siren,
        OpenDataProfile openData,
        List<ExternalLink> links,
        Snapshot snapshot,
        RealityGap realityGap) {

        public Benchmarks {
            links = links == null ? List.of() : List.copyOf(links);
        }

        @Override
        public String toString() {
            return "Benchmarks[clientId=" + clientId + "]";
        }
    }
}
