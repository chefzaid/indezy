package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/** The AI features: whether they can be used, the member's own key, and each feature. */
@RestController
@RequestMapping("/ai")
@RequiredArgsConstructor
@Tag(name = "AI", description = "Features using Claude, through Indezy's key within its limits or the member's own")
public class AiController {

    private final AiService ai;
    private final PostingAiService postings;
    private final MessageAiService messages;
    private final FitAiService fits;
    private final ChatAiService chats;
    private final OfferTriageAiService triage;
    private final RateAiService rates;
    private final AvailabilityAiService availability;
    private final ProspectionAiService prospection;
    private final NegotiationAiService negotiations;
    private final InterviewAiService interviews;
    private final ApplicationPackAiService packs;
    private final OfferBriefAiService briefs;
    private final SemanticSearchAiService semantic;
    private final ProfileImportAiService profileImports;
    private final AccessGuard accessGuard;

    /** A job posting pasted as text. */
    public record PostingRequest(@NotBlank @Size(max = PostingAiService.TEXT_MAX) String text) {

        @Override
        public String toString() {
            return "PostingRequest[]";
        }
    }

    /** A message to draft about one of the workspace's opportunities. */
    public record MessageRequest(@NotNull Long projectId, @NotNull MessageAiService.Kind kind, DocumentLanguage language,
                                 @Size(max = MessageAiService.NOTES_MAX) String notes) {

        @Override
        public String toString() {
            return "MessageRequest[projectId=" + projectId + ", kind=" + kind + "]";
        }
    }

    /** An opportunity to weigh against the profile, with what matters to the freelancer. */
    public record FitRequest(@NotNull Long projectId, DocumentLanguage language, @Size(max = FitAiService.PRIORITIES_MAX) String priorities) {

        @Override
        public String toString() {
            return "FitRequest[projectId=" + projectId + "]";
        }
    }

    /** A question about an opportunity. */
    public record Question(@NotBlank @Size(max = ChatAiService.QUESTION_MAX) String text) {

        @Override
        public String toString() {
            return "Question[]";
        }
    }

