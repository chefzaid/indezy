package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.controller.PdfResponses;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The freelancer's own Word CV, kept in the profile, reworded in place for an opportunity, a feed offer or a pasted posting, or translated. */
@RestController
@RequestMapping("/ai/kept-cv")
@RequiredArgsConstructor
@Tag(name = "AI", description = "Features drafted by AI")
public class KeptCvController {

    private final KeptCvAiService keptCvs;
    private final AccessGuard accessGuard;

    /** The paragraphs kept, to write into the file. */
    public record KeptRequest(@NotEmpty @Size(max = KeptCvAiService.CHANGES_MAX) @Valid List<KeptCvAiService.Kept> paragraphs) {

        public KeptRequest {
            paragraphs = paragraphs == null ? List.of() : List.copyOf(paragraphs);
        }
    }

    @Operation(summary = "The kept Word CV reworded for an opportunity, paragraph by paragraph before and after",
        description = "Names, contact details, clients and employers never reach the AI; write the paragraphs kept with POST /ai/kept-cv/docx")
    @PostMapping("/projects/{projectId}/review")
    public KeptCvAiService.Review reviewProject(@PathVariable Long projectId) {
        accessGuard.requireProject(projectId);
        Long freelanceId = accessGuard.requireWorkspace(null);
        return keptCvs.reviewProject(SecurityUtils.getCurrentUserId(), freelanceId, projectId);
    }

    @Operation(summary = "The kept Word CV reworded for a feed offer, paragraph by paragraph", description = "The offer stays out of the pipeline")
    @PostMapping("/offers/{offerId}/review")
    public KeptCvAiService.Review reviewOffer(@PathVariable Long offerId) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return keptCvs.reviewOffer(SecurityUtils.getCurrentUserId(), freelanceId, offerId);
    }

    @Operation(summary = "The kept Word CV reworded for a job posting pasted as text, paragraph by paragraph", description = "Nothing is kept")
    @PostMapping("/posting/review")
    public KeptCvAiService.Review reviewPosting(@Valid @RequestBody AiController.PostingRequest request) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return keptCvs.reviewPosting(SecurityUtils.getCurrentUserId(), freelanceId, request.text());
    }

    /** What the kept Word CV is reworded for, tied to no opportunity. */
    public record PositioningRequest(@Size(max = CvRewriteAiService.POSITIONING_MAX) String positioning) {
    }

    @Operation(summary = "The kept Word CV reworded for a positioning, paragraph by paragraph", description = "Tied to no opportunity")
    @PostMapping("/positioning/review")
    public KeptCvAiService.Review reviewPositioning(@Valid @RequestBody PositioningRequest request) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return keptCvs.reviewPositioning(SecurityUtils.getCurrentUserId(), freelanceId, request.positioning());
    }

    @Operation(summary = "The kept Word CV translated paragraph by paragraph, titles and lists too", description = "Names stay as they are")
    @PostMapping("/translate")
    public KeptCvAiService.Review translate(@RequestParam DocumentLanguage language) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return keptCvs.translate(SecurityUtils.getCurrentUserId(), freelanceId, language);
    }

    @Operation(summary = "The kept Word CV with the paragraphs kept written in, its layout kept", description = "No AI is asked")
    @PostMapping("/docx")
    public ResponseEntity<byte[]> docx(@Valid @RequestBody KeptRequest request) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        ActivityReportService.PdfFile file = keptCvs.docx(freelanceId, request.paragraphs());
        return PdfResponses.attachment(file.fileName(), PdfResponses.DOCX, file.content());
    }
}
