package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.CvProfileTranslationAiService;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CvAuditService;
import dev.swirlit.indezy.service.CvProfileService;
import dev.swirlit.indezy.service.CvResultsService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The workspace's CV profiles. Another workspace's profile answers 404. */
@RestController
@Validated
@RequiredArgsConstructor
@Tag(name = "CV profiles", description = "Named positionings of the profile, each drawn as its own dossier de compétences")
public class CvProfileController {

    private final CvProfileService profiles;
    private final AccessGuard accessGuard;
    private final CvProfileTranslationAiService translations;
    private final CvAuditService audits;
    private final CvResultsService results;

    @Operation(summary = "The CV profiles, the oldest first, each with what changed in the facts it relies on since it was last saved or reviewed")
    @GetMapping("/users/cv-profiles")
    public List<CvProfileDtos.Profile> list() {
        return profiles.listChecked(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "The CV profile closest to a feed offer: the one showing the most of the skills it asks for",
        description = "The default on a tie; 204 without a CV profile")
    @GetMapping("/users/cv-profiles/closest")
    public ResponseEntity<CvProfileDtos.Profile> closest(@RequestParam Long offerId) {
        return profiles.closestToOffer(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), offerId).map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "The CV profile closest to a pipeline opportunity: the one showing the most of its tech stack",
        description = "The default on a tie; 204 without a CV profile")
    @GetMapping("/users/cv-profiles/closest-to-project/{projectId}")
    public ResponseEntity<CvProfileDtos.Profile> closestToProject(@PathVariable Long projectId) {
        accessGuard.requireProject(projectId);
        return profiles.closestToProject(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId).map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Which CV works best: what came of each CV profile's emails over the last months",
        description = "The profiles sent at least 5 times first, by reply rate; 1 to 24 months, 6 by default")
    @GetMapping("/users/cv-profiles/results")
    public List<CvResultsService.Result> results(
        @RequestParam(defaultValue = "6") @Min(1) @Max(24) int months) {
        return results.results(accessGuard.requireWorkspace(null), months);
    }

