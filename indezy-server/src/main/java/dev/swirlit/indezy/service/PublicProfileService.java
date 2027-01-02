package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.PublicProfileDto;
import dev.swirlit.indezy.dto.PublicProfileSettingsDto;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.BookingPage;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.BookingPageRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * A freelancer's public profile: turned on and named by its owner, shown to anyone with its link while it is on. The
 * same "not found" answers an unknown name and a profile turned off, so neither can be told from the other.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PublicProfileService {

    static final String NOT_FOUND = "No public profile at this address";
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final UserRepository users;
    private final FreelanceRepository freelances;
    private final Clock clock;
    private TrainingService trainings;
    private TestimonialService testimonials;
    private CareerService career;
    private BookingPageRepository bookingPages;
    private CvProfileService cvProfiles;
    private ProfileCvService keptCvs;
    private Transactions tx = Transactions.inline();

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    /** Optional: when a kept CV is selected for the public profile, visitors can download it. */
    @Autowired(required = false)
    void setKeptCvs(ProfileCvService keptCvService) {
        this.keptCvs = keptCvService;
    }

    /** Optional: when a CV profile is picked for the public profile, visitors can download its PDF. */
    @Autowired(required = false)
    void setCvProfiles(CvProfileService cvProfileService) {
        this.cvProfiles = cvProfileService;
    }

    /** Optional: when a booking page is enabled, its slug is linked on the public profile. */
    @Autowired(required = false)
    void setBookingPages(BookingPageRepository bookingPages) {
        this.bookingPages = bookingPages;
    }

    /** Optional: without the profile's history, the page shows no past position or school. */
    @Autowired(required = false)
    void setCareer(CareerService career) {
        this.career = career;
    }

    /** Optional: without testimonials, the page shows none. */
    @Autowired(required = false)
    void setTestimonials(TestimonialService testimonials) {
        this.testimonials = testimonials;
    }

    /** Optional: without the training record, the page shows no certification. */
    @Autowired(required = false)
    void setTrainings(TrainingService trainings) {
        this.trainings = trainings;
    }

    @Transactional(readOnly = true)
    public PublicProfileSettingsDto settings(Long userId) {
        User user = user(userId);
        return new PublicProfileSettingsDto(user.getPublicProfileEnabled(), user.getPublicProfileSlug(),
            user.getPublicCvProfileId(), Boolean.TRUE.equals(user.getPublicUseKeptCv()), user.getVersion());
    }

    /** Saves the settings; showing the profile needs an address name, and a name taken by another account is refused. */
    public PublicProfileSettingsDto update(Long userId, PublicProfileSettingsDto settings) {
        User user = user(userId);
        OptimisticLocks.check(User.class, userId, settings.version(), user.getVersion());
        String slug = settings.slug();
        if (settings.enabled() && slug == null) {
            throw new IllegalArgumentException("Choose the address of the public profile before showing it");
        }
        if (slug != null && users.findByPublicProfileSlug(slug).filter(owner -> !owner.getId().equals(userId)).isPresent()) {
            throw new InvalidStateException("The address " + slug + " is already taken");
        }
        boolean useKeptCv = Boolean.TRUE.equals(settings.useKeptCv());
        Long cvProfileId = useKeptCv ? null : settings.cvProfileId();
        Long freelanceId = freelances.findByEmail(user.getEmail()).map(Freelance::getId).orElse(null);
        ProfileCvService kept = this.keptCvs;
        if (useKeptCv && kept != null && (freelanceId == null || kept.info(freelanceId).isEmpty())) {
            throw new ResourceNotFoundException("No kept CV found");
        }
        CvProfileService profiles = this.cvProfiles;
        if (cvProfileId != null && profiles != null) {
            if (freelanceId == null || !profiles.existsActive(freelanceId, cvProfileId)) {
                throw new ResourceNotFoundException("CV profile not found");
            }
        }
        user.setPublicProfileSlug(slug);
        user.setPublicProfileEnabled(settings.enabled());
        user.setPublicCvProfileId(cvProfileId);
        user.setPublicUseKeptCv(useKeptCv ? Boolean.TRUE : null);
        user = users.saveAndFlush(user);
        return new PublicProfileSettingsDto(user.getPublicProfileEnabled(), slug, cvProfileId, useKeptCv, user.getVersion());
    }

    @Transactional(readOnly = true)
    public PublicProfileDto view(String slug) {
        User user = users.findWithProfileByPublicProfileSlug(slug.toLowerCase(Locale.ROOT))
            .filter(owner -> owner.getPublicProfileEnabled() && owner.isActive())
            .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        Optional<Freelance> freelance = freelances.findByEmail(user.getEmail());
        LocalDate available = freelance.map(Freelance::getAvailabilityDate).orElse(null);
        Map<String, SkillDetail> details = user.getSkillDetails();
        return new PublicProfileDto(user.getFirstName(), user.getLastName(), user.getPosition(), user.getCity(), user.getBio(),
            user.getAvatarImage() != null ? user.getAvatarImage() : webLink(user.getAvatar()),
            user.getSkills().stream().map(skill -> {
                SkillDetail detail = details.get(skill);
                return new PublicProfileDto.Skill(skill, detail == null ? null : detail.getLevel(), detail == null ? null : detail.getYears());
            }).toList(),
            user.getLanguages(), webLink(user.getWebsite()), webLink(user.getLinkedin()), webLink(user.getGithub()),
            available, available != null && !available.isAfter(LocalDate.now(clock.withZone(PARIS))),
            certifications(freelance), testimonials(freelance),
            career == null || freelance.isEmpty() ? List.of() : career.experiences(freelance.get().getId()).stream()
                .filter(CareerDtos.Experience::shownPublicly).toList(),
            career == null || freelance.isEmpty() ? List.of() : career.educations(freelance.get().getId()).stream()
                .filter(CareerDtos.Education::shownPublicly).toList(),
            bookingSlug(freelance), hasPublicCv(user, freelance));
    }

    /** A downloadable public CV file with its content type. */
    public record PublicCvDownload(String fileName, String contentType, byte[] content) {
        public PublicCvDownload {
            content = content == null ? new byte[0] : content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof PublicCvDownload other && java.util.Objects.equals(fileName, other.fileName) &&
                java.util.Objects.equals(contentType, other.contentType) && java.util.Arrays.equals(content, other.content);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hash(fileName, contentType) + java.util.Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "PublicCvDownload[fileName=" + fileName + ", contentType=" + contentType + ", bytes=" + content.length + "]";
        }
    }

    /** Renders the public CV/dossier PDF (or serves the kept CV) attached to an active public profile without writing revisions. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public PublicCvDownload publicCvFile(String slug) {
        record ResolvedCv(PublicCvDownload kept, Long userId, Long freelanceId, Long cvProfileId) {
        }
        ResolvedCv resolved = tx.read(() -> {
            User user = users.findByPublicProfileSlug(slug.toLowerCase(Locale.ROOT))
                .filter(owner -> owner.getPublicProfileEnabled() && owner.isActive())
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
            Freelance freelance = freelances.findByEmail(user.getEmail()).orElse(null);
            if (freelance == null) {
                throw new ResourceNotFoundException("No public CV attached to this profile");
            }
            ProfileCvService kept = this.keptCvs;
            if (Boolean.TRUE.equals(user.getPublicUseKeptCv()) && kept != null) {
                dev.swirlit.indezy.model.ProfileCv cv = kept.file(freelance.getId());
                return new ResolvedCv(new PublicCvDownload(cv.getFileName(), cv.getContentType(), cv.getContent()), null, null, null);
            }
            CvProfileService profiles = this.cvProfiles;
            Long cvProfileId = user.getPublicCvProfileId();
            if (profiles == null || cvProfileId == null || !profiles.existsActive(freelance.getId(), cvProfileId)) {
                throw new ResourceNotFoundException("No public CV attached to this profile");
            }
            return new ResolvedCv(null, user.getId(), freelance.getId(), cvProfileId);
        });
        if (resolved.kept() != null) {
            return resolved.kept();
        }
        ActivityReportService.PdfFile pdf = cvProfiles.publicFile(resolved.userId(), resolved.freelanceId(), resolved.cvProfileId(),
            dev.swirlit.indezy.model.enums.DossierLayout.NAMED, null, dev.swirlit.indezy.model.enums.DossierFormat.PDF);
        return new PublicCvDownload(pdf.fileName(), "application/pdf", pdf.content());
    }

    /** Renders the public CV/dossier PDF attached to an active public profile. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile publicCv(String slug) {
        PublicCvDownload file = publicCvFile(slug);
        return new ActivityReportService.PdfFile(file.fileName(), file.content());
    }

    private boolean hasPublicCv(User user, Optional<Freelance> freelance) {
        if (freelance.isEmpty() || freelance.get().getId() == null) {
            return false;
        }
        Long freelanceId = freelance.get().getId();
        ProfileCvService kept = this.keptCvs;
        if (Boolean.TRUE.equals(user.getPublicUseKeptCv()) && kept != null && kept.info(freelanceId).isPresent()) {
            return true;
        }
        CvProfileService profiles = this.cvProfiles;
        Long cvProfileId = user.getPublicCvProfileId();
        return cvProfileId != null && profiles != null && profiles.existsActive(freelanceId, cvProfileId);
    }

    private String bookingSlug(Optional<Freelance> freelance) {
        BookingPageRepository pages = this.bookingPages;
        if (pages == null || freelance.isEmpty() || freelance.get().getId() == null) {
            return null;
        }
        return pages.findByFreelanceId(freelance.get().getId())
            .filter(BookingPage::isEnabled)
            .map(BookingPage::getSlug)
            .filter(s -> s != null && !s.isBlank())
            .orElse(null);
    }

    /** The training record's valid certifications; none without a workspace or a training record. */
    private List<String> certifications(Optional<Freelance> freelance) {
        TrainingService record = trainings;
        if (record == null || freelance.isEmpty()) {
            return List.of();
        }
        return record.validCertifications(freelance.get().getId());
    }

    /** The approved testimonials; none without a workspace. */
    private List<TestimonialDtos.Shown> testimonials(Optional<Freelance> freelance) {
        TestimonialService shown = testimonials;
        if (shown == null || freelance.isEmpty()) {
            return List.of();
        }
        return shown.approved(freelance.get().getId());
    }

    /** A link shown on the page only when it is a web address, never a script or another scheme. */
    static String webLink(String link) {
        if (link == null) {
            return null;
        }
        String trimmed = link.strip();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://") ? trimmed : null;
    }

    private User user(Long userId) {
        return users.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.USER_NOT_FOUND, userId)));
    }
}
