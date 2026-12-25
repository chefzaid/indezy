package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ComplianceDtos;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ComplianceDocument;
import dev.swirlit.indezy.model.CompliancePack;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.ComplianceDocumentType;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ComplianceDocumentRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ComplianceAndKmBranchTest {

    private static Transactions immediateTx() {
        Transactions tx = mock(Transactions.class);
        when(tx.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        return tx;
    }

    @Test
    void complianceDocumentServiceCoversReplaceFileImageAndRecordBranches() throws Exception {
        ComplianceDocumentRepository docs = mock(ComplianceDocumentRepository.class);
        CompliancePackRepository packs = mock(CompliancePackRepository.class);
        MalwareScanner scanner = mock(MalwareScanner.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        ComplianceDocumentService service = new ComplianceDocumentService(docs, packs, clock, scanner, immediateTx());

        ComplianceDocumentService.StoredFile f1 = new ComplianceDocumentService.StoredFile("a.pdf", "application/pdf", new byte[] {1, 2});
        ComplianceDocumentService.StoredFile f2 = new ComplianceDocumentService.StoredFile("a.pdf", "application/pdf", new byte[] {1, 2});
        ComplianceDocumentService.StoredFile f3 = new ComplianceDocumentService.StoredFile("b.pdf", "application/pdf", new byte[] {3});
        assertThat(f1).isEqualTo(f2).hasSameHashCodeAs(f2).isNotEqualTo(f3).isNotEqualTo("x");
        assertThat(f1.toString()).contains("a.pdf");

        ByteArrayOutputStream pngBytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", pngBytes);
        MockMultipartFile png = new MockMultipartFile("file", "kbis.png", "image/png", pngBytes.toByteArray());
        MockMultipartFile empty = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);
        assertThatThrownBy(() -> service.upload(1L, null, new ComplianceDtos.Details(ComplianceDocumentType.URSSAF_VIGILANCE, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.upload(1L, empty, new ComplianceDtos.Details(ComplianceDocumentType.URSSAF_VIGILANCE, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        when(scanner.scan(any())).thenReturn(Optional.of("EICAR"));
        assertThatThrownBy(() -> service.upload(1L, png, new ComplianceDtos.Details(ComplianceDocumentType.URSSAF_VIGILANCE, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);

        when(scanner.scan(any())).thenReturn(Optional.empty());
        ComplianceDocument existing = new ComplianceDocument();
        existing.setId(5L);
        existing.setFreelanceId(1L);
        existing.setType(ComplianceDocumentType.URSSAF_VIGILANCE);
        existing.setIssuedOn(LocalDate.of(2026, 1, 1));
        existing.setVersion(0L);
        ComplianceDocumentRepository.Summary summary = mock(ComplianceDocumentRepository.Summary.class);
        when(summary.getId()).thenReturn(5L);
        when(summary.getType()).thenReturn(ComplianceDocumentType.URSSAF_VIGILANCE);
        when(summary.getFileName()).thenReturn("kbis.png");
        when(summary.getContentType()).thenReturn("image/png");
        when(summary.getSizeBytes()).thenReturn(10L);
        when(summary.getCreatedAt()).thenReturn(LocalDateTime.now());
        when(summary.getVersion()).thenReturn(1L);

        when(docs.findByIdAndFreelanceId(5L, 1L)).thenReturn(Optional.of(existing));
        when(docs.findSummaries(1L, List.of(5L))).thenReturn(List.of(summary));

        assertThatThrownBy(() -> service.replaceFile(1L, 5L, png, 0L, LocalDate.of(2026, 10, 10), LocalDate.of(2026, 10, 1)))
            .isInstanceOf(FieldRejectedException.class);
        assertThat(service.replaceFile(1L, 5L, png, 0L, LocalDate.of(2026, 10, 1), null).id()).isEqualTo(5L);
        assertThat(service.replaceFile(1L, 5L, png).id()).isEqualTo(5L);

        when(docs.countByFreelanceId(1L)).thenReturn((long) ComplianceDocumentService.MAX_DOCUMENTS);
        assertThatThrownBy(() -> service.upload(1L, png, new ComplianceDtos.Details(ComplianceDocumentType.URSSAF_VIGILANCE, null, null, null)))
            .isInstanceOf(InvalidStateException.class);
        when(docs.countByFreelanceId(1L)).thenReturn(0L);
        assertThatThrownBy(() -> service.upload(1L, png, new ComplianceDtos.Details(ComplianceDocumentType.OTHER, "   ", null, null)))
            .isInstanceOf(FieldRejectedException.class);
    }

    @Test
    void compliancePackServiceCoversZipDuplicateNamesRevokeAndOwnerActive() {
        CompliancePackRepository packs = mock(CompliancePackRepository.class);
        ComplianceDocumentRepository docs = mock(ComplianceDocumentRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        UserRepository users = mock(UserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        CompliancePackService service = new CompliancePackService(packs, docs, freelances, clock);
        service.setUsers(users);

        String token = "secret-pack-token";
        CompliancePack pack = new CompliancePack();
        pack.setId(7L);
        pack.setFreelanceId(1L);
        pack.setRecipient("ESN");
        pack.setTokenHash(Tokens.sha256Hex(token));
        pack.setExpiresAt(Instant.parse("2026-11-01T00:00:00Z"));
        pack.setDocumentIds(Set.of(1L, 2L, 3L));

        BillingIdentity billing = new BillingIdentity();
        billing.setLegalName("Swirl SASU");
        Freelance freelance = new Freelance();
        freelance.setId(1L);
        freelance.setFirstName("Zaid");
        freelance.setLastName("Dev");
        freelance.setEmail("z@ex.com");
        freelance.setBilling(billing);
        User activeUser = new User();
        activeUser.setId(1L);
        activeUser.setEmail("z@ex.com");
        when(packs.findByTokenHash(Tokens.sha256Hex(token))).thenReturn(Optional.of(pack));
        when(freelances.findById(1L)).thenReturn(Optional.of(freelance));
        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(activeUser));

        ComplianceDocument d1 = new ComplianceDocument();
        d1.setFileName("doc.pdf");
        d1.setContent("A".getBytes(StandardCharsets.UTF_8));
        ComplianceDocument d2 = new ComplianceDocument();
        d2.setFileName("doc.pdf");
        d2.setContent("B".getBytes(StandardCharsets.UTF_8));
        ComplianceDocument d3 = new ComplianceDocument();
        d3.setFileName("doc.pdf");
        d3.setContent("C".getBytes(StandardCharsets.UTF_8));
        when(docs.findByIdAndFreelanceId(1L, 1L)).thenReturn(Optional.of(d1));
        when(docs.findByIdAndFreelanceId(2L, 1L)).thenReturn(Optional.of(d2));
        when(docs.findByIdAndFreelanceId(3L, 1L)).thenReturn(Optional.of(d3));

        assertThat(service.zip(token).content()).isNotEmpty();
        assertThat(service.open(token).sharedBy()).isEqualTo("Swirl SASU");
        assertThatThrownBy(() -> service.open("   ")).isInstanceOf(ResourceNotFoundException.class);

        activeUser.setDisabledAt(LocalDateTime.now());
        assertThatThrownBy(() -> service.open(token)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void professionalKilometresCoversAllVehiclesElectricAndEnglishFrench() {
        ActivityReportRepository reports = mock(ActivityReportRepository.class);
        CommuteService commutes = mock(CommuteService.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        UserRepository users = mock(UserRepository.class);
        ProfessionalKilometresService service = new ProfessionalKilometresService(reports, commutes, immediateTx());
        service.setAccounts(freelances, users);

        Freelance f = new Freelance();
        f.setId(1L);
        f.setEmail("z@ex.com");
        f.setAddress("10 rue A");
        f.setCity("Paris");
        Client c = new Client();
        c.setCompanyName("Acme");
        c.setAddress("20 rue B");
        c.setCity("Lyon");
        Project p1 = new Project();
        p1.setId(1L);
        p1.setRole("Dev");
        p1.setClient(c);
        p1.setFreelance(f);
        Project p2 = new Project();
        p2.setId(2L);
        p2.setRole("NoClient");
        p2.setFreelance(f);

        ActivityDay onsiteDay = new ActivityDay(LocalDate.of(2026, 10, 15), ActivityDayType.ONSITE, false, null);
        ActivityReport r1 = new ActivityReport();
        r1.setProject(p1);
        r1.setReportYear(2026);
        r1.setReportMonth(10);
        r1.setStatus(ActivityReportStatus.VALIDATED);
        r1.setDays(List.of(onsiteDay));
        ActivityReport r2 = new ActivityReport();
        r2.setProject(p2);
        r2.setReportYear(2026);
        r2.setReportMonth(11);
        r2.setStatus(ActivityReportStatus.VALIDATED);
        r2.setDays(List.of(onsiteDay));
        ActivityReport draft = new ActivityReport();
        draft.setProject(p1);
        draft.setReportYear(2026);
        draft.setReportMonth(9);
        draft.setStatus(ActivityReportStatus.DRAFT);

        when(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(1L)).thenReturn(List.of(r1, r2, draft));
        when(commutes.drivingMeters(any(), any())).thenReturn(Optional.of(15_000), Optional.empty());
        User carUser = new User();
        carUser.setEmail("z@ex.com");
        carUser.setVehicleType(VehicleType.CAR);
        carUser.setVehicleHorsepower(5);
        carUser.setVehicleElectric(true);
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(carUser));

        assertThat(service.csv(1L, 2026, DocumentLanguage.EN)).contains("Kilometre scale", "electric (+20%)");
        assertThat(service.csv(1L, 2026, DocumentLanguage.FR)).contains("Barème kilométrique", "électrique (+20 %)");

        assertThat(ProfessionalKilometresService.vehicle(VehicleType.CAR, 3, true)).contains("3 CV et moins");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.CAR, 3, false)).contains("3 CV or less");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.CAR, 8, true)).contains("7 CV et plus");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.CAR, 8, false)).contains("7 CV or more");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOTORCYCLE, 2, true)).contains("1 ou 2 CV");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOTORCYCLE, 2, false)).contains("1 or 2 CV");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOTORCYCLE, 4, true)).contains("3 à 5 CV");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOTORCYCLE, 4, false)).contains("3 to 5 CV");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOTORCYCLE, 7, true)).contains("plus de 5 CV");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOTORCYCLE, 7, false)).contains("more than 5 CV");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOPED, null, true)).isEqualTo("cyclomoteur");
        assertThat(ProfessionalKilometresService.vehicle(VehicleType.MOPED, null, false)).isEqualTo("moped");
    }
}
