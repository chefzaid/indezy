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
        return new PublicProfileSettingsDto(user.getPublicProfileEnabled(), user.getPublicProfileSlug(), user.getPublicCvProfileId());
    }

    /** Saves the settings; showing the profile needs an address name, and a name taken by another account is refused. */
    public PublicProfileSettingsDto update(Long userId, PublicProfileSettingsDto settings) {
        User user = user(userId);
        String slug = settings.slug();
        if (settings.enabled() && slug == null) {
            throw new IllegalArgumentException("Choose the address of the public profile before showing it");
        }
        if (slug != null && users.findByPublicProfileSlug(slug).filter(owner -> !owner.getId().equals(userId)).isPresent()) {
            throw new InvalidStateException("The address " + slug + " is already taken");
        }
        Long cvProfileId = settings.cvProfileId();
        CvProfileService profiles = this.cvProfiles;
        if (cvProfileId != null && profiles != null) {
            Long freelanceId = freelances.findByEmail(user.getEmail()).map(Freelance::getId).orElse(null);
            if (freelanceId == null || !profiles.exists(freelanceId, cvProfileId)) {
                throw new ResourceNotFoundException("CV profile not found");
            }
        }
        user.setPublicProfileSlug(slug);
        user.setPublicProfileEnabled(settings.enabled());
        user.setPublicCvProfileId(cvProfileId);
        users.save(user);
        return new PublicProfileSettingsDto(user.getPublicProfileEnabled(), slug, cvProfileId);
    }

    @Transactional(readOnly = true)
    public PublicProfileDto view(String slug) {
        User user = users.findByPublicProfileSlug(slug.toLowerCase(Locale.ROOT))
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

    /** Renders the public CV/dossier PDF attached to an active public profile. */
    @Transactional(readOnly = true)
    public ActivityReportService.PdfFile publicCv(String slug) {
        CvProfileService profiles = this.cvProfiles;
        User user = users.findByPublicProfileSlug(slug.toLowerCase(Locale.ROOT))
            .filter(owner -> owner.getPublicProfileEnabled() && owner.isActive())
            .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        Long cvProfileId = user.getPublicCvProfileId();
        Freelance freelance = freelances.findByEmail(user.getEmail()).orElse(null);
        if (profiles == null || cvProfileId == null || freelance == null || !profiles.exists(freelance.getId(), cvProfileId)) {
            throw new ResourceNotFoundException("No public CV attached to this profile");
        }
        return profiles.file(user.getId(), freelance.getId(), cvProfileId,
            dev.swirlit.indezy.model.enums.DossierLayout.NAMED, null, dev.swirlit.indezy.model.enums.DossierFormat.PDF);
    }

    private boolean hasPublicCv(User user, Optional<Freelance> freelance) {
        CvProfileService profiles = this.cvProfiles;
        Long cvProfileId = user.getPublicCvProfileId();
        return cvProfileId != null && profiles != null && freelance.isPresent() &&
            freelance.get().getId() != null && profiles.exists(freelance.get().getId(), cvProfileId);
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