    @Operation(summary = "Whether AI can be used, through whose key, and this month's allowance")
    @GetMapping("/status")
    public AiDtos.Status status() {
        return ai.status(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Use the member's own Anthropic key, without Indezy's limits")
    @PutMapping("/key")
    public AiDtos.Status setKey(@Valid @RequestBody AiDtos.OwnKey key) {
        return ai.setOwnKey(SecurityUtils.getCurrentUserId(), key);
    }

    @Operation(summary = "Choose the model of some tasks for the member's own key", description = "Tasks left out keep the key's model or their own")
    @PutMapping("/key/models")
    public AiDtos.Status setTaskModels(@Valid @RequestBody AiDtos.TaskModels models) {
        return ai.setTaskModels(SecurityUtils.getCurrentUserId(), models);
    }

    @Operation(summary = "Go back to Indezy's key")
    @DeleteMapping("/key")
    public AiDtos.Status removeKey(@RequestParam(required = false) Long version) {
        return ai.removeOwnKey(SecurityUtils.getCurrentUserId(), version);
    }

    /** What the freelancer looks for, in their words. */
    public record BriefRequest(@NotBlank @Size(max = OfferBriefAiService.TEXT_MAX) String text) {

        // Spring MVC logs bodies through toString at DEBUG: never the text.
        @Override
        public String toString() {
            return "BriefRequest[length=" + (text == null ? 0 : text.length()) + "]";
        }
    }

    @Operation(summary = "Read what the freelancer looks for into the offer feed's filters")
    @PostMapping("/offer-brief")
    public OfferBriefAiService.Brief offerBrief(@Valid @RequestBody BriefRequest request) {
        accessGuard.requireWorkspace(null);
        return briefs.read(SecurityUtils.getCurrentUserId(), request.text());
    }

    /** A question to search the workspace's opportunities and notes by. */
    public record SearchRequest(@jakarta.validation.constraints.NotBlank @Size(max = SemanticSearchAiService.QUERY_MAX) String q) {

        // Spring MVC logs bodies through toString at DEBUG: never the question.
        @Override
        public String toString() {
            return "SearchRequest[length=" + (q == null ? 0 : q.length()) + "]";
        }
    }

    @Operation(summary = "Search the workspace's opportunities and journal notes by meaning",
        description = "The latest 200 opportunities and 300 notes, shortened, read by the AI; ten at most, each with why it fits")
    @PostMapping("/search")
    public List<SemanticSearchAiService.Hit> search(@Valid @RequestBody SearchRequest request) {
        Long workspace = accessGuard.requireWorkspace(null);
        return semantic.search(SecurityUtils.getCurrentUserId(), workspace, request.q());
    }

    @Operation(summary = "Read a job posting into the fields of a new opportunity")
    @PostMapping("/posting")
    public PostingAiService.Posting posting(@Valid @RequestBody PostingRequest request) {
        accessGuard.requireWorkspace(null);
        return postings.read(SecurityUtils.getCurrentUserId(), request.text());
    }

    private dev.swirlit.indezy.media.MalwareScanner malwareScanner;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMalwareScanner(dev.swirlit.indezy.media.MalwareScanner malwareScanner) {
        this.malwareScanner = malwareScanner;
    }

    @Operation(summary = "Read a CV (PDF or docx) into the profile's fields, to pick from; nothing is kept")
    @PostMapping(value = "/profile-import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProfileImportAiService.Reading profileImport(@RequestParam("file") MultipartFile file) throws IOException {
        accessGuard.requireWorkspace(null);
        if (file == null || file.isEmpty() || file.getSize() > ProfileImportAiService.FILE_MAX_BYTES) {
            throw new IllegalArgumentException("A CV of 10 MB at most");
        }
        byte[] bytes = file.getBytes();
        scanUpload(bytes);
        return profileImports.read(SecurityUtils.getCurrentUserId(), file.getOriginalFilename(), bytes);
    }

    @Operation(summary = "The text of a job posting saved as a PDF, to check before reading it", description = "No AI: 5 MB and 10 pages at most")
    @PostMapping(value = "/posting/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PostingAiService.PdfText postingPdf(@RequestParam("file") MultipartFile file) throws IOException {
        accessGuard.requireWorkspace(null);
        if (file == null || file.isEmpty() || file.getSize() > PostingAiService.PDF_MAX_BYTES) {
            throw new IllegalArgumentException("A PDF of 5 MB at most");
        }
        byte[] bytes = file.getBytes();
        scanUpload(bytes);
        return PostingAiService.pdfText(bytes);
    }

    private void scanUpload(byte[] bytes) {
        if (malwareScanner != null) {
            malwareScanner.scan(bytes).ifPresent(sig -> {
                throw new IllegalArgumentException(dev.swirlit.indezy.media.MalwareScanner.refusal(sig));
            });
        }
    }

    @Operation(summary = "Weigh an opportunity against the profile: fit, pros and cons, soft criteria, questions, rate")
    @PostMapping("/fit")
    public FitAiService.Fit fit(@Valid @RequestBody FitRequest request) {
        accessGuard.requireProject(request.projectId());
        return fits.weigh(SecurityUtils.getCurrentUserId(), request.projectId(),
            request.language() == null ? DocumentLanguage.FR : request.language(), request.priorities());
    }

    @Operation(summary = "Prepare the rate negotiation of an opportunity: counter-offer, walk-away rate, the ESN's margin, arguments")
    @PostMapping("/negotiation/{projectId}")
    public NegotiationAiService.Preparation negotiation(@PathVariable Long projectId, @RequestParam(required = false) DocumentLanguage language) {
        accessGuard.requireProject(projectId);
        return negotiations.prepare(SecurityUtils.getCurrentUserId(), projectId, language == null ? DocumentLanguage.FR : language);
    }

    @Operation(summary = "Prepare the next interview of an opportunity: likely questions with hints, a two-minute pitch, questions to ask")
    @PostMapping("/interview/{projectId}")
    public InterviewAiService.Preparation interview(@PathVariable Long projectId, @RequestParam(required = false) DocumentLanguage language) {
        accessGuard.requireProject(projectId);
        return interviews.prepare(SecurityUtils.getCurrentUserId(), projectId, language == null ? DocumentLanguage.FR : language);
    }

    /** The debrief of an interview, as the freelancer wrote it. */
    public record DebriefRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = InterviewAiService.DEBRIEF_MAX) String notes) {

