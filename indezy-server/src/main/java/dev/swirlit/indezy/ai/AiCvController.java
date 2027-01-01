package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.controller.PdfResponses;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/** AI tailored dossier and CV rewriting endpoints under {@code /ai}. */
@RestController
@RequestMapping("/ai")
@RequiredArgsConstructor
@Tag(name = "AI", description = "Features using Claude, through Indezy's key within its limits or the member's own")
public class AiCvController {

    private final DossierAiService dossiers;
    private final CvRewriteAiService cvRewrites;
    private final AccessGuard accessGuard;

    /** One block of the CV to refine, its locked phrases kept as written. */
    public record RefineRequest(@NotBlank @Size(max = CvRewriteAiService.REFINE_TEXT_MAX) String text,
                                @NotNull CvRewriteAiService.Refinement refinement, @Size(max = CvRewriteAiService.FOCUS_MAX) String focus,
                                @Size(max = CvRewriteAiService.LOCKED_MAX) List<@Size(max = CvRewriteAiService.LOCKED_LENGTH) String> locked,
                                @Size(max = CvRewriteAiService.ANSWER_MAX) String answer, DocumentLanguage language) {

        public RefineRequest {
            locked = locked == null ? List.of() : List.copyOf(locked.stream().filter(Objects::nonNull).toList());
        }
    }

    /** A block of the CV as it reads in the review. */
    public record QuestionBlock(@NotBlank @Size(max = CvRewriteAiService.BLOCK_KEY_MAX) String key,
                                @NotBlank @Size(max = CvRewriteAiService.REFINE_TEXT_MAX) String text) {
    }

    /** The blocks to ask impact questions on. */
    public record QuestionsRequest(@NotEmpty @Size(max = CvRewriteAiService.QUESTION_BLOCKS_MAX) List<@Valid @NotNull QuestionBlock> blocks,
                                   DocumentLanguage language) {

        public QuestionsRequest {
            blocks = blocks == null ? List.of() : List.copyOf(blocks.stream().filter(Objects::nonNull).toList());
        }
    }

    /** What the whole CV is rewritten for: a positioning (a target role) and a style. */
    public record CvRewriteRequest(@Size(max = CvRewriteAiService.POSITIONING_MAX) String positioning, CvRewriteAiService.Style style,
                                   DocumentLanguage language, Boolean fromFile) {
    }

    @Operation(summary = "The dossier de compétences tailored to an opportunity, as a PDF",
        description = "Its summary, skill order and mission descriptions reworded for the opportunity; named or anonymized, in French or English")
    @PostMapping("/dossier/{projectId}")
    public ResponseEntity<byte[]> dossier(@PathVariable Long projectId, @RequestParam(defaultValue = "NAMED") DossierLayout layout,
                                          @RequestParam(defaultValue = "FR") DocumentLanguage language) {
        accessGuard.requireProject(projectId);
        Long freelanceId = accessGuard.requireWorkspace(null);
        return PdfResponses.attachment(dossiers.pdf(SecurityUtils.getCurrentUserId(), freelanceId, projectId, layout, language));
    }

    @Operation(summary = "The dossier tailored to an opportunity, block by block before and after, to review before rendering it",
        description = "Render the blocks kept with POST /ai/cv/pdf")
    @PostMapping("/dossier/{projectId}/review")
    public CvRewriteAiService.CvRewrite reviewDossier(@PathVariable Long projectId, @RequestParam(defaultValue = "FR") DocumentLanguage language,
                                                      @RequestParam(defaultValue = "false") boolean fromFile) {
        accessGuard.requireProject(projectId);
        Long freelanceId = accessGuard.requireWorkspace(null);
        return dossiers.reviewProject(SecurityUtils.getCurrentUserId(), freelanceId, projectId, language, fromFile);
    }

