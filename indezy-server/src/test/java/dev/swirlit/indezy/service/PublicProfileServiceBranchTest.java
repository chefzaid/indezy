package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ProfileCvDto;
import dev.swirlit.indezy.dto.PublicProfileDto;
import dev.swirlit.indezy.dto.PublicProfileSettingsDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.SkillLevel;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicProfileServiceBranchTest {

    @Test
    void coversUpdateValidationViewPublicCvAndRecordHelpers() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        TrainingService trainings = mock(TrainingService.class);
        TestimonialService testimonials = mock(TestimonialService.class);
        CareerService career = mock(CareerService.class);
        BookingPageRepository bookingPages = mock(BookingPageRepository.class);
        CvProfileService cvProfiles = mock(CvProfileService.class);
        ProfileCvService keptCvs = mock(ProfileCvService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

        PublicProfileService service = new PublicProfileService(users, freelances, clock);
        service.setTrainings(trainings);
        service.setTestimonials(testimonials);
        service.setCareer(career);
        service.setBookingPages(bookingPages);
        service.setCvProfiles(cvProfiles);
        service.setKeptCvs(keptCvs);

        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setFirstName("Zaid");
        user.setLastName("Dev");
        user.setPublicProfileEnabled(true);
        user.setPublicProfileSlug("zaid");
        user.setAvatarImage("data:image/png;base64,AA");
        user.setSkills(List.of("Java", "Go"));
        user.setSkillDetails(Map.of("Java", new SkillDetail(SkillLevel.EXPERT, 8)));
        user.setWebsite("https://swirlit.dev");
        user.setLinkedin("http://linkedin.com/in/z");
        user.setGithub("javascript:alert(1)");

        User other = new User();
        other.setId(2L);
        other.setEmail("o@ex.com");
        other.setPublicProfileSlug("taken");

        Freelance freelance = new Freelance();
        freelance.setId(10L);
        freelance.setEmail("z@ex.com");
        freelance.setAvailabilityDate(LocalDate.of(2026, 10, 10));

        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(users.findByPublicProfileSlug("taken")).thenReturn(Optional.of(other));
        when(users.findByPublicProfileSlug("zaid")).thenReturn(Optional.of(user));
        when(users.findWithProfileByPublicProfileSlug("zaid")).thenReturn(Optional.of(user));
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.of(freelance));
        when(users.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.update(1L, new PublicProfileSettingsDto(true, null, null, false)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(1L, new PublicProfileSettingsDto(true, "taken", null, false)))
            .isInstanceOf(InvalidStateException.class);
        when(keptCvs.info(10L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(1L, new PublicProfileSettingsDto(true, "zaid", null, true)))
            .isInstanceOf(ResourceNotFoundException.class);
        when(cvProfiles.existsActive(10L, 99L)).thenReturn(false);
        assertThatThrownBy(() -> service.update(1L, new PublicProfileSettingsDto(true, "zaid", 99L, false)))
            .isInstanceOf(ResourceNotFoundException.class);

        ProfileCvDto keptInfo = new ProfileCvDto("cv.pdf", "application/pdf", 123, LocalDateTime.now());
        when(keptCvs.info(10L)).thenReturn(Optional.of(keptInfo));
        assertThat(service.update(1L, new PublicProfileSettingsDto(true, "zaid", 99L, true)).useKeptCv()).isTrue();
        when(cvProfiles.existsActive(10L, 5L)).thenReturn(true);
        assertThat(service.update(1L, new PublicProfileSettingsDto(true, "zaid", 5L, false)).cvProfileId()).isEqualTo(5L);

        BookingPage page = new BookingPage();
        page.setEnabled(true);
        page.setSlug("book-zaid");
        when(bookingPages.findByFreelanceId(10L)).thenReturn(Optional.of(page));
        when(trainings.validCertifications(10L)).thenReturn(List.of("CKA"));
        when(testimonials.approved(10L)).thenReturn(List.of());
        when(career.experiences(10L)).thenReturn(List.of(
            new CareerDtos.Experience(1L, "Lead", "Acme", LocalDate.of(2024, 1, 1), null, "Desc", "Java", true, null),
            new CareerDtos.Experience(2L, "Hidden", "X", LocalDate.of(2022, 1, 1), null, null, null, false, null)));
        when(career.educations(10L)).thenReturn(List.of(
            new CareerDtos.Education(1L, "MSc", "School", 2018, 2020, true)));

        PublicProfileDto dto = service.view("ZAID");
        assertThat(dto.availableNow()).isTrue();
        assertThat(dto.bookingSlug()).isEqualTo("book-zaid");
        assertThat(dto.hasPublicCv()).isTrue();
        assertThat(dto.github()).isNull();
        assertThat(dto.experiences()).hasSize(1);
        assertPublicCvBranches(service, user, keptCvs, cvProfiles, freelances);
    }

    private static void assertPublicCvBranches(PublicProfileService service, User user, ProfileCvService keptCvs,
                                               CvProfileService cvProfiles, FreelanceRepository freelances) {
        when(cvProfiles.publicFile(1L, 10L, 5L, DossierLayout.NAMED, null, DossierFormat.PDF))
            .thenReturn(new ActivityReportService.PdfFile("dossier.pdf", new byte[] {1, 2}));
        assertThat(service.publicCv("zaid").fileName()).isEqualTo("dossier.pdf");

        user.setPublicUseKeptCv(true);
        ProfileCv storedCv = new ProfileCv();
        storedCv.setFileName("kept.pdf");
        storedCv.setContentType("application/pdf");
        storedCv.setContent(new byte[] {3, 4});
        when(keptCvs.file(10L)).thenReturn(storedCv);
        PublicProfileService.PublicCvDownload dl1 = service.publicCvFile("zaid");
        PublicProfileService.PublicCvDownload dl2 = new PublicProfileService.PublicCvDownload("kept.pdf", "application/pdf", new byte[] {3, 4});
        PublicProfileService.PublicCvDownload emptyDl = new PublicProfileService.PublicCvDownload("e.pdf", "application/pdf", null);
        assertThat(dl1).isEqualTo(dl2).hasSameHashCodeAs(dl2).isNotEqualTo(emptyDl).isNotEqualTo("other");
        assertThat(dl1.toString()).contains("kept.pdf");
        assertThat(emptyDl.content()).isEmpty();

        user.setPublicUseKeptCv(false);
        user.setPublicCvProfileId(null);
        assertThatThrownBy(() -> service.publicCvFile("zaid")).isInstanceOf(ResourceNotFoundException.class);
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.publicCvFile("zaid")).isInstanceOf(ResourceNotFoundException.class);
        assertThat(service.view("zaid").hasPublicCv()).isFalse();
        assertThat(PublicProfileService.webLink(null)).isNull();
    }

    @Test
    void coversSettingsNullCollaboratorsDisabledOwnersBookingSlugAndDownloadEqualityEdges() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        BookingPageRepository bookingPages = mock(BookingPageRepository.class);
        CvProfileService cvProfiles = mock(CvProfileService.class);
        ProfileCvService keptCvs = mock(ProfileCvService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

        PublicProfileService service = new PublicProfileService(users, freelances, clock);

        when(users.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.settings(99L)).isInstanceOf(ResourceNotFoundException.class);

        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setPublicProfileEnabled(true);
        user.setPublicProfileSlug("zaid");
        user.setAvatar("https://cdn.example/avatar.png");
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(users.findByPublicProfileSlug("zaid")).thenReturn(Optional.of(user));
        when(users.findWithProfileByPublicProfileSlug("zaid")).thenReturn(Optional.of(user));
        when(users.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.empty());

        assertThat(service.settings(1L).slug()).isEqualTo("zaid");
        // Disabled with null slug, and same-owner slug reuse allowed without optional collaborators
        assertThat(service.update(1L, new PublicProfileSettingsDto(false, null, null, false)).enabled()).isFalse();
        assertThat(service.update(1L, new PublicProfileSettingsDto(true, "zaid", 5L, false)).cvProfileId()).isEqualTo(5L);

        // With collaborators wired, missing freelance rejects both useKeptCv and cvProfileId
        service.setKeptCvs(keptCvs);
        service.setCvProfiles(cvProfiles);
        assertThatThrownBy(() -> service.update(1L, new PublicProfileSettingsDto(true, "zaid", null, true)))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.update(1L, new PublicProfileSettingsDto(true, "zaid", 5L, false)))
            .isInstanceOf(ResourceNotFoundException.class);

        // view() with null optional services, avatar fallback, future availability, disabled/blank booking page, null freelance id
        Freelance f = new Freelance();
        f.setId(null);
        f.setAvailabilityDate(LocalDate.of(2026, 12, 1));
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.of(f));
        service.setBookingPages(bookingPages);
        PublicProfileDto noId = service.view("zaid");
        assertThat(noId.avatar()).isEqualTo("https://cdn.example/avatar.png");
        assertThat(noId.availableNow()).isFalse();
        assertThat(noId.bookingSlug()).isNull();
        assertThat(noId.hasPublicCv()).isFalse();

        f.setId(10L);
        BookingPage blankSlug = new BookingPage();
        blankSlug.setEnabled(true);
        blankSlug.setSlug("   ");
        when(bookingPages.findByFreelanceId(10L)).thenReturn(Optional.of(blankSlug));
        user.setPublicUseKeptCv(true);
        when(keptCvs.info(10L)).thenReturn(Optional.empty());
        assertThat(service.view("zaid").bookingSlug()).isNull();
        assertThat(service.view("zaid").hasPublicCv()).isFalse();

        // Disabled/inactive owner rejected on view() and publicCvFile()
        user.setDisabledAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        assertThatThrownBy(() -> service.view("zaid")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.publicCvFile("zaid")).isInstanceOf(ResourceNotFoundException.class);
        user.setDisabledAt(null);
        user.setPublicProfileEnabled(false);
        assertThatThrownBy(() -> service.view("zaid")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.publicCvFile("zaid")).isInstanceOf(ResourceNotFoundException.class);

        // publicCvFile() when cvProfiles is null or profile inactive
        user.setPublicProfileEnabled(true);
        user.setPublicUseKeptCv(false);
        user.setPublicCvProfileId(5L);
        when(cvProfiles.existsActive(10L, 5L)).thenReturn(false);
        assertThatThrownBy(() -> service.publicCvFile("zaid")).isInstanceOf(ResourceNotFoundException.class);
        service.setCvProfiles(null);
        assertThatThrownBy(() -> service.publicCvFile("zaid")).isInstanceOf(ResourceNotFoundException.class);

        // PublicCvDownload equality branches
        var a = new PublicProfileService.PublicCvDownload("a.pdf", "application/pdf", new byte[] {1});
        assertThat(a).isNotEqualTo(new PublicProfileService.PublicCvDownload("b.pdf", "application/pdf", new byte[] {1}));
        assertThat(a).isNotEqualTo(new PublicProfileService.PublicCvDownload("a.pdf", "text/plain", new byte[] {1}));
        assertThat(a).isNotEqualTo(new PublicProfileService.PublicCvDownload("a.pdf", "application/pdf", new byte[] {2}));
    }

    @Test
    void coversNullKeptCvsNullCvProfilesAndBlankSkillsFiltering() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProfileCvService keptCvs = mock(ProfileCvService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

        PublicProfileService service = new PublicProfileService(users, freelances, clock);
        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setPublicProfileEnabled(true);
        user.setPublicProfileSlug("zaid");
        user.setPublicUseKeptCv(true);
        user.setSkills(java.util.Arrays.asList("Java", null, "   "));
        Freelance f = new Freelance();
        f.setId(10L);
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(users.findByPublicProfileSlug("zaid")).thenReturn(Optional.of(user));
        when(users.findWithProfileByPublicProfileSlug("zaid")).thenReturn(Optional.of(user));
        when(users.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.of(f));

        // update with useKeptCv=true when keptCvs is null succeeds without checking keptCvs
        assertThat(service.update(1L, new PublicProfileSettingsDto(true, "zaid", null, true)).useKeptCv()).isTrue();
        // view() & publicCvFile() when useKeptCv=true and keptCvs is null
        PublicProfileDto dto = service.view("zaid");
        assertThat(dto.hasPublicCv()).isFalse();
        assertThat(dto.skills()).isNotEmpty();
        assertThatThrownBy(() -> service.publicCvFile("zaid")).isInstanceOf(ResourceNotFoundException.class);

        // view() with keptCvs wired and present -> hasPublicCv true
        service.setKeptCvs(keptCvs);
        when(keptCvs.info(10L)).thenReturn(Optional.of(new ProfileCvDto("cv.pdf", "application/pdf", 10, LocalDateTime.now())));
        assertThat(service.view("zaid").hasPublicCv()).isTrue();

        // view() with publicCvProfileId != null and cvProfiles == null -> hasPublicCv false
        user.setPublicUseKeptCv(false);
        user.setPublicCvProfileId(5L);
        assertThat(service.view("zaid").hasPublicCv()).isFalse();
    }
}
