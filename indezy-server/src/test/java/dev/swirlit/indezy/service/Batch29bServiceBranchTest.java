package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.pdf.ExpenseReportDocument;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExpenseReceiptRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferSpecifications;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import jakarta.persistence.criteria.CriteriaQuery;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Batch29bServiceBranchTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void coversOfferRelationContactImportPurchaseOrderTaxCalendarAndExpenseReportBranches() {
        // OfferRelationService.dropTrailingDots: trailing dots at end of string
        assertThat((String) ReflectionTestUtils.invokeMethod(OfferRelationService.class, "dropTrailingDots", "Acme..."))
            .isEqualTo("Acme...");

        // ContactImportService.parseCsv: nameCol fallback skipping organization/org/nick/user/file/company/middle headers
        ContactImportService importer = new ContactImportService(null, null);
        String csv = "middle name,company name,organization name,org name,nick name,user name,file name,contact name,email\n" +
            "M,Acme,OrgA,OrgB,Nick,User,File,Ada Lovelace,ada@example.com\n";
        @SuppressWarnings("unchecked")
        List<?> parsed = (List<?>) ReflectionTestUtils.invokeMethod(importer, "parseCsv", csv);
        assertThat(parsed).hasSize(1);

        // PurchaseOrderService.invoicedAmount: null list returns 0.00
        assertThat((BigDecimal) ReflectionTestUtils.invokeMethod(
            PurchaseOrderService.class, "invoicedAmount", null, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)))
            .isEqualByComparingTo("0.00");

        // TaxCalendarService.recoverableVat: null vat & zero vat
        Expense noVat = new Expense();
        noVat.setVat(null);
        assertThat((BigDecimal) ReflectionTestUtils.invokeMethod(TaxCalendarService.class, "recoverableVat", noVat))
            .isEqualByComparingTo("0.00");
        Expense zeroVat = new Expense();
        zeroVat.setVat(BigDecimal.ZERO);
        assertThat((BigDecimal) ReflectionTestUtils.invokeMethod(TaxCalendarService.class, "recoverableVat", zeroVat))
            .isEqualByComparingTo("0.00");

        // ExpenseReportService: expense with null VAT + mileage expense with null vehicleHorsepower
        ExpenseRepository expRepo = mock(ExpenseRepository.class);
        ExpenseReceiptRepository recRepo = mock(ExpenseReceiptRepository.class);
        FreelanceRepository frRepo = mock(FreelanceRepository.class);
        ProjectRepository projRepo = mock(ProjectRepository.class);
        Freelance ws = new Freelance();
        ws.setId(7L);
        ws.setFirstName("Ada");
        ws.setLastName("Lovelace");
        Expense km = new Expense();
        km.setId(1L);
        km.setCategory(ExpenseCategory.MILEAGE);
        km.setSpentOn(LocalDate.of(2026, 6, 10));
        km.setAmount(new BigDecimal("42.00"));
        km.setVat(null);
        km.setDistanceKm(50);
        km.setVehicleType(VehicleType.CAR);
        km.setVehicleHorsepower(null);
        when(frRepo.findById(7L)).thenReturn(Optional.of(ws));
        when(expRepo.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(any(), any(), any())).thenReturn(List.of(km));
        when(recRepo.findByExpenseIdIn(List.of(1L))).thenReturn(List.of());
        ExpenseReportService expRep = new ExpenseReportService(expRepo, recRepo, frRepo, projRepo, null, null);
        ExpenseReportDocument doc = ReflectionTestUtils.invokeMethod(
            expRep, "document", 7L, YearMonth.of(2026, 6), DocumentLanguage.FR, null);
        assertThat(doc.lines()).hasSize(1);
        assertThat(doc.lines().getFirst().vat()).isEqualByComparingTo("0");
    }

    @Test
    void coversMarketReportForfaitTrackingOfferSearchAndJobOfferSpecBranches() throws Exception {
        // MarketReportService: empty skill string in Point for medians()
        var emptySkillPoint = new MarketReportService.Point("m1", "", "11", null, 650);
        @SuppressWarnings("unchecked")
        Map<String, Integer> meds = (Map<String, Integer>) ReflectionTestUtils.invokeMethod(
            MarketReportService.class, "medians", List.of(emptySkillPoint));
        assertThat(meds).isEmpty();

        // ForfaitTrackingService.resolveTargetDailyRate: user with targetDailyRate == 0 returns null
        UserRepository userRepo = mock(UserRepository.class);
        User zeroRate = new User();
        zeroRate.setTargetDailyRate(0);
        when(userRepo.findByEmail("ada@example.com")).thenReturn(Optional.of(zeroRate));
        Freelance ws = new Freelance();
        ws.setId(7L);
        ws.setEmail("ada@example.com");
        Project proj = new Project();
        proj.setFreelance(ws);
        proj.setDailyRate(0);
        ForfaitTrackingService forfait = new ForfaitTrackingService(null, null, null, null, null, userRepo);
        assertThat((Object) ReflectionTestUtils.invokeMethod(forfait, "resolveTargetDailyRate", proj)).isNull();

        // OfferSearchService: offer with latitude != null && longitude == null
        OfferSearchService searchSvc = new OfferSearchService(
            null, null, null, null, null, null, mock(OfferRateBenchmarkService.class), null, FIXED_CLOCK);
        OfferMatch.Profile profile = new OfferMatch.Profile(
            List.of("Java"), null, new JobOfferSpecifications.Origin(48.85, 2.35));

        JobOffer halfGeo = new JobOffer();
        halfGeo.setId(1L);
        halfGeo.setSite(OfferSite.values()[0]);
        halfGeo.setTitle("Java");
        halfGeo.setLatitude(48.85);
        halfGeo.setLongitude(null);
        Object related = mock(Class.forName("dev.swirlit.indezy.service.OfferSearchService$Related"));
        Object dto = ReflectionTestUtils.invokeMethod(
            searchSvc, "toDto", halfGeo, List.of("Java"), null, related, profile, Instant.now(FIXED_CLOCK), false);
        assertThat(dto).isNotNull();

        // JobOfferSpecifications: isCountQuery(long.class) & hasSkill("   ") where canonical is blank
        CriteriaQuery<?> primitiveCount = mock(CriteriaQuery.class);
        when(primitiveCount.getResultType()).thenAnswer(inv -> long.class);
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(
            JobOfferSpecifications.class, "isCountQuery", primitiveCount)).isTrue();
        @SuppressWarnings("unchecked")
        jakarta.persistence.criteria.Subquery<Long> sub = mock(jakarta.persistence.criteria.Subquery.class);
        @SuppressWarnings("unchecked")
        jakarta.persistence.criteria.Root<JobOffer> root = mock(jakarta.persistence.criteria.Root.class);
        @SuppressWarnings("unchecked")
        jakarta.persistence.criteria.Join<Object, Object> join = mock(jakarta.persistence.criteria.Join.class);
        jakarta.persistence.criteria.CriteriaBuilder cb = mock(jakarta.persistence.criteria.CriteriaBuilder.class);
        jakarta.persistence.criteria.Expression<String> lowered = mock(jakarta.persistence.criteria.Expression.class);
        when(primitiveCount.subquery(Long.class)).thenReturn(sub);
        when(sub.from(JobOffer.class)).thenReturn(root);
        when(root.join("skills")).thenReturn(join);
        when(cb.lower(any())).thenReturn(lowered);
        when(sub.select(any())).thenReturn(sub);
        ReflectionTestUtils.invokeMethod(JobOfferSpecifications.class, "hasSkill", "   ", root, primitiveCount, cb);
    }

    @Test
    void coversCompanyReputationProfileImportReputationAiAndInvoiceBranches() throws Exception {
        // CompanyReputationService: lookup blank name, addToCrm blank city, interviewAverages unrated 0.0
        ClientRepository clientRepo = mock(ClientRepository.class);
        when(clientRepo.findByFreelanceId(7L)).thenReturn(List.of());
        when(clientRepo.save(any())).thenAnswer(inv -> {
            Client c = inv.getArgument(0);
            c.setId(10L);
            return c;
        });
        FreelanceRepository frRepo = mock(FreelanceRepository.class);
        Freelance ws = new Freelance();
        ws.setId(7L);
        when(frRepo.findById(7L)).thenReturn(Optional.of(ws));
        CompanyReputationService repSvc = new CompanyReputationService(
            mock(NetworkService.class), null, null, null, null, clientRepo, frRepo);
        assertThat(repSvc.lookup(1L, 7L, "   ", null)).isNull();
        repSvc.addToCrm(1L, 7L, new CompanyReputationDtos.AddToCrmRequest(
            "Acme", null, NetworkReviewKind.CLIENT, "   ", "   "));

        NetworkReview unratedInterview = new NetworkReview();
        unratedInterview.setKind(NetworkReviewKind.CLIENT);
        Object iAvg = ReflectionTestUtils.invokeMethod(
            CompanyReputationService.class, "interviewAverages", List.of(unratedInterview));
        assertThat(iAvg).isNotNull();

        // ProfileImportAiService: PNG file rejected by TEXT_FORMATS + Recommendation with blank text
        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", pngOut);
        assertThatThrownBy(() -> ProfileImportAiService.text("cv.png", pngOut.toByteArray()))
            .isInstanceOf(FieldRejectedException.class);

        ProfileImportAiService.Reading dirty = new ProfileImportAiService.Reading(
            null, null, null, null, null, null, null, null, null, null,
            List.of(), List.of(), List.of(), List.of(), List.of(), null, null,
            List.of(new ProfileImportAiService.Recommendation("Ada", "CTO", "   ")));
        assertThat(ProfileImportAiService.clean(dirty).recommendations()).isEmpty();

        // ReputationAiService: shouting ALL-CAPS text downcased to sentence case
        String calmed = ReputationAiService.sanitizeDeterministic(
            "CETTE MISSION ETAIT VRAIMENT SUPER BIEN ORGANISEE POUR TOUTE L EQUIPE", List.of());
        assertThat(calmed).startsWith("Cette mission");

        // InvoiceService.toDto: ISSUED invoice with null dueDate is not overdue
        InvoiceService invSvc = new InvoiceService(null, null, null, null, null, null, null, FIXED_CLOCK, null);
        Invoice issuedNoDue = new Invoice();
        issuedNoDue.setId(1L);
        issuedNoDue.setClientId(2L);
        issuedNoDue.setKind(InvoiceKind.INVOICE);
        issuedNoDue.setStatus(InvoiceStatus.ISSUED);
        issuedNoDue.setDueDate(null);
        issuedNoDue.setLines(List.of(new InvoiceLine("Dev", BigDecimal.ONE, new BigDecimal("600"), BigDecimal.ZERO)));
        InvoiceDtos.Invoice dto = ReflectionTestUtils.invokeMethod(
            invSvc, "toDto", issuedNoDue, Map.of(2L, "Acme"), Map.of());
        assertThat(dto.overdue()).isFalse();
    }
}