        @Override
        public String toString() {
            return "DebriefRequest[" + (notes == null ? 0 : notes.length()) + " characters]";
        }
    }

    @Operation(summary = "Turn an interview's debrief into what comes next: its likely outcome, the next round, next steps and a thank-you message")
    @PostMapping("/interview/{projectId}/debrief")
    public InterviewAiService.Debrief debrief(@PathVariable Long projectId, @RequestParam(required = false) DocumentLanguage language,
                                              @Valid @RequestBody DebriefRequest request) {
        accessGuard.requireProject(projectId);
        return interviews.debrief(SecurityUtils.getCurrentUserId(), projectId, request.notes(), language == null ? DocumentLanguage.FR : language);
    }

    @Operation(summary = "Draft a message about an opportunity: an application, a follow-up, a thank-you or a decline")
    @PostMapping("/message")
    public MessageAiService.Draft message(@Valid @RequestBody MessageRequest request) {
        accessGuard.requireProject(request.projectId());
        return messages.draft(SecurityUtils.getCurrentUserId(), request.projectId(), request.kind(),
            request.language() == null ? DocumentLanguage.FR : request.language(), request.notes());
    }

    /** A message to polish. */
    public record PolishRequest(@Size(max = MessageAiService.POLISH_SUBJECT_MAX) String subject,
                                @NotBlank @Size(max = MessageAiService.POLISH_BODY_MAX) String body, MessageAiService.Tone tone) {

        // Spring MVC logs bodies through toString at DEBUG: never the message.
        @Override
        public String toString() {
            return "PolishRequest[tone=" + tone + "]";
        }
    }

    @Operation(summary = "Polish a message before sending it: spelling and grammar, and the tone asked, its variables kept")
    @PostMapping("/polish")
    public MessageAiService.Draft polish(@Valid @RequestBody PolishRequest request) {
        accessGuard.requireWorkspace(null);
        return messages.polish(SecurityUtils.getCurrentUserId(), request.subject(), request.body(),
            request.tone() == null ? MessageAiService.Tone.KEEP : request.tone());
    }

    @Operation(summary = "The AI conversation about an opportunity, oldest first")
    @GetMapping("/chat/{projectId}")
    public List<ChatAiService.Turn> chat(@PathVariable Long projectId) {
        accessGuard.requireProject(projectId);
        return chats.history(projectId);
    }

    @Operation(summary = "Ask the AI about an opportunity; the question and the answer are kept with it")
    @PostMapping("/chat/{projectId}")
    public List<ChatAiService.Turn> ask(@PathVariable Long projectId, @Valid @RequestBody Question question) {
        accessGuard.requireProject(projectId);
        return chats.ask(SecurityUtils.getCurrentUserId(), projectId, question.text());
    }

    @Operation(summary = "Clear the AI conversation about an opportunity")
    @DeleteMapping("/chat/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearChat(@PathVariable Long projectId) {
        accessGuard.requireProject(projectId);
        chats.clear(projectId);
    }

    /** An opportunity being written, to suggest a rate for. */
    public record RateRequest(@Size(max = 300) String role, @Size(max = 1_000) String techStack, WorkMode workMode,
                              @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(31) Integer remoteDaysPerMonth,
                              @Size(max = 300) String place,
                              @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(120) Integer durationInMonths,
                              @Size(max = RateAiService.TEXT_MAX) String description,
                              DocumentLanguage language) {

        // Spring MVC logs bodies through toString at DEBUG: never the description.
        @Override
        public String toString() {
            return "RateRequest[workMode=" + workMode + "]";
        }
    }

