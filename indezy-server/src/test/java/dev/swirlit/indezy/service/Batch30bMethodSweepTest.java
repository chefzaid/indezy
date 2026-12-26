package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.SeasonDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.CvShare;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.DocumentFontFileRepository;
import dev.swirlit.indezy.repository.DocumentLetterheadRepository;
import dev.swirlit.indezy.repository.DocumentLogoRepository;
import dev.swirlit.indezy.repository.DocumentTemplateRepository;
import dev.swirlit.indezy.repository.DocumentTermsFileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.SeasonRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.scraping.OfferBatch;
import dev.swirlit.indezy.scraping.OfferReader;
import dev.swirlit.indezy.scraping.PageFetcher;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import javax.xml.namespace.NamespaceContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Batch30bMethodSweepTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void coversAllUserServiceMissingUserLambdasAndRecoveryNullBranch() throws Exception {
        UserRepository userRepo = mock(UserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        TotpService totp = mock(TotpService.class);
        Transactions tx = mock(Transactions.class);
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        org.mockito.Mockito.doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(tx).run(any());
        when(userRepo.findById(99L)).thenReturn(Optional.empty());
        UserService svc = new UserService(userRepo, null, encoder, totp, null, null, tx);

        var pwdReq = new dev.swirlit.indezy.dto.PasswordChangeRequestDto();
        pwdReq.setCurrentPassword("old");
        pwdReq.setNewPassword("NewPass123!");
        pwdReq.setConfirmPassword("NewPass123!");

        assertThatThrownBy(() -> svc.updateUserProfile(99L, new UserDto())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.uploadAvatar(99L, new MockMultipartFile("f", new byte[] {1}))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.changePassword(99L, pwdReq)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.getUserPreferences(99L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.updateUserPreferences(99L, null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.getNotificationSettings(99L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.updateNotificationSettings(99L, null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.getSecuritySettings(99L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.enableTwoFactor(99L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.verifyTwoFactor(99L, "123456")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> svc.disableTwoFactor(99L, "pw")).isInstanceOf(ResourceNotFoundException.class);

        // Second-transaction missing user in uploadAvatar (L149) and changePassword (L179)
        User existing = new User();
        existing.setId(1L);
        existing.setEmail("a@b.c");
        existing.setPasswordHash("hash");
        when(userRepo.findById(1L)).thenReturn(Optional.of(existing), Optional.empty());
        when(encoder.matches("old", "hash")).thenReturn(true);
        when(encoder.encode("NewPass123!")).thenReturn("newHash");
        assertThatThrownBy(() -> svc.changePassword(1L, pwdReq)).isInstanceOf(ResourceNotFoundException.class);

        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", png);
        when(userRepo.findById(2L)).thenReturn(Optional.of(existing), Optional.empty());
        assertThatThrownBy(() -> svc.uploadAvatar(2L, new MockMultipartFile("f", "a.png", "image/png", png.toByteArray())))
            .isInstanceOf(ResourceNotFoundException.class);

        // enableTwoFactor when recoveryCodes == null (L279 branch)
        User twoFa = new User();
        twoFa.setId(3L);
        twoFa.setEmail("a@b.c");
        when(userRepo.findById(3L)).thenReturn(Optional.of(twoFa));
        when(totp.generateSecret()).thenReturn("SECRET");
        when(totp.buildProvisioningUri(any(), any(), any())).thenReturn("otpauth://totp/indezy");
        assertThat(svc.enableTwoFactor(3L).getRecoveryCodes()).isEmpty();
    }

    @Test
    void coversDocumentSummariesBookingCvShareSeasonOfferReaderAndFacturXNamespace() throws Exception {
        // UserDataExportService.exportDocumentSummaries: all 5 repo lambdas
        UserDataExportService exporter = mock(UserDataExportService.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        DocumentTemplateRepository tplRepo = mock(DocumentTemplateRepository.class);
        DocumentLogoRepository logoRepo = mock(DocumentLogoRepository.class);
        DocumentFontFileRepository fontRepo = mock(DocumentFontFileRepository.class);
        DocumentLetterheadRepository lhRepo = mock(DocumentLetterheadRepository.class);
        DocumentTermsFileRepository termsRepo = mock(DocumentTermsFileRepository.class);
        when(tplRepo.findSummariesByFreelanceId(7L)).thenReturn(List.<Object[]>of(new Object[] {1L, "INVOICE", "t.docx", "2026"}));
        when(logoRepo.findSummariesByFreelanceId(7L)).thenReturn(List.<Object[]>of(new Object[] {1L, "image/png", 10, 10, "2026"}));
        when(fontRepo.findSummariesByFreelanceId(7L)).thenReturn(List.<Object[]>of(new Object[] {1L, "Inter", "2026"}));
        when(lhRepo.findSummariesByFreelanceId(7L)).thenReturn(List.<Object[]>of(new Object[] {1L, "lh.pdf", 1, "2026"}));
        when(termsRepo.findSummariesByFreelanceId(7L)).thenReturn(List.<Object[]>of(new Object[] {1L, "cgv.pdf", 2, "2026"}));
        ReflectionTestUtils.setField(exporter, "documentTemplates", tplRepo);
        ReflectionTestUtils.setField(exporter, "documentLogos", logoRepo);
        ReflectionTestUtils.setField(exporter, "documentFonts", fontRepo);
        ReflectionTestUtils.setField(exporter, "documentLetterheads", lhRepo);
        ReflectionTestUtils.setField(exporter, "documentTermsFiles", termsRepo);
        Map<String, Object> out = new LinkedHashMap<>();
        ReflectionTestUtils.invokeMethod(exporter, "exportDocumentSummaries", 7L, out);
        assertThat(out).containsKeys("documentTemplates", "brandingFiles");

        // BookingService: ics missing booking, convertToCrm missing booking & missing workspace
        BookingRepository bookRepo = mock(BookingRepository.class);
        FreelanceRepository frRepo = mock(FreelanceRepository.class);
        BookingService bookSvc = new BookingService(mock(BookingPageRepository.class), bookRepo, null, frRepo, FIXED_CLOCK);
        ReflectionTestUtils.setField(bookSvc, "clients", mock(ClientRepository.class));
        ReflectionTestUtils.setField(bookSvc, "contacts", mock(ContactRepository.class));
        ReflectionTestUtils.setField(bookSvc, "projectService", mock(ProjectService.class));
        when(bookRepo.findByIdAndFreelanceId(99L, 7L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> bookSvc.ics(7L, 99L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> bookSvc.convertToCrm(7L, 99L, null)).isInstanceOf(ResourceNotFoundException.class);
        when(bookRepo.findByIdAndFreelanceId(1L, 7L)).thenReturn(Optional.of(new Booking()));
        when(frRepo.findById(7L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> bookSvc.convertToCrm(7L, 1L, null)).isInstanceOf(ResourceNotFoundException.class);

        // CvShareService: delete missing share + duplicate profile ID merge lambdas in list() & namesFor()
        CvShareRepository shareRepo = mock(CvShareRepository.class);
        CvProfileService profSvc = mock(CvProfileService.class);
        when(shareRepo.findByIdAndFreelanceId(99L, 7L)).thenReturn(Optional.empty());
        CvProfileDtos.Profile dup = mock(CvProfileDtos.Profile.class);
        when(dup.id()).thenReturn(1L);
        when(dup.name()).thenReturn("Java");
        when(dup.archived()).thenReturn(false);
        when(profSvc.list(7L)).thenReturn(List.of(dup, dup));
        when(shareRepo.findByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of());
        CvShareService shareSvc = new CvShareService(shareRepo, profSvc, null, null, FIXED_CLOCK, null);
        assertThatThrownBy(() -> shareSvc.delete(7L, 99L)).isInstanceOf(ResourceNotFoundException.class);
        assertThat(shareSvc.list(7L)).isEmpty();
        CvShare profileShare = new CvShare();
        profileShare.setProfileId(1L);
        assertThat((Object) ReflectionTestUtils.invokeMethod(shareSvc, "namesFor", 7L, profileShare)).isNotNull();

        // SeasonService: create missing freelance & delete missing season
        SeasonRepository seasonRepo = mock(SeasonRepository.class);
        when(seasonRepo.findById(99L)).thenReturn(Optional.empty());
        SeasonService seasonSvc = new SeasonService(seasonRepo, frRepo, null, null);
        SeasonDto dto = new SeasonDto();
        dto.setFreelanceId(7L);
        dto.setStartDate(LocalDate.of(2026, 1, 1));
        assertThatThrownBy(() -> seasonSvc.create(dto)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> seasonSvc.delete(99L)).isInstanceOf(ResourceNotFoundException.class);

        // OfferReader default methods apiDomain() & readOne()
        OfferReader minimalReader = new OfferReader() {
            @Override
            public OfferSite site() {
                return OfferSite.values()[0];
            }

            @Override
            public String domain() {
                return "example.com";
            }

            @Override
            public void read(PageFetcher fetcher, OfferBatch batch) {
            }
        };
        assertThat(minimalReader.apiDomain()).isEmpty();
        assertThat(minimalReader.readOne(null, "https://example.com")).isEmpty();

        // FacturXCheckerService$1 NamespaceContext getPrefix & getPrefixes
        Class<?> nsClass = Class.forName("dev.swirlit.indezy.service.FacturXCheckerService$1");
        var nsCtor = nsClass.getDeclaredConstructor();
        nsCtor.setAccessible(true);
        NamespaceContext ns = (NamespaceContext) nsCtor.newInstance();
        assertThat(ns.getPrefix("urn:test")).isNull();
        assertThat(ns.getPrefixes("urn:test")).isNull();
    }
}
