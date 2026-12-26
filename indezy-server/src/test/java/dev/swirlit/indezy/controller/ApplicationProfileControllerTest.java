package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.ProfileCvDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.dto.UserPreferencesDto;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.CvProfileService;
import dev.swirlit.indezy.service.DossierService;
import dev.swirlit.indezy.service.ProfileCvService;
import dev.swirlit.indezy.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApplicationProfileControllerTest {

    private final UserService users = mock(UserService.class);
    private final ProfileCvService cvs = mock(ProfileCvService.class);
    private final DossierService dossiers = mock(DossierService.class);
    private final AccessGuard accessGuard = mock(AccessGuard.class);
    private final CvProfileService cvProfiles = mock(CvProfileService.class);
    private final ApplicationProfileController controller =
        new ApplicationProfileController(users, cvs, dossiers, accessGuard, cvProfiles);

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(7L, null, List.of()));
        when(accessGuard.requireWorkspace(null)).thenReturn(10L);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static ActivityReportService.PdfFile doc(String name) {
        return new ActivityReportService.PdfFile(name, new byte[] {1, 2});
    }

    private static CvProfileDtos.Profile profile(Long id, boolean archived) {
        return new CvProfileDtos.Profile(id, "Java", false, DocumentLanguage.FR, "Lead", "bio",
            List.of("Java"), List.of(), List.of(), null, null, archived, null, null, false, List.of(),
            null, null, 0L, null, null, null, null, null);
    }

    @Test
    void returnsApplicationProfileAndNonArchivedCvChoices() {
        UserDto dto = new UserDto();
        dto.setFirstName("Alice");
        dto.setLastName("Martin");
        dto.setSkills(null);
        when(users.getUserProfile(7L)).thenReturn(dto);
        ApplicationProfileController.ApplicationProfile result = controller.applicationProfile();
        assertThat(result.language()).isEqualTo("fr");
        assertThat(result.skills()).isEmpty();

        UserPreferencesDto prefs = new UserPreferencesDto();
        prefs.setLanguage("en");
        dto.setPreferences(prefs);
        dto.setSkills(List.of("Java", "Angular"));
        assertThat(controller.applicationProfile().language()).isEqualTo("en");
        assertThat(controller.applicationProfile().skills()).containsExactly("Java", "Angular");

        assertThat(new ApplicationProfileController.ApplicationProfile(
            "A", "B", "a@b.fr", null, null, null, null, null, null, null, null, null, null, null, null, "fr").skills()).isEmpty();

        when(cvProfiles.list(10L)).thenReturn(List.of(profile(1L, false), profile(2L, true)));
        assertThat(controller.cvProfiles()).hasSize(1);
    }

    @Test
    void resolvesCvAcrossKeptProfileIdClosestMatchingFormatAndDossierFallback() {
        ProfileCv keptPdf = new ProfileCv();
        keptPdf.setFileName("cv.pdf");
        keptPdf.setContentType("application/pdf");
        keptPdf.setContent(new byte[] {9});
        ProfileCvDto keptPdfDto = new ProfileCvDto("cv.pdf", "application/pdf", 1, LocalDateTime.now());

        // 1. Explicit kept=true
        when(cvs.info(10L)).thenReturn(Optional.of(keptPdfDto));
        when(cvs.file(10L)).thenReturn(keptPdf);
        ResponseEntity<byte[]> r1 = controller.cv(null, null, null, null, true);
        assertThat(r1.getBody()).containsExactly(9);

        // 2. Explicit profileId
        when(cvProfiles.exists(10L, 5L)).thenReturn(true);
        when(cvProfiles.file(7L, 10L, 5L, DossierLayout.NAMED, null, DossierFormat.PDF)).thenReturn(doc("p5.pdf"));
        assertThat(controller.cv(5L, null, DossierLayout.NAMED, DossierFormat.PDF, false).getBody()).containsExactly(1, 2);

        // 3. Closest CV profile with overlong posting truncated
        when(cvProfiles.exists(10L, 6L)).thenReturn(false);
        when(cvProfiles.closest(eq(7L), eq(10L), anySet())).thenReturn(Optional.of(profile(3L, false)));
        when(cvProfiles.file(7L, 10L, 3L, DossierLayout.ANONYMOUS, null, DossierFormat.DOCX)).thenReturn(doc("p3.docx"));
        String longPosting = "Java Spring Boot " + "x".repeat(ApplicationProfileController.POSTING_MAX + 50);
        assertThat(controller.cv(6L, longPosting, DossierLayout.ANONYMOUS, DossierFormat.DOCX, false).getBody()).containsExactly(1, 2);

        // 4. Fallback to kept CV when NAMED and format matches (PDF & DOCX)
        when(cvProfiles.closest(eq(7L), eq(10L), anySet())).thenReturn(Optional.empty());
        assertThat(controller.cv(null, "Java", DossierLayout.NAMED, DossierFormat.PDF, false).getBody()).containsExactly(9);

        ProfileCvDto keptDocxDto = new ProfileCvDto("cv.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 1, LocalDateTime.now());
        when(cvs.info(10L)).thenReturn(Optional.of(keptDocxDto));
        assertThat(controller.cv(null, "Java", DossierLayout.NAMED, DossierFormat.DOCX, false).getBody()).containsExactly(9);

        // 5. Kept CV format mismatch or ANONYMOUS falls back to generated dossier in user's preferred language
        UserDto user = new UserDto();
        UserPreferencesDto prefs = new UserPreferencesDto();
        prefs.setLanguage("en");
        user.setPreferences(prefs);
        when(users.getUserProfile(7L)).thenReturn(user);
        when(dossiers.file(7L, 10L, DossierLayout.NAMED, DocumentLanguage.EN, DossierFormat.PDF)).thenReturn(doc("d-en.pdf"));
        assertThat(controller.cv(null, null, DossierLayout.NAMED, DossierFormat.PDF, false).getBody()).containsExactly(1, 2);

        when(users.getUserProfile(7L)).thenReturn(null);
        when(dossiers.file(7L, 10L, DossierLayout.ANONYMOUS, DocumentLanguage.FR, DossierFormat.DOCX)).thenReturn(doc("d-fr.docx"));
        assertThat(controller.cv(null, null, DossierLayout.ANONYMOUS, DossierFormat.DOCX, false).getBody()).containsExactly(1, 2);

        // Null fileName/contentType on keptInfo does not NPE
        when(cvs.info(10L)).thenReturn(Optional.of(new ProfileCvDto(null, null, 0, null)));
        when(dossiers.file(7L, 10L, DossierLayout.NAMED, DocumentLanguage.FR, DossierFormat.PDF)).thenReturn(doc("d-null.pdf"));
        assertThat(controller.cv(null, null, DossierLayout.NAMED, DossierFormat.PDF, false).getBody()).containsExactly(1, 2);

        // Preferences with null language -> defaults to fr; kept=true when no kept CV -> falls back; content-type-only PDF/DOCX match
        UserDto noLangPrefs = new UserDto();
        noLangPrefs.setPreferences(new UserPreferencesDto());
        when(users.getUserProfile(7L)).thenReturn(noLangPrefs);
        assertThat(controller.applicationProfile().language()).isEqualTo("fr");

        UserDto nullPrefs = new UserDto();
        when(users.getUserProfile(7L)).thenReturn(nullPrefs);
        when(cvs.info(10L)).thenReturn(Optional.empty());
        assertThat(controller.cv(null, null, DossierLayout.NAMED, DossierFormat.PDF, true).getBody()).containsExactly(1, 2);

        when(cvs.info(10L)).thenReturn(Optional.of(new ProfileCvDto("upload.bin", "application/pdf", 1, LocalDateTime.now())));
        assertThat(controller.cv(null, null, DossierLayout.NAMED, DossierFormat.PDF, false).getBody()).containsExactly(9);

        when(cvs.info(10L)).thenReturn(Optional.of(new ProfileCvDto(
            "upload.bin", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 1, LocalDateTime.now())));
        assertThat(controller.cv(null, null, DossierLayout.NAMED, DossierFormat.DOCX, false).getBody()).containsExactly(9);
    }
}