    @Operation(summary = "Suggest the daily rate to ask for an opportunity being written, from the profile and the market")
    @PostMapping("/rate")
    public RateAiService.Suggestion rate(@Valid @RequestBody RateRequest request) {
        accessGuard.requireWorkspace(null);
        return rates.suggest(SecurityUtils.getCurrentUserId(), new RateAiService.Mission(request.role(), request.techStack(), request.workMode(),
            request.remoteDaysPerMonth(), request.place(), request.durationInMonths(), request.description()),
            request.language() == null ? DocumentLanguage.FR : request.language());
    }

    @Operation(summary = "Draft the announcement of the next availability: a LinkedIn post and a network post, nothing posted")
    @PostMapping("/availability")
    public AvailabilityAiService.Announcement availability(@RequestParam(required = false) DocumentLanguage language) {
        return availability.draft(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null),
            language == null ? DocumentLanguage.FR : language);
    }

    /** The shared prospection message and the contacts to write each one for. */
    public record ProspectionRequest(@jakarta.validation.constraints.Size(max = 200) String subject,
                                     @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 20_000) String body,
                                     @jakarta.validation.constraints.NotEmpty
                                     @jakarta.validation.constraints.Size(max = ProspectionAiService.MAX_CONTACTS)
                                     List<@jakarta.validation.constraints.NotNull Long> contactIds,
                                     DocumentLanguage language) {

        public ProspectionRequest {
            contactIds = contactIds == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(contactIds));
        }
    }

    @Operation(summary = "Write each ticked contact's own prospection email from the shared one; nothing sent",
        description = "20 contacts at most, among those the workspace may write to")
    @PostMapping("/prospection/messages")
    public List<ProspectionAiService.Written> prospection(@Valid @RequestBody ProspectionRequest request) {
        return prospection.write(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), request.subject(), request.body(),
            request.contactIds(), request.language() == null ? DocumentLanguage.FR : request.language());
    }

    @Operation(summary = "Prepare the application to a feed offer: the channel's message, screening answers and a rate to propose")
    @PostMapping("/offers/{offerId}/pack")
    public ApplicationPackAiService.Draft pack(@PathVariable Long offerId,
                                               @RequestParam(defaultValue = "ESN_EMAIL") ApplicationPackAiService.Channel channel,
                                               @RequestParam(required = false) DocumentLanguage language) {
        return packs.pack(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), offerId, channel,
            language == null ? DocumentLanguage.FR : language);
    }

    @Operation(summary = "Prepare the application pack for a pipeline opportunity: channel message, screening answers and rate proposal")
    @PostMapping("/projects/{projectId}/pack")
    public ApplicationPackAiService.Draft packProject(@PathVariable Long projectId,
                                                      @RequestParam(defaultValue = "ESN_EMAIL") ApplicationPackAiService.Channel channel,
                                                      @RequestParam(required = false) DocumentLanguage language) {
        accessGuard.requireProject(projectId);
        return packs.packProject(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), projectId, channel,
            language == null ? DocumentLanguage.FR : language);
    }

    @Operation(summary = "The AI verdict kept on a feed offer for the workspace", description = "204 when none was asked yet")
    @GetMapping("/offers/{offerId}/verdict")
    public ResponseEntity<OfferTriageAiService.Verdict> verdict(@PathVariable Long offerId) {
        return triage.stored(accessGuard.requireWorkspace(null), offerId).map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Ask the AI whether a feed offer is worth applying to, and its deal-breakers")
    @PostMapping("/offers/{offerId}/verdict")
    public OfferTriageAiService.Verdict triage(@PathVariable Long offerId, @RequestParam(required = false) DocumentLanguage language) {
        return triage.triage(SecurityUtils.getCurrentUserId(), accessGuard.requireWorkspace(null), offerId,
            language == null ? DocumentLanguage.FR : language);
    }
}