    @Operation(summary = "What a CV profile is written from: the profile's headline, summary, skills, won missions and past positions")
    @GetMapping("/users/cv-profiles/sources")
    public CvProfileDtos.Sources sources() {
        return profiles.sources(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null));
    }

    @Operation(summary = "Add a CV profile", description = "20 at most; the first is the default")
    @PostMapping("/users/cv-profiles")
    @ResponseStatus(HttpStatus.CREATED)
    public CvProfileDtos.Profile create(@Valid @RequestBody CvProfileDtos.Details details) {
        return profiles.create(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), details);
    }

    @Operation(summary = "What a CV profile written so would look like, unsaved: a page of its dossier as a PNG image",
        description = "Named or anonymized; drawn from the profile's facts, with the layout and accent colour given; page from 1, X-Preview-Pages gives the count")
    @PostMapping(value = "/users/cv-profiles/preview", produces = "image/png")
    public ResponseEntity<byte[]> preview(@Valid @RequestBody CvProfileDtos.Details details,
                                          @RequestParam(defaultValue = "NAMED") DossierLayout layout,
                                          @RequestParam(defaultValue = "1") @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(50) int page) {
        dev.swirlit.indezy.pdf.PagePreview preview = profiles.preview(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), details, layout, page);
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.IMAGE_PNG).cacheControl(org.springframework.http.CacheControl.noStore())
            .header("X-Preview-Pages", String.valueOf(preview.pages())).body(preview.png());
    }

    @Operation(summary = "Change a CV profile")
    @PutMapping("/users/cv-profiles/{id}")
    public CvProfileDtos.Profile update(@PathVariable Long id, @Valid @RequestBody CvProfileDtos.Details details) {
        return profiles.update(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), id, details);
    }

    @Operation(summary = "Mark a CV profile's wording reviewed against the profile's facts as they are now",
        description = "The changes listed with it since it was last saved or reviewed are cleared")
    @PutMapping("/users/cv-profiles/{id}/reviewed")
    public CvProfileDtos.Profile reviewed(@PathVariable Long id, @RequestParam(required = false) Long version) {
        return profiles.review(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), id, version);
    }

    @Operation(summary = "Copy a CV profile, to change on its own", description = "Named \"… (copy)\"; not the default, without a twin")
    @PostMapping("/users/cv-profiles/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public CvProfileDtos.Profile duplicate(@PathVariable Long id) {
        return profiles.duplicate(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), id);
    }

    /** Whether the profile is archived, with optional optimistic-lock version. */
    public record Archiving(boolean archived, Long version) {
        public Archiving(boolean archived) {
            this(archived, null);
        }
    }

    @Operation(summary = "Archive a CV profile, or bring it back",
        description = "Archived: kept, out of the default and of the limit of 20 active profiles")
    @PutMapping("/users/cv-profiles/{id}/archived")
    public CvProfileDtos.Profile archive(@PathVariable Long id, @Valid @RequestBody Archiving archiving) {
        return profiles.archive(accessGuard.requireWorkspace(null), id, archiving.archived(), archiving.version());
    }

    @Operation(summary = "Check a CV profile's dossier before it goes out, without AI",
        description = "Anonymized: no client, contact, employer, nor the freelancer's own name or contact named; then weak phrasing, missions " +
            "without a figure, gaps, blocks in the other language, missing essentials and length")
    @GetMapping("/users/cv-profiles/{id}/audit")
    public CvAuditService.Audit audit(@PathVariable Long id, @RequestParam(defaultValue = "ANONYMOUS") DossierLayout layout) {
        return audits.audit(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), id, layout);
    }

    @Operation(summary = "Make a CV profile the default, drawn wherever none is chosen")
    @PutMapping("/users/cv-profiles/{id}/default")
    public CvProfileDtos.Profile makeDefault(@PathVariable Long id, @RequestParam(required = false) Long version) {
        return profiles.makeDefault(accessGuard.requireWorkspace(null), id, version);
    }

    @Operation(summary = "Reorder CV profiles in the workspace list")
    @PutMapping("/users/cv-profiles/order")
    public List<CvProfileDtos.Profile> reorder(@Valid @RequestBody CvProfileDtos.OrderRequest request) {
        return profiles.reorder(accessGuard.requireWorkspace(null), request.ids());
    }

    @Operation(summary = "Write the CV profile's twin in the other language with AI",
        description = "Its headline, summary and each shown mission's and position's wording translated; the twin is created or rewritten, " +
            "then each is edited on its own. Asked in the twin's language, a profile's dossier is the twin's")
    @PostMapping("/users/cv-profiles/{id}/translate")
    public CvProfileDtos.Profile translate(@PathVariable Long id) {
        return translations.translate(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), id);
    }

    @Operation(summary = "A CV profile's history: how it was before each edit, translation over it or restore, the latest first",
        description = "20 at most per profile")
    @GetMapping("/users/cv-profiles/{id}/history")
    public List<CvProfileDtos.Revision> history(@PathVariable Long id) {
        return profiles.history(accessGuard.requireWorkspace(null), id);
    }

    @Operation(summary = "Set a CV profile back as it was in a revision; the profile as it is now is kept as a revision")
    @PostMapping("/users/cv-profiles/{id}/history/{revisionId}/restore")
    public CvProfileDtos.Profile restore(@PathVariable Long id, @PathVariable Long revisionId,
                                         @RequestParam(required = false) Long version) {
        return profiles.restore(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), id, revisionId, version);
    }

    @Operation(summary = "Delete a CV profile", description = "When it was the default, the oldest one left becomes it")
    @DeleteMapping("/users/cv-profiles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, @RequestParam(required = false) Long version) {
        if (version != null) {
            profiles.delete(accessGuard.requireWorkspace(null), id, version);
        } else {
            profiles.delete(accessGuard.requireWorkspace(null), id);
        }
    }

    @Operation(summary = "A CV profile's dossier de compétences, as a PDF or an editable Word document",
        description = "Named or anonymized; in the profile's language unless another is asked; format=DOCX for a .docx file")
    @GetMapping("/users/cv-profiles/{id}/dossier")
    public ResponseEntity<byte[]> dossier(@PathVariable Long id, @RequestParam(defaultValue = "NAMED") DossierLayout layout,
                                          @RequestParam(required = false) DocumentLanguage language,
                                          @RequestParam(defaultValue = "PDF") DossierFormat format) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return PdfResponses.document(profiles.file(SecurityUtils.getCurrentUserId(), freelanceId, id, layout, language, format));
    }
}
