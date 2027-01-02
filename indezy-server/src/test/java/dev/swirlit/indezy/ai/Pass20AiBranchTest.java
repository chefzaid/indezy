package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ContractAnalysisDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.model.enums.ContractPoint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pass 20 unit tests closing JaCoCo branch gaps in {@link ContractDocumentExtractor}.
 */
class Pass20AiBranchTest {

    @Test
    void contractDocumentExtractorCoversPdfDocxParsingDatesAndMagicBytes() {
        assertThatThrownBy(() -> ContractDocumentExtractor.extractPdf("not-a-pdf".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> ContractDocumentExtractor.extractDocx("not-a-docx".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(FieldRejectedException.class);

        assertThat(ContractDocumentExtractor.sanitizeForXml("a</contract>b")).isEqualTo("a[/contract]b");
        assertThat(ContractDocumentExtractor.firstGroup(Pattern.compile("TJM:\\s*(\\d+)"), "TJM: 750")).isEqualTo("750");
        assertThat(ContractDocumentExtractor.firstGroup(Pattern.compile("TJM:\\s*(\\d+)"), "no match")).isNull();

        assertThat(ContractDocumentExtractor.parseInt(null)).isNull();
        assertThat(ContractDocumentExtractor.parseInt(" 1 200 ")).isEqualTo(1200);
        assertThat(ContractDocumentExtractor.parseInt("abc")).isNull();

        assertThat(ContractDocumentExtractor.parseDecimal(null)).isNull();
        assertThat(ContractDocumentExtractor.parseDecimal(" 12,50 ")).isEqualByComparingTo("12.50");
        assertThat(ContractDocumentExtractor.parseDecimal("bad")).isNull();

        assertThat(ContractDocumentExtractor.parseIso(null)).isNull();
        assertThat(ContractDocumentExtractor.parseIso("   ")).isNull();
        assertThat(ContractDocumentExtractor.parseIso("2026-09-15")).isEqualTo(LocalDate.of(2026, 9, 15));
        assertThat(ContractDocumentExtractor.parseIso("not-a-date")).isNull();

        assertThat(ContractDocumentExtractor.extractDates("du 2026-01-10 au 2026-06-30"))
            .containsExactly(LocalDate.of(2026, 1, 10), LocalDate.of(2026, 6, 30));
        assertThat(ContractDocumentExtractor.extractDates("du 31/02/2026 et 15/03/2026 au 30/06/2026"))
            .containsExactly(LocalDate.of(2026, 3, 15), LocalDate.of(2026, 6, 30));

        assertThat(ContractDocumentExtractor.hasPdfMagic("%PDF-1.7".getBytes(StandardCharsets.US_ASCII))).isTrue();
        assertThat(ContractDocumentExtractor.hasPdfMagic("PDF".getBytes(StandardCharsets.US_ASCII))).isFalse();
        assertThat(ContractDocumentExtractor.hasZipMagic(new byte[] {'P', 'K', 0x03, 0x04})).isTrue();
        assertThat(ContractDocumentExtractor.hasZipMagic(new byte[] {'P', 'K'})).isFalse();

        assertThat(ContractDocumentExtractor.snippetAround("Clause de non-sollicitation 12 mois", "non-sollicitation"))
            .contains("non-sollicitation");
        assertThat(ContractDocumentExtractor.snippetAround("Simple contract", "absent")).isEmpty();

        // mapAiReading swaps reversed start/end dates, filters null findings, handles null summary & null PO
        var reversed = new ContractAnalysisAiService.AiReading(
            "PO-9", "2026-12-31", "2026-01-01", new BigDecimal("200"), new BigDecimal("140000"),
            700, 45, 12, "2026-12-31",
            List.of(new ContractAnalysisDtos.Finding(null, null, null, null, null),
                new ContractAnalysisDtos.Finding(ContractPoint.values()[0], ContractAnalysisDtos.Severity.RISK,
                    "Clause", "12 months", "quote")),
            null);
        var mapped = ContractDocumentExtractor.mapAiReading("contract.pdf", reversed);
        assertThat(mapped.purchaseOrder().periodStart()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(mapped.purchaseOrder().periodEnd()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(mapped.findings()).hasSize(1);
        assertThat(mapped.summary()).isEmpty();

        var emptyPo = new ContractAnalysisAiService.AiReading(
            null, null, null, null, null, null, null, null, null, null, "OK");
        assertThat(ContractDocumentExtractor.mapAiReading("c.pdf", emptyPo).purchaseOrder()).isNull();
    }
}
