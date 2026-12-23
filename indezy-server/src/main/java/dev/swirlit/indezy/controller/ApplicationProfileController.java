package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CvProfileService;
import dev.swirlit.indezy.service.CvTextReader;
import dev.swirlit.indezy.service.DossierService;
import dev.swirlit.indezy.service.ProfileCvService;
import dev.swirlit.indezy.service.UserService;
import dev.swirlit.indezy.util.SecurityUtils;
import dev.swirlit.indezy.util.SkillNames;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the browser extension fills a job board's application form with (see docs/features.md#browser-extension): the
 * name, the contact details, the links, the title, bio, company, address, skills, the target daily rate and the
 * availability, and the CV to upload (the CV profile picked in the extension, else the CV profile closest to the
 * posting, else the kept CV, else the dossier), read with a scoped {@code EXTENSION} API token.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Profile", description = "The account's profile")
public class ApplicationProfileController {

    private final UserService users;
    private final ProfileCvService cvs;
    private final DossierService dossiers;
    private final AccessGuard accessGuard;
    private final CvProfileService cvProfiles;

    /** How much of the posting the form is on is read for its skills: what a link holds. */
    static final int POSTING_MAX = 2_000;

    /** The profile values an application form asks for. */
    public record ApplicationProfile(
        String firstName,
        String lastName,
        String email,
        String phone,
        String city,
        String address,
        String company,
        String bio,
        List<String> skills,
        String linkedin,
        String github,
        String website,
        String position,
        Integer targetDailyRate,
        LocalDate availabilityDate,
        String language) {
    }

    /** A CV profile the extension's options offer to attach every time. */
    public record CvChoice(Long id, String name, DocumentLanguage language, boolean isDefault) {
    }

    @Operation(summary = "The profile values an application form asks for", description = "Readable by an EXTENSION-scoped API token")
    @GetMapping("/application-profile")
    public ApplicationProfile applicationProfile() {
        UserDto user = users.getUserProfile(SecurityUtils.getCurrentUserId());
        String language = user.getPreferences() != null && user.getPreferences().getLanguage() != null ?
            user.getPreferences().getLanguage() : "fr";
        return new ApplicationProfile(
            user.getFirstName(),
            user.getLastName(),
            user.getEmail(),
            user.getPhone(),
            user.getCity(),
            user.getAddress(),
            user.getCompany(),
            user.getBio(),
            user.getSkills() == null ? List.of() : List.copyOf(user.getSkills()),
            user.getLinkedin(),
            user.getGithub(),
            user.getWebsite(),
            user.getPosition(),
            user.getTargetDailyRate(),
            user.getAvailabilityDate(),
            language);
    }

    @Operation(summary = "The CV profiles an application form can take, archived ones left out", description = "Readable by an EXTENSION-scoped API token")
    @GetMapping("/application-profile/cv-profiles")
    public List<CvChoice> cvProfiles() {
        return cvProfiles.list(accessGuard.requireWorkspace(null)).stream().filter(profile -> !profile.archived())
            .map(profile -> new CvChoice(profile.id(), profile.name(), profile.language(), profile.isDefault())).toList();
    }

    @Operation(summary = "The CV an application form takes: the CV profile asked, else the closest CV profile to the posting, else the kept CV, else the dossier",
        description = "Readable by an EXTENSION-scoped API token; supports layout (NAMED/ANONYMOUS) and format (PDF/DOCX)")
    @GetMapping("/application-profile/cv")
    public ResponseEntity<byte[]> cv(
            @RequestParam(required = false) Long profileId,
            @RequestParam(required = false) String posting,
            @RequestParam(defaultValue = "NAMED") DossierLayout layout,
            @RequestParam(defaultValue = "PDF") DossierFormat format) {
        Long workspace = accessGuard.requireWorkspace(null);
        Long userId = SecurityUtils.getCurrentUserId();
        DossierLayout resolvedLayout = layout == null ? DossierLayout.NAMED : layout;
        DossierFormat resolvedFormat = format == null ? DossierFormat.PDF : format;
        if (profileId != null && cvProfiles.exists(workspace, profileId)) {
            return PdfResponses.document(cvProfiles.file(userId, workspace, profileId, resolvedLayout, null, resolvedFormat));
        }
        String text = posting == null ? "" : posting.length() > POSTING_MAX ? posting.substring(0, POSTING_MAX) : posting;
        Set<String> asked = CvTextReader.skills(List.of(), text).stream().map(skill -> SkillNames.key(SkillNames.canonical(skill)))
            .collect(Collectors.toSet());
        Optional<CvProfileDtos.Profile> closest = cvProfiles.closest(userId, workspace, asked);
        if (closest.isPresent()) {
            return PdfResponses.document(cvProfiles.file(userId, workspace, closest.get().id(), resolvedLayout, null, resolvedFormat));
        }
        if (resolvedLayout == DossierLayout.NAMED && resolvedFormat == DossierFormat.PDF && cvs.info(workspace).isPresent()) {
            ProfileCv cv = cvs.file(workspace);
            return DocumentResponses.of(cv.getFileName(), cv.getContentType(), cv.getContent(), false);
        }
        DocumentLanguage language = preferredLanguage(userId);
        return PdfResponses.document(dossiers.file(userId, workspace, resolvedLayout, language, resolvedFormat));
    }

    private DocumentLanguage preferredLanguage(Long userId) {
        UserDto user = users.getUserProfile(userId);
        String pref = user != null && user.getPreferences() != null ? user.getPreferences().getLanguage() : null;
        return "en".equalsIgnoreCase(pref) ? DocumentLanguage.EN : DocumentLanguage.FR;
    }
}
