package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.ProfileCv;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.pdf.DocxParagraphs;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.DossierService;
import dev.swirlit.indezy.service.ProfileCvService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The freelancer's own Word CV, kept in the profile, tailored to an opportunity, a feed offer or a pasted posting in place (see
 * docs/features.md#ai-features): its longer paragraphs (a summary, a mission's description) reworded by the AI, or all
 * of its text translated, each shown before and after, then written back into the same file, its layout kept. The AI never reads the author's name,
 * contact details, clients or employers: each is a mark it keeps, put back afterwards, and a paragraph holding an email
 * address, a phone number or a link is left out. A rewording that drops or adds a mark or a number is not offered.
 */
@Service
@RequiredArgsConstructor
public class KeptCvAiService {

    /** Shorter paragraphs are titles, dates or lists: left as they are. */
    static final int PARAGRAPH_MIN = 60;
    public static final int PARAGRAPH_MAX = 2_000;
    static final int PARAGRAPHS_MAX = 60;
    static final int TEXT_MAX = 12_000;
    /** A translation takes every paragraph with a letter in it, titles and lists too, up to these. */
    static final int TRANSLATED_MAX = 400;
    static final int TRANSLATED_TEXT_MAX = 24_000;
    public static final int CHANGES_MAX = TRANSLATED_MAX;
    private static final long MAX_TOKENS = 10_000;
    private static final long TRANSLATION_MAX_TOKENS = 16_000;
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern MARK = Pattern.compile("⟦\\d++⟧");
    private static final Pattern NUMBER = Pattern.compile("\\d++");
    private static final String SYSTEM = """
        You tailor a French freelance IT consultant's own CV, a Word document, to one mission they apply to or to the
        positioning they aim for, paragraph by paragraph. Reword only what each paragraph says: never add a skill, a tool, a figure, a client, a responsibility or a
        result it does not state. Bring out what matters for the mission. Keep each paragraph in its own language, about its
        length, plainly, without superlatives. A mark such as ⟦1⟧ stands for a name: keep each mark of a paragraph exactly as
        written and add none. Give only the paragraphs worth rewording for it.""";
    private static final String TRANSLATION_SYSTEM = """
        You translate a French freelance IT consultant's own CV, a Word document, paragraph by paragraph, into the language
        asked, as a native professional would write a CV in it. Translate each paragraph faithfully and completely: keep its
        meaning, its numbers and dates, and the names of tools, technologies and certifications as they are; add nothing. A
        mark such as ⟦1⟧ stands for a name: keep each mark of a paragraph exactly as written and add none. Give every
        paragraph given, each once.""";

    private final AiService ai;
    private final DossierAiService dossierAi;
    private final DossierService dossiers;
    private final ProfileCvService cvFiles;

    /** A paragraph the AI reworded, by its number. */
    public record Rewritten(@JsonPropertyDescription("The paragraph's number as given") int number,
                           @JsonPropertyDescription("The paragraph reworded for the mission, every mark of it kept") String text) {
    }

    /** What the AI proposes. */
    public record Rewriting(@JsonPropertyDescription("Only the paragraphs worth rewording, each once") List<Rewritten> paragraphs) {

        public Rewriting {
            paragraphs = paragraphs == null ? List.of() : List.copyOf(paragraphs.stream().filter(Objects::nonNull).toList());
        }
    }

    /** A paragraph of the file, by its number in it, as it is and as proposed. */
    public record Change(int number, String before, String after) {
    }

    /**
     * The file's name, the paragraphs the AI reworded or translated, in the file's order, and whether the file held more
     * than one request takes (the rest left as it is).
     */
    public record Review(String fileName, List<Change> changes, boolean cut) {

        public Review {
            changes = List.copyOf(changes);
        }
    }

    /** A paragraph to write back: its number, its text as reviewed (checked against the file) and the text kept. */
    public record Kept(@PositiveOrZero int number, @NotNull @Size(max = PARAGRAPH_MAX) String before,
                       @NotBlank @Size(max = PARAGRAPH_MAX) String text) {

        // The CV's text stays out of logs.
        @Override
        public String toString() {
            return "Kept[number=" + number + "]";
        }
    }

    /** The kept Word CV reworded for an opportunity of the workspace. */
    public Review reviewProject(Long userId, Long freelanceId, Long projectId) {
        return review(userId, freelanceId, dossierAi.projectTarget(projectId));
    }

