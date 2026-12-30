package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.ai.CvRewriteAiService;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CvVersionService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

/** The CV versions kept with an opportunity. Another workspace's opportunity answers 404. */
@RestController
@RequiredArgsConstructor
@Tag(name = "CV profiles", description = "Named positionings of the profile, each drawn as its own dossier de compétences")
public class CvVersionController {

    private final CvVersionService versions;
    private final AccessGuard accessGuard;

    @Operation(summary = "The CV versions kept with an opportunity, the latest first")
    @GetMapping("/projects/{projectId}/cv-versions")
    public List<CvVersionService.Version> list(@PathVariable Long projectId) {
        accessGuard.requireProject(projectId);
        return versions.list(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId);
    }

    @Operation(summary = "Keep the wording of a dossier tailored to the opportunity as a dated version", description = "30 at most per opportunity")
    @PostMapping("/projects/{projectId}/cv-versions")
    @ResponseStatus(HttpStatus.CREATED)
    public CvVersionService.Version create(@PathVariable Long projectId, @Valid @RequestBody CvVersionService.VersionRequest request) {
        accessGuard.requireProject(projectId);
        return versions.create(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId, request);
    }

    @Operation(summary = "Rename a CV version", description = "An empty label names it by its date")
    @PutMapping("/projects/{projectId}/cv-versions/{id}/label")
    public CvVersionService.Version rename(@PathVariable Long projectId, @PathVariable Long id,
                                           @Valid @RequestBody CvVersionService.LabelRequest request) {
        accessGuard.requireProject(projectId);
        return versions.rename(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId, id, request);
    }

    @Operation(summary = "Mark a CV version as reviewed against the profile's facts now", description = "Its texts stay with the same missions")
    @PutMapping("/projects/{projectId}/cv-versions/{id}/reviewed")
    public CvVersionService.Version reviewed(@PathVariable Long projectId, @PathVariable Long id,
                                             @RequestParam(required = false) Long version) {
        accessGuard.requireProject(projectId);
        return versions.reviewed(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId, id, version);
    }

    @Operation(summary = "A CV version's dossier, drawn from the profile's facts now, as a PDF or an editable Word document")
    @GetMapping("/projects/{projectId}/cv-versions/{id}/dossier")
    public ResponseEntity<byte[]> dossier(@PathVariable Long projectId, @PathVariable Long id,
                                          @RequestParam(defaultValue = "NAMED") DossierLayout layout,
                                          @RequestParam(defaultValue = "PDF") DossierFormat format) {
        accessGuard.requireProject(projectId);
        return PdfResponses.document(versions.file(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId, id, layout, format));
    }

    @Operation(summary = "A CV version's wording as a review again, against the profile as it is now", description = "No AI is asked")
    @GetMapping("/projects/{projectId}/cv-versions/{id}/review")
    public CvRewriteAiService.CvRewrite review(@PathVariable Long projectId, @PathVariable Long id) {
        accessGuard.requireProject(projectId);
        return versions.review(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId, id);
    }

    @Operation(summary = "Delete a CV version")
    @DeleteMapping("/projects/{projectId}/cv-versions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long projectId, @PathVariable Long id) {
        accessGuard.requireProject(projectId);
        versions.delete(projectId, id);
    }
}
