package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.service.UserService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * What the browser extension fills a job board's application form with (see docs/features.md#browser-extension): the
 * name, the contact details, the links, the title, the target daily rate and the availability, and the CV to upload (the one
 * kept, else the CV profile closest to the posting), read with a personal API token (with no part ticked: this path belongs
 * to none), the rest of the profile left out.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Profile", description = "The account's profile")
public class ApplicationProfileController {

    private final UserService users;
    private final dev.swirlit.indezy.service.ProfileCvService cvs;
    private final dev.swirlit.indezy.service.DossierService dossiers;
    private final dev.swirlit.indezy.service.AccessGuard accessGuard;
    private final dev.swirlit.indezy.service.CvProfileService cvProfiles;

    /** How much of the posting the form is on is read for its skills: what a link holds. */
    static final int POSTING_MAX = 2_000;

    /** The profile values an application form asks for. */
    public record ApplicationProfile(String firstName, String lastName, String email, String phone, String city, String linkedin,
                                     String github, String website, String position, Integer targetDailyRate, LocalDate availabilityDate) {
    }

    @Operation(summary = "The profile values an application form asks for", description = "Readable by an API token with no part ticked")
    @GetMapping("/application-profile")
    public ApplicationProfile applicationProfile() {
        UserDto user = users.getUserProfile(SecurityUtils.getCurrentUserId());
        return new ApplicationProfile(user.getFirstName(), user.getLastName(), user.getEmail(), user.getPhone(), user.getCity(),
            user.getLinkedin(), user.getGithub(), user.getWebsite(), user.getPosition(), user.getTargetDailyRate(), user.getAvailabilityDate());
    }

    @Operation(summary = "The CV an application form takes: the one kept, else the CV profile closest to the posting, else the dossier",
        description = "Readable by an API token with no part ticked; posting: the text of the page the form is on, its first 2,000 characters read " +
            "for the skills it names (the default profile without it)")
    @GetMapping("/application-profile/cv")
    public org.springframework.http.ResponseEntity<byte[]> cv(@org.springframework.web.bind.annotation.RequestParam(required = false) String posting) {
        Long workspace = accessGuard.requireWorkspace(null);
        if (cvs.info(workspace).isPresent()) {
            dev.swirlit.indezy.model.ProfileCv cv = cvs.file(workspace);
            return DocumentResponses.of(cv.getFileName(), cv.getContentType(), cv.getContent(), false);
        }
        Long userId = SecurityUtils.getCurrentUserId();
        String text = posting == null ? "" : posting.length() > POSTING_MAX ? posting.substring(0, POSTING_MAX) : posting;
        java.util.Set<String> asked = dev.swirlit.indezy.service.CvTextReader.skills(java.util.List.of(), text).stream()
            .map(skill -> dev.swirlit.indezy.util.SkillNames.key(dev.swirlit.indezy.util.SkillNames.canonical(skill)))
            .collect(java.util.stream.Collectors.toSet());
        java.util.Optional<dev.swirlit.indezy.dto.CvProfileDtos.Profile> closest = cvProfiles.closest(userId, workspace, asked);
        if (closest.isPresent()) {
            return PdfResponses.document(cvProfiles.file(userId, workspace, closest.get().id(), dev.swirlit.indezy.model.enums.DossierLayout.NAMED, null,
                dev.swirlit.indezy.model.enums.DossierFormat.PDF));
        }
        return PdfResponses.attachment(dossiers.pdf(SecurityUtils.getCurrentUserId(), workspace, dev.swirlit.indezy.model.enums.DossierLayout.NAMED,
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR));
    }
}