    /** The kept Word CV reworded for a feed offer, the offer left out of the pipeline. */
    public Review reviewOffer(Long userId, Long freelanceId, Long offerId) {
        return review(userId, freelanceId, dossierAi.offerTarget(offerId));
    }

    /** The kept Word CV reworded for a job posting pasted as text or read from its PDF; nothing is kept. */
    public Review reviewPosting(Long userId, Long freelanceId, String text) {
        return review(userId, freelanceId, DossierAiService.Target.posting(text));
    }

    /** The kept Word CV reworded for a positioning (a role, a stack, a seniority), tied to no opportunity. */
    public Review reviewPositioning(Long userId, Long freelanceId, String positioning) {
        String aim = Objects.toString(positioning, "").strip();
        return ask(userId, freelanceId, Selection.REWORDING, SYSTEM, MAX_TOKENS,
            "<positioning>" + (aim.isEmpty() ? "as the CV stands, clearer" : aim.substring(0, Math.min(aim.length(), CvRewriteAiService.POSITIONING_MAX))) +
                "</positioning>\n", "This Word CV has no paragraph long enough to reword");
    }

    /**
     * The kept Word CV translated into {@code language} paragraph by paragraph, titles and lists too, to review before
     * writing the file; names and contact lines stay as they are.
     */
    public Review translate(Long userId, Long freelanceId, DocumentLanguage language) {
        return ask(userId, freelanceId, Selection.TRANSLATION, TRANSLATION_SYSTEM, TRANSLATION_MAX_TOKENS,
            "Translate into " + (language == DocumentLanguage.EN ? "English" : "French") + ".\n", "This Word CV has no text to translate");
    }

    private Review review(Long userId, Long freelanceId, DossierAiService.Target target) {
        return ask(userId, freelanceId, Selection.REWORDING, SYSTEM, MAX_TOKENS, DossierAiService.missionContext(target),
            "This Word CV has no paragraph long enough to reword");
    }

    /** The paragraphs chosen sent after {@code head}, the faithful answers coming back as changes; {@code none} said when none is chosen. */
    private Review ask(Long userId, Long freelanceId, Selection selection, String system, long maxTokens, String head, String none) {
        ProfileCv cv = wordCv(freelanceId);
        List<String> paragraphs = DocxParagraphs.read(cv.getContent());
        Masks masks = new Masks(CvRewriteAiService.terms(dossiers.dossier(userId, freelanceId, DossierLayout.NAMED)));
        Candidates chosen = candidates(paragraphs, masks, selection);
        Map<Integer, String> masked = chosen.masked();
        if (masked.isEmpty()) {
            throw new InvalidStateException(none);
        }
        StringBuilder context = new StringBuilder(head).append("<cv>\n");
        masked.forEach((number, text) -> context.append('[').append(number).append("] ").append(text.replace('\n', ' ')).append('\n'));
        Rewriting rewriting = ai.structured(userId, AiFeature.DOSSIER, system, context.append("</cv>\n").toString(), Rewriting.class,
            maxTokens, OutputConfig.Effort.LOW);
        Map<Integer, Change> changes = new TreeMap<>();
        for (Rewritten rewritten : rewriting.paragraphs()) {
            String before = masked.get(rewritten.number());
            String after = before == null || rewritten.text() == null ? "" : rewritten.text().strip();
            if (!after.isEmpty() && !after.equals(before) && faithful(before, after)) {
                changes.putIfAbsent(rewritten.number(), new Change(rewritten.number(), paragraphs.get(rewritten.number()), masks.unmask(after)));
            }
        }
        return new Review(cv.getFileName(), List.copyOf(changes.values()), chosen.cut());
    }

    /**
     * The kept Word CV with the paragraphs kept written in, named after it; refused when a paragraph no longer reads as
     * reviewed (the file was replaced since).
     */
    public ActivityReportService.PdfFile docx(Long freelanceId, List<Kept> kept) {
        ProfileCv cv = wordCv(freelanceId);
        List<String> paragraphs = DocxParagraphs.read(cv.getContent());
        Map<Integer, String> texts = new LinkedHashMap<>();
        for (Kept paragraph : kept) {
            if (paragraph.number() >= paragraphs.size() || !paragraphs.get(paragraph.number()).equals(paragraph.before())) {
                throw new InvalidStateException("Your kept CV changed since it was reworded: reword it again");
            }
            texts.put(paragraph.number(), paragraph.text().strip());
        }
        String name = cv.getFileName();
        String base = name.substring(0, name.toLowerCase(Locale.ROOT).lastIndexOf(".docx"));
        return new ActivityReportService.PdfFile(base + "-tailored.docx", DocxParagraphs.rewrite(cv.getContent(), texts));
    }

