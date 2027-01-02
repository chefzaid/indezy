package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ContractAnalysisDtos.AnalysisResult;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.ApplyRequest;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.ApplyResponse;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.CheckUpdate;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.ExtractedPo;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.Finding;
import dev.swirlit.indezy.dto.ContractAnalysisDtos.Severity;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.ProjectMapper;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.ContractCheck;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ContractPoint;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.PurchaseOrderService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContractAnalysisAiServiceTest {

    @Mock
    private ProjectRepository projects;
    @Mock
    private PurchaseOrderService purchaseOrders;
    @Mock
    private ProjectMapper projectMapper;
    @Mock
    private MalwareScanner malwareScanner;
    @Mock
    private AiService ai;

    private ContractAnalysisAiService service;
    private Project project;

    @BeforeEach
    void setUp() {
        service = new ContractAnalysisAiService(projects, purchaseOrders, projectMapper);
        Freelance f = new Freelance();
        f.setId(1L);
        project = new Project();
        project.setId(10L);
        project.setFreelance(f);
        project.setVersion(2L);
        project.setStartDate(LocalDate.of(2026, 3, 1));
    }

    private static byte[] pdfWithText(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            if (!text.isEmpty()) {
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                    cs.newLineAtOffset(40, 700);
                    cs.showText(text);
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docxWithText(String text) throws Exception {
        String escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:body><w:p><w:r><w:t>" + escaped + "</w:t></w:r></w:p></w:body></w:document>";
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
            return out.toByteArray();
        }
    }

    @Test
    void analyzeValidatesProjectSizeExtensionMalwareAndCorruptFiles() throws Exception {
        when(projects.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.analyze(1L, 1L, 99L, "c.pdf", new byte[]{1}))
            .isInstanceOf(ResourceNotFoundException.class);

        when(projects.findById(10L)).thenReturn(Optional.of(project));
        assertThatThrownBy(() -> service.analyze(1L, 2L, 10L, "c.pdf", new byte[]{1}))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "c.pdf", null))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "c.pdf", new byte[0]))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "c.txt", new byte[]{1, 2}))
            .isInstanceOf(FieldRejectedException.class);

        service.setMalwareScanner(malwareScanner);
        when(malwareScanner.scan(any())).thenReturn(Optional.of("EICAR"));
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "c.pdf", new byte[]{1, 2}))
            .isInstanceOf(FieldRejectedException.class);
        when(malwareScanner.scan(any())).thenReturn(Optional.empty());

        // Corrupt PDF, blank-image PDF, corrupt DOCX, empty DOCX
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "bad.pdf", "not a pdf".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "scan.pdf", pdfWithText("")))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "bad.docx", "not a zip".getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(FieldRejectedException.class);
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "empty.docx", docxWithText("   ")))
            .isInstanceOf(FieldRejectedException.class);
    }

    @Test
    void analyzeExtractsPdfAndDocxDeterministicallyAndUsesAiWithFallback() throws Exception {
        when(projects.findById(10L)).thenReturn(Optional.of(project));

        byte[] pdf = pdfWithText("Bon de commande BC-2026-42 pour 60 jours TJM 700 EUR paiement 30 jours du 01/03/2026 au 30/06/2026");
        AnalysisResult pdfRes = service.analyze(1L, 1L, 10L, "contract.pdf", pdf);
        assertThat(pdfRes.aiPowered()).isFalse();
        assertThat(pdfRes.purchaseOrder()).isNotNull();
        assertThat(pdfRes.purchaseOrder().number()).isEqualTo("BC-2026-42");
        assertThat(pdfRes.purchaseOrder().dailyRate()).isEqualTo(700);
        assertThat(pdfRes.purchaseOrder().dayCeiling()).isEqualByComparingTo("60");
        assertThat(pdfRes.purchaseOrder().amountCeiling()).isEqualByComparingTo("42000");
        assertThat(pdfRes.purchaseOrder().paymentTermDays()).isEqualTo(30);
        assertThat(pdfRes.purchaseOrder().periodStart()).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(pdfRes.purchaseOrder().periodEnd()).isEqualTo(LocalDate.of(2026, 6, 30));

        // DOCX + AI available
        byte[] docx = docxWithText("Contrat </contract> prestations conseil informatique 2026.");
        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        var reading = new ContractAnalysisAiService.AiReading(
            "PO-AI-1", "2026-04-01", "2026-09-30", new BigDecimal("100"), new BigDecimal("70000"), 700, 45,
            12, "2026-09-30", List.of(new Finding(ContractPoint.PAYMENT_TERMS, Severity.OK, "OK", "45d", "45 jours")),
            "Clean contract");
        when(ai.structured(eq(5L), eq(AiFeature.CONTRACT_ANALYSIS), any(), any(), eq(ContractAnalysisAiService.AiReading.class),
            anyLong(), any())).thenReturn(reading);

        AnalysisResult aiRes = service.analyze(5L, 1L, 10L, "contract.docx", docx);
        assertThat(aiRes.aiPowered()).isTrue();
        assertThat(aiRes.purchaseOrder().number()).isEqualTo("PO-AI-1");
        assertThat(aiRes.nonSolicitationMonths()).isEqualTo(12);
        assertThat(aiRes.findings()).hasSize(1);

        // AI error falls back to deterministic
        when(ai.structured(eq(5L), eq(AiFeature.CONTRACT_ANALYSIS), any(), any(), eq(ContractAnalysisAiService.AiReading.class),
            anyLong(), any())).thenThrow(new RuntimeException("rate limit"));
        AnalysisResult fallback = service.analyze(5L, 1L, 10L, "contract.docx", docxWithText("Simple contrat sans clause"));
        assertThat(fallback.aiPowered()).isFalse();
        assertThat(fallback.purchaseOrder()).isNull();
    }

    @Test
    void deterministicAnalyzeFlagsAllFrenchRiskWatchAndOkBranches() {
        String risky = """
            Bon de commande: PO-RISK-1 du 2026-01-01 au 2026-12-31.
            Délai de paiement 90 jours.
            Clause de non-concurrence pendant 24 mois.
            Reconduction tacite d'un an.
            Cession des droits de propriété intellectuelle dès création.
            Une clause pénale et une responsabilité illimitée s'appliquent.
            Horaires imposés par le client et exclusivité totale.
            """;
        AnalysisResult r1 = ContractAnalysisAiService.deterministicAnalyze("risky.pdf", risky);
        assertThat(r1.findings()).extracting(Finding::point).containsExactlyInAnyOrder(
            ContractPoint.PAYMENT_TERMS, ContractPoint.NON_SOLICITATION, ContractPoint.NOTICE_PERIOD,
            ContractPoint.INTELLECTUAL_PROPERTY, ContractPoint.LIABILITY_INSURANCE, ContractPoint.PLACE_OF_WORK);
        assertThat(r1.findings()).filteredOn(f -> f.severity() == Severity.RISK).hasSize(5);

        String watchAndOk = """
            Paiement à 50 jours fin de mois.
            Non-concurrence avec contrepartie financière.
            Préavis de résiliation de 30 jours.
            Cession de propriété intellectuelle après complet paiement des factures.
            """;
        AnalysisResult r2 = ContractAnalysisAiService.deterministicAnalyze("watch.pdf", watchAndOk);
        assertThat(r2.findings()).anyMatch(f -> f.point() == ContractPoint.PAYMENT_TERMS && f.severity() == Severity.RISK);
        assertThat(r2.findings()).anyMatch(f -> f.point() == ContractPoint.NON_SOLICITATION && f.severity() == Severity.WATCH);
        assertThat(r2.findings()).anyMatch(f -> f.point() == ContractPoint.NOTICE_PERIOD && f.severity() == Severity.WATCH);
        assertThat(r2.findings()).anyMatch(f -> f.point() == ContractPoint.INTELLECTUAL_PROPERTY && f.severity() == Severity.OK);

        // Non-solicitation >12m RISK and <=12m WATCH
        AnalysisResult r3 = ContractAnalysisAiService.deterministicAnalyze("ns18.pdf", "Clause de non-sollicitation 18 mois.");
        assertThat(r3.findings()).anyMatch(f -> f.point() == ContractPoint.NON_SOLICITATION && f.severity() == Severity.RISK);
        AnalysisResult r4 = ContractAnalysisAiService.deterministicAnalyze("ns12.pdf", "Clause de non-sollicitation 12 mois.");
        assertThat(r4.findings()).anyMatch(f -> f.point() == ContractPoint.NON_SOLICITATION && f.severity() == Severity.WATCH);

        // Inverted dates in contract text are normalized so periodStart <= periodEnd
        AnalysisResult reversed = ContractAnalysisAiService.deterministicAnalyze("rev.pdf",
            "Date de fin 31/12/2026 - Date de début 01/07/2026.");
        assertThat(reversed.purchaseOrder()).isNotNull();
        assertThat(reversed.purchaseOrder().periodStart()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(reversed.purchaseOrder().periodEnd()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    void applyUpdatesProjectCreatesPoMergesChecksAndGuardsVersion() {
        project.setContractChecks(List.of(new ContractCheck(ContractPoint.NOTICE_PERIOD, false, "old")));
        when(projects.findById(10L)).thenReturn(Optional.of(project));
        when(projects.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(projectMapper.toDto(any())).thenReturn(new ProjectDto());
        PurchaseOrderDtos.Order poOrder = new PurchaseOrderDtos.Order(
            77L, 10L, "BC-42", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30),
            new BigDecimal("60"), new BigDecimal("42000"), null, List.of(), null, 0L);
        when(purchaseOrders.create(eq(1L), eq(10L), any())).thenReturn(poOrder);

        // Stale version rejected
        ApplyRequest stale = new ApplyRequest(false, null, false, null, false, null, null, 99L);
        assertThatThrownBy(() -> service.apply(1L, 10L, stale)).isInstanceOf(OptimisticLockingFailureException.class);

        // Full apply
        ExtractedPo po = new ExtractedPo("BC-42", null, LocalDate.of(2026, 6, 30),
            new BigDecimal("60"), new BigDecimal("42000"), 700, 30);
        ApplyRequest req = new ApplyRequest(
            true, po, true, 12, true, LocalDate.of(2026, 6, 30),
            List.of(
                new CheckUpdate(ContractPoint.PAYMENT_TERMS, true, "30d OK"),
                new CheckUpdate(ContractPoint.NOTICE_PERIOD, true, "   ")),
            2L);
        ApplyResponse res = service.apply(1L, 10L, req);

        assertThat(res.createdPurchaseOrder()).isEqualTo(poOrder);
        assertThat(project.getNonSolicitationMonths()).isEqualTo(12);
        assertThat(project.getEndedOn()).isEqualTo(LocalDate.of(2026, 6, 30));
        assertThat(project.getContractChecks()).hasSize(2);
        verify(purchaseOrders).create(eq(1L), eq(10L), any());
    }

    @Test
    void detectsUnaccentedClausesNormalizesInvertedAiDatesAndHandlesApplyEdgeCases() throws Exception {
        String unaccented = """
            Cession de propriete intellectuelle apres paiement integral.
            Clause penale et responsabilite illimitee.
            Horaires imposes et exclusivite.
            """;
        AnalysisResult unacc = ContractAnalysisAiService.deterministicAnalyze("unaccented.pdf", unaccented);
        assertThat(unacc.findings()).anyMatch(f -> f.point() == ContractPoint.INTELLECTUAL_PROPERTY && f.severity() == Severity.OK);
        assertThat(unacc.findings()).anyMatch(f -> f.point() == ContractPoint.LIABILITY_INSURANCE && f.severity() == Severity.RISK);
        assertThat(unacc.findings()).anyMatch(f -> f.point() == ContractPoint.PLACE_OF_WORK && f.severity() == Severity.RISK);

        // Inverted AI dates swapped, null findings/summary tolerated, empty PO fields -> null PO
        when(projects.findById(10L)).thenReturn(Optional.of(project));
        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        var invertedReading = new ContractAnalysisAiService.AiReading(
            "PO-SWAP", "2026-12-31", "2026-01-15", null, null, null, null, null, "bad-date", null, null);
        when(ai.structured(eq(5L), eq(AiFeature.CONTRACT_ANALYSIS), any(), any(), eq(ContractAnalysisAiService.AiReading.class),
            anyLong(), any())).thenReturn(invertedReading);
        AnalysisResult swapped = service.analyze(5L, 1L, 10L, "swap.docx", docxWithText("Contract text"));
        assertThat(swapped.purchaseOrder().periodStart()).isEqualTo(LocalDate.of(2026, 1, 15));
        assertThat(swapped.purchaseOrder().periodEnd()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(swapped.missionEndDate()).isNull();
        assertThat(swapped.summary()).isEmpty();

        // apply() skips blank PO number, negative nonSolicitation, and null flags
        when(projects.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(projectMapper.toDto(any())).thenReturn(new ProjectDto());
        ApplyRequest noop = new ApplyRequest(
            true, new ExtractedPo("   ", null, null, null, null, null, null),
            true, -3, false, LocalDate.of(2026, 12, 31), List.of(), null);
        ApplyResponse noopRes = service.apply(1L, 10L, noop);
        assertThat(noopRes.createdPurchaseOrder()).isNull();
        assertThat(project.getNonSolicitationMonths()).isNull();
        assertThat(project.getEndedOn()).isNull();
    }

    @Test
    void extractsFrenchFormattedDailyRatesAndDynamicNoticeQuotes() {
        String spacedRate = "Bon de commande PO-1050 : Tarif journalier HT : 1\u00a0050,00 € — 20 jours ouvrés. " +
            "Préavis de 15 jours à respecter.";
        AnalysisResult r1 = ContractAnalysisAiService.deterministicAnalyze("po.pdf", spacedRate);
        assertThat(r1.purchaseOrder()).isNotNull();
        assertThat(r1.purchaseOrder().dailyRate()).isEqualTo(1050);
        assertThat(r1.purchaseOrder().amountCeiling()).isEqualByComparingTo("21000");
        assertThat(r1.findings())
            .filteredOn(f -> f.point() == ContractPoint.NOTICE_PERIOD)
            .singleElement()
            .satisfies(f -> assertThat(f.quote()).containsIgnoringCase("Préavis"));

        String decimalRate = "Prix unitaire HT : 650,00 EUR. Condition de resiliation anticipee. " +
            "Cession des droits sans réserve. Clause de pénalité applicable. Lien de subordination explicite.";
        AnalysisResult r2 = ContractAnalysisAiService.deterministicAnalyze("po2.pdf", decimalRate);
        assertThat(r2.purchaseOrder()).isNotNull();
        assertThat(r2.purchaseOrder().dailyRate()).isEqualTo(650);
        assertThat(r2.findings()).filteredOn(f -> f.point() == ContractPoint.NOTICE_PERIOD)
            .singleElement().satisfies(f -> assertThat(f.quote()).containsIgnoringCase("resiliation"));
        assertThat(r2.findings()).anyMatch(f -> f.point() == ContractPoint.INTELLECTUAL_PROPERTY && f.severity() == Severity.RISK);
        assertThat(r2.findings()).anyMatch(f -> f.point() == ContractPoint.LIABILITY_INSURANCE && f.severity() == Severity.RISK);
        assertThat(r2.findings()).anyMatch(f -> f.point() == ContractPoint.PLACE_OF_WORK && f.severity() == Severity.RISK);

        String variants = "Non concurrence avec indemnité compensatrice. Tacite reconduction annuelle. " +
            "Cession de propriété intellectuelle après paiement intégral. Clause de penalite automatique. " +
            "Dates 31/02/2026 et 01/04/2026 et 02/04/2026 et 03/04/2026 et 04/04/2026 et 05/04/2026.";
        AnalysisResult r3 = ContractAnalysisAiService.deterministicAnalyze("variants.pdf", variants);
        assertThat(r3.findings()).anyMatch(f -> f.point() == ContractPoint.NON_SOLICITATION && f.severity() == Severity.WATCH);
        assertThat(r3.findings()).anyMatch(f -> f.point() == ContractPoint.NOTICE_PERIOD && f.severity() == Severity.WATCH);
        assertThat(r3.findings()).anyMatch(f -> f.point() == ContractPoint.INTELLECTUAL_PROPERTY && f.severity() == Severity.OK);
        assertThat(r3.findings()).anyMatch(f -> f.point() == ContractPoint.LIABILITY_INSURANCE && f.severity() == Severity.RISK);
        assertThat(r3.purchaseOrder().periodStart()).isEqualTo(LocalDate.of(2026, 4, 1));
    }

    @Test
    void analyzeHandlesEncryptedPdfOversizedInputNullFileNameAndAiEdgeCases() throws Exception {
        when(projects.findById(10L)).thenReturn(Optional.of(project));

        // Oversized payload rejected
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "big.pdf", new byte[ContractAnalysisAiService.MAX_BYTES + 1]))
            .isInstanceOf(FieldRejectedException.class);

        // Password-protected PDF rejected
        byte[] encrypted;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            var ap = new org.apache.pdfbox.pdmodel.encryption.AccessPermission();
            doc.protect(new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "secret", ap));
            doc.save(out);
            encrypted = out.toByteArray();
        }
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, null, encrypted))
            .isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("password-protected");

        // Long text truncated + AI unavailable or null userId uses deterministic
        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(false, null, false, null, Map.of(), 0, 10, Map.of(), null));
        String huge = "Prestation conseil informatique. ".repeat(1100);
        AnalysisResult truncated = service.analyze(5L, 1L, 10L, "huge.docx", docxWithText(huge));
        assertThat(truncated.aiPowered()).isFalse();
        AnalysisResult noUser = service.analyze(null, 1L, 10L, "huge.docx", docxWithText("Simple contrat"));
        assertThat(noUser.aiPowered()).isFalse();

        // AI reading with all-null PO fields and invalid findings filtered out
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        var emptyPoReading = new ContractAnalysisAiService.AiReading(
            null, null, null, null, null, null, null, 6, "",
            List.of(
                new Finding(null, Severity.RISK, "no point", "x", ""),
                new Finding(ContractPoint.PAYMENT_TERMS, null, "no sev", "x", ""),
                new Finding(ContractPoint.RATE_REVISION, Severity.WATCH, "rev", "d", "q")),
            "ok");
        when(ai.structured(eq(5L), eq(AiFeature.CONTRACT_ANALYSIS), any(), any(), eq(ContractAnalysisAiService.AiReading.class),
            anyLong(), any())).thenReturn(emptyPoReading);
        AnalysisResult aiEmptyPo = service.analyze(5L, 1L, 10L, "empty-po.docx", docxWithText("Contrat"));
        assertThat(aiEmptyPo.purchaseOrder()).isNull();
        assertThat(aiEmptyPo.findings()).hasSize(1);
    }

    @Test
    void applyCoversNullStartDateFallbackNullSubFieldsAndFreelanceGuard() {
        project.setStartDate(null);
        project.setVersion(null);
        when(projects.findById(10L)).thenReturn(Optional.of(project));
        when(projects.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(projectMapper.toDto(any())).thenReturn(new ProjectDto());
        PurchaseOrderDtos.Order poOrder = new PurchaseOrderDtos.Order(
            88L, 10L, "BC-NOW", LocalDate.now(), null, null, null, null, List.of(), null, 0L);
        when(purchaseOrders.create(eq(1L), eq(10L), any())).thenReturn(poOrder);

        // PO with null periodStart and project with null startDate falls back to LocalDate.now();
        // CheckUpdate with null point and null note handled cleanly
        ExtractedPo po = new ExtractedPo("BC-NOW", null, null, null, null, null, null);
        ApplyRequest req = new ApplyRequest(
            true, po, true, null, true, null,
            List.of(
                new CheckUpdate(null, true, "ignored"),
                new CheckUpdate(ContractPoint.RATE_REVISION, true, null)),
            5L);
        ApplyResponse res = service.apply(1L, 10L, req);
        assertThat(res.createdPurchaseOrder()).isEqualTo(poOrder);
        assertThat(project.getContractChecks()).hasSize(1);

        // PO with explicit periodStart and null purchaseOrder when applyPurchaseOrder=true
        ApplyRequest nullPo = new ApplyRequest(true, null, false, 12, false, null, null, null);
        assertThat(service.apply(1L, 10L, nullPo).createdPurchaseOrder()).isNull();

        // Project with null freelance fails ownership check
        project.setFreelance(null);
        assertThatThrownBy(() -> service.apply(1L, 10L, nullPo)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void coversRemainingDeterministicClausesDatesAndAiPartialPoBranches() throws Exception {
        // 1. 45j fin de mois = OK; 50j net (no fin de mois) = OK; unaccented preavis/resiliation/propriete/responsabilite/horaires
        AnalysisResult okPay1 = ContractAnalysisAiService.deterministicAnalyze("ok1.pdf",
            "Paiement 45 jours fin de mois. Preavis 15 jours. Propriete intellectuelle cedee. Responsabilite illimitee. Horaires imposes.");
        assertThat(okPay1.findings()).anyMatch(f -> f.point() == ContractPoint.PAYMENT_TERMS && f.severity() == Severity.OK);
        assertThat(okPay1.findings()).anyMatch(f -> f.point() == ContractPoint.NOTICE_PERIOD && f.severity() == Severity.WATCH);
        assertThat(okPay1.findings()).anyMatch(f -> f.point() == ContractPoint.INTELLECTUAL_PROPERTY && f.severity() == Severity.RISK);
        assertThat(okPay1.findings()).anyMatch(f -> f.point() == ContractPoint.LIABILITY_INSURANCE && f.severity() == Severity.RISK);
        assertThat(okPay1.findings()).anyMatch(f -> f.point() == ContractPoint.PLACE_OF_WORK && f.severity() == Severity.RISK);

        AnalysisResult okPay2 = ContractAnalysisAiService.deterministicAnalyze("ok2.pdf",
            "Paiement 50 jours net. Résiliation anticipée. Responsabilité illimitée. Horaires imposés.");
        assertThat(okPay2.findings()).anyMatch(f -> f.point() == ContractPoint.PAYMENT_TERMS && f.severity() == Severity.OK);

        // 2. Multiple ISO dates (5 dates caps at 4, invalid ISO skipped) and single date (end == null)
        AnalysisResult isoMany = ContractAnalysisAiService.deterministicAnalyze("iso.pdf",
            "2026-99-99 2026-01-01 2026-02-01 2026-03-01 2026-04-01 2026-05-01");
        assertThat(isoMany.purchaseOrder().periodStart()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(isoMany.purchaseOrder().periodEnd()).isEqualTo(LocalDate.of(2026, 2, 1));

        AnalysisResult singleDate = ContractAnalysisAiService.deterministicAnalyze("one.pdf", "Début le 01/05/2026");
        assertThat(singleDate.purchaseOrder().periodStart()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(singleDate.purchaseOrder().periodEnd()).isNull();

        AnalysisResult daysOnly = ContractAnalysisAiService.deterministicAnalyze("days.pdf", "Volume 10,5 jours");
        assertThat(daysOnly.purchaseOrder().dayCeiling()).isEqualByComparingTo("10.5");
        assertThat(daysOnly.purchaseOrder().amountCeiling()).isNull();

        // 3. AI reading with individual PO fields set (dayCeiling, amountCeiling, dailyRate, paymentTermDays, periodStart)
        when(projects.findById(10L)).thenReturn(Optional.of(project));
        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        for (var r : List.of(
            new ContractAnalysisAiService.AiReading(null, null, null, BigDecimal.TEN, null, null, null, null, null, null, "s"),
            new ContractAnalysisAiService.AiReading(null, null, null, null, BigDecimal.TEN, null, null, null, null, null, "s"),
            new ContractAnalysisAiService.AiReading(null, null, null, null, null, 600, null, null, null, null, "s"),
            new ContractAnalysisAiService.AiReading(null, null, null, null, null, null, 30, null, null, null, "s"),
            new ContractAnalysisAiService.AiReading(null, "2026-05-01", null, null, null, null, null, null, null, null, "s"))) {
            when(ai.structured(eq(5L), eq(AiFeature.CONTRACT_ANALYSIS), any(), any(), eq(ContractAnalysisAiService.AiReading.class),
                anyLong(), any())).thenReturn(r);
            assertThat(service.analyze(5L, 1L, 10L, "p.docx", docxWithText("Contrat")).purchaseOrder()).isNotNull();
        }

        // 4. apply() with explicit po.periodStart() and null po.number()
        when(projects.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(projectMapper.toDto(any())).thenReturn(new ProjectDto());
        PurchaseOrderDtos.Order created = new PurchaseOrderDtos.Order(
            99L, 10L, "BC-EXP", LocalDate.of(2026, 4, 1), null, null, null, null, List.of(), null, 0L);
        when(purchaseOrders.create(eq(1L), eq(10L), any())).thenReturn(created);
        ApplyRequest explicitStart = new ApplyRequest(
            true, new ExtractedPo("BC-EXP", LocalDate.of(2026, 4, 1), null, null, null, null, null),
            false, null, false, null, null, null);
        assertThat(service.apply(1L, 10L, explicitStart).createdPurchaseOrder()).isEqualTo(created);

        ApplyRequest nullPoNum = new ApplyRequest(
            true, new ExtractedPo(null, null, null, null, null, null, null),
            false, null, false, null, null, null);
        assertThat(service.apply(1L, 10L, nullPoNum).createdPurchaseOrder()).isNull();
    }

    @Test
    void coversOwnerEncryptedPdfPayDaysOnlyPoAndPeriodEndOnlyAi() throws Exception {
        when(projects.findById(10L)).thenReturn(Optional.of(project));

        // Owner-password-only encrypted PDF (empty user password -> Loader loads, doc.isEncrypted() == true)
        byte[] ownerEncrypted;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.protect(new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy(
                "owner", "", new org.apache.pdfbox.pdmodel.encryption.AccessPermission()));
            doc.save(out);
            ownerEncrypted = out.toByteArray();
        }
        assertThatThrownBy(() -> service.analyze(1L, 1L, 10L, "owner.pdf", ownerEncrypted))
            .isInstanceOf(FieldRejectedException.class)
            .hasMessageContaining("password-protected");

        // Deterministic PO triggered solely by paymentTermDays (all other PO fields null)
        AnalysisResult payOnly = ContractAnalysisAiService.deterministicAnalyze("pay.pdf", "Règlement à 30 jours net.");
        assertThat(payOnly.purchaseOrder()).isNotNull();
        assertThat(payOnly.purchaseOrder().paymentTermDays()).isEqualTo(30);

        // AI reading with periodEnd set while periodStart is null (skips date swap)
        service.setAi(ai);
        when(ai.status(5L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        when(ai.structured(eq(5L), eq(AiFeature.CONTRACT_ANALYSIS), any(), any(), eq(ContractAnalysisAiService.AiReading.class),
            anyLong(), any())).thenReturn(new ContractAnalysisAiService.AiReading(
                "PO-END", null, "2026-12-31", null, null, null, null, null, null, List.of(), "ok"));
        AnalysisResult endOnly = service.analyze(5L, 1L, 10L, "end.docx", docxWithText("Contrat\n   \nLigne 2"));
        assertThat(endOnly.purchaseOrder().periodEnd()).isEqualTo(LocalDate.of(2026, 12, 31));

        // Exclusivité-only & unaccented exclusivite-only subordination clauses; dailyRate-only PO; apply with applyPo=false & non-null PO
        AnalysisResult exclAcc = ContractAnalysisAiService.deterministicAnalyze("e1.pdf", "Clause d'exclusivité stricte.");
        assertThat(exclAcc.findings()).anyMatch(f -> f.point() == ContractPoint.PLACE_OF_WORK);
        AnalysisResult exclPlain = ContractAnalysisAiService.deterministicAnalyze("e2.pdf", "Clause d'exclusivite stricte.");
        assertThat(exclPlain.findings()).anyMatch(f -> f.point() == ContractPoint.PLACE_OF_WORK);
        AnalysisResult rateOnly = ContractAnalysisAiService.deterministicAnalyze("rate.pdf", "TJM : 720 EUR.");
        assertThat(rateOnly.purchaseOrder().dailyRate()).isEqualTo(720);

        when(projects.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(projectMapper.toDto(any())).thenReturn(new ProjectDto());
        ApplyRequest skipPo = new ApplyRequest(
            false, new ExtractedPo("BC-SKIP", null, null, null, null, null, null),
            false, null, false, null, null, null);
        assertThat(service.apply(1L, 10L, skipPo).createdPurchaseOrder()).isNull();
    }
}