    @Operation(summary = "The dossier tailored to a feed offer, block by block, the offer left out of the pipeline",
        description = "Render the blocks kept with POST /ai/cv/pdf")
    @PostMapping("/offers/{offerId}/dossier/review")
    public CvRewriteAiService.CvRewrite reviewOfferDossier(@PathVariable Long offerId, @RequestParam(defaultValue = "FR") DocumentLanguage language,
                                                           @RequestParam(defaultValue = "false") boolean fromFile) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return dossiers.reviewOffer(SecurityUtils.getCurrentUserId(), freelanceId, offerId, language, fromFile);
    }

    @Operation(summary = "The dossier tailored to a job posting pasted as text, block by block", description = "Nothing is kept")
    @PostMapping("/dossier/posting/review")
    public CvRewriteAiService.CvRewrite reviewPostingDossier(@RequestParam(defaultValue = "FR") DocumentLanguage language,
                                                             @RequestParam(defaultValue = "false") boolean fromFile,
                                                             @Valid @RequestBody AiController.PostingRequest request) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return dossiers.reviewPosting(SecurityUtils.getCurrentUserId(), freelanceId, request.text(), language, fromFile);
    }

    @Operation(summary = "Refine one block of the CV: shorter, more technical, plainer, translated, or bringing something out",
        description = "Refused with 409 when the AI changed a locked phrase")
    @PostMapping("/cv/refine")
    public CvRewriteAiService.Refined refineCv(@Valid @RequestBody RefineRequest request) {
        accessGuard.requireWorkspace(null);
        return new CvRewriteAiService.Refined(cvRewrites.refine(SecurityUtils.getCurrentUserId(), request.text(), request.refinement(),
            request.focus(), request.answer(), request.locked(), request.language() == null ? DocumentLanguage.FR : request.language()));
    }

    @Operation(summary = "Questions on the CV's vague blocks, for the freelancer to answer with facts they know",
        description = "At most five, one per block; the AI never suggests the answer. Weave an answer in with POST /ai/cv/refine (WEAVE)")
    @PostMapping("/cv/questions")
    public List<CvRewriteAiService.Question> cvQuestions(@Valid @RequestBody QuestionsRequest request) {
        accessGuard.requireWorkspace(null);
        return cvRewrites.questions(SecurityUtils.getCurrentUserId(), request.blocks().stream()
            .map(block -> new CvRewriteAiService.BlockText(block.key(), block.text())).toList(),
            request.language() == null ? DocumentLanguage.FR : request.language());
    }

    @Operation(summary = "The dossier de compétences tailored to a feed offer, as a PDF, without adding the offer to the pipeline",
        description = "Its summary, skill order and mission descriptions reworded for the offer; named or anonymized, in French or English")
    @PostMapping("/offers/{offerId}/dossier")
    public ResponseEntity<byte[]> offerDossier(@PathVariable Long offerId, @RequestParam(defaultValue = "NAMED") DossierLayout layout,
                                               @RequestParam(defaultValue = "FR") DocumentLanguage language) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return PdfResponses.attachment(dossiers.offerPdf(SecurityUtils.getCurrentUserId(), freelanceId, offerId, layout, language));
    }

    @Operation(summary = "The dossier de compétences tailored to a job posting pasted as text, as a PDF", description = "Nothing is kept")
    @PostMapping("/dossier/posting")
    public ResponseEntity<byte[]> postingDossier(@RequestParam(defaultValue = "NAMED") DossierLayout layout,
                                                 @RequestParam(defaultValue = "FR") DocumentLanguage language,
                                                 @Valid @RequestBody AiController.PostingRequest request) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return PdfResponses.attachment(dossiers.postingPdf(SecurityUtils.getCurrentUserId(), freelanceId, request.text(), layout, language));
    }

    @Operation(summary = "Rewrite the whole CV for a positioning and a style, tied to no opportunity",
        description = "The headline, summary, skill order, won missions' and past positions' descriptions, each before and after, to review")
    @PostMapping("/cv/rewrite")
    public CvRewriteAiService.CvRewrite rewriteCv(@Valid @RequestBody CvRewriteRequest request) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return cvRewrites.rewrite(SecurityUtils.getCurrentUserId(), freelanceId, request.positioning(), request.style(),
            request.language() == null ? DocumentLanguage.FR : request.language(), Boolean.TRUE.equals(request.fromFile()));
    }

    @Operation(summary = "The dossier de compétences with the reviewed rewriting, as a PDF or an editable Word document",
        description = "No AI is asked; named or anonymized; format=DOCX for a .docx file")
    @PostMapping("/cv/pdf")
    public ResponseEntity<byte[]> rewrittenCv(@RequestParam(defaultValue = "NAMED") DossierLayout layout,
                                              @RequestParam(defaultValue = "FR") DocumentLanguage language,
                                              @RequestParam(defaultValue = "PDF") DossierFormat format,
                                              @Valid @RequestBody CvRewriteAiService.Reviewed reviewed) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        return PdfResponses.document(cvRewrites.file(SecurityUtils.getCurrentUserId(), freelanceId,
            new CvRewriteAiService.Rendering(layout, language, format), reviewed));
    }

    @Operation(summary = "Write the approved headline, summary and past positions' descriptions to the profile")
    @PutMapping("/cv/profile")
    public ResponseEntity<Void> approveCv(@Valid @RequestBody CvRewriteAiService.Approved approved) {
        Long freelanceId = accessGuard.requireWorkspace(null);
        cvRewrites.approve(SecurityUtils.getCurrentUserId(), freelanceId, approved);
        return ResponseEntity.noContent().build();
    }
}