    private ProfileCv wordCv(Long freelanceId) {
        ProfileCv cv = cvFiles.file(freelanceId);
        if (cv.getFileName() == null || !cv.getFileName().toLowerCase(Locale.ROOT).endsWith(".docx")) {
            throw new InvalidStateException("Only a kept Word (.docx) CV is reworded in place");
        }
        return cv;
    }

    /** How paragraphs are chosen: the shortest sent, how many at most and how much text in all. */
    record Selection(int shortest, int count, int total) {

        /** Prose only: a summary, a mission described in sentences. */
        static final Selection REWORDING = new Selection(PARAGRAPH_MIN, PARAGRAPHS_MAX, TEXT_MAX);
        /** Every paragraph with a letter, titles and lists too. */
        static final Selection TRANSLATION = new Selection(1, TRANSLATED_MAX, TRANSLATED_TEXT_MAX);
    }

    /** The paragraphs chosen, by number, their names masked, and whether a limit left some out. */
    record Candidates(Map<Integer, String> masked, boolean cut) {
    }

    /**
     * The paragraphs the AI may reword or translate, by number, their names masked: at least as long as the selection
     * asks and holding a letter, short enough to be one block, without an email address, phone number or link; the first
     * ones up to the selection's count and total.
     */
    static Candidates candidates(List<String> paragraphs, Masks masks, Selection selection) {
        Map<Integer, String> masked = new LinkedHashMap<>();
        int total = 0;
        for (int number = 0; number < paragraphs.size(); number++) {
            String text = paragraphs.get(number).strip();
            if (text.length() < selection.shortest() || text.length() > PARAGRAPH_MAX || !LETTER.matcher(text).find() ||
                CvRewriteAiService.CONTACT.matcher(text).find()) {
                continue;
            }
            if (masked.size() >= selection.count() || total + text.length() > selection.total()) {
                return new Candidates(masked, true);
            }
            total += text.length();
            masked.put(number, masks.mask(paragraphs.get(number)));
        }
        return new Candidates(masked, false);
    }

    /**
     * Whether a rewording keeps to its paragraph: the same marks, no number it lacks, no email address, phone number or
     * link, and no more than twice as long.
     */
    static boolean faithful(String before, String after) {
        return found(MARK, after).equals(found(MARK, before)) && numbers(before).containsAll(numbers(after)) &&
            !CvRewriteAiService.CONTACT.matcher(after).find() && after.length() <= Math.max(2 * before.length(), PARAGRAPH_MIN);
    }

    /** The numbers a text states, its marks aside. */
    private static Set<String> numbers(String text) {
        return found(NUMBER, MARK.matcher(text).replaceAll(" "));
    }

    private static Set<String> found(Pattern pattern, String text) {
        return pattern.matcher(text).results().map(MatchResult::group).collect(Collectors.toSet());
    }

    /** The names a CV's paragraphs hold, each replaced by a mark such as ⟦1⟧ and put back from it. */
    static final class Masks {

        private final Pattern names;
        private final Map<String, String> marks = new HashMap<>();
        private final List<String> named = new ArrayList<>();

        Masks(List<String> terms) {
            String alternatives = terms.stream().filter(Objects::nonNull).filter(term -> !term.isBlank())
                .sorted(Comparator.comparingInt(String::length).reversed()).map(Pattern::quote).collect(Collectors.joining("|"));
            names = alternatives.isEmpty() ? null :
                Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + alternatives + ")(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }

        String mask(String text) {
            return names == null ? text : names.matcher(text).replaceAll(match -> Matcher.quoteReplacement(mark(match.group())));
        }

        private String mark(String name) {
            return marks.computeIfAbsent(name, unused -> {
                named.add(name);
                return "⟦" + named.size() + "⟧";
            });
        }

        String unmask(String text) {
            return MARK.matcher(text).replaceAll(match -> {
                int index = Integer.parseInt(match.group().substring(1, match.group().length() - 1)) - 1;
                return Matcher.quoteReplacement(index >= 0 && index < named.size() ? named.get(index) : match.group());
            });
        }
    }
}
