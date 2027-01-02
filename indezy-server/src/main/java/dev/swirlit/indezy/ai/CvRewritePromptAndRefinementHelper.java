package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.ai.CvRewriteAiService.BlockText;
import dev.swirlit.indezy.ai.CvRewriteAiService.Question;
import dev.swirlit.indezy.ai.CvRewriteAiService.Questions;
import dev.swirlit.indezy.ai.CvRewriteAiService.Refined;
import dev.swirlit.indezy.ai.CvRewriteAiService.Refinement;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.enums.DocumentLanguage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Impact-question generation and single-block refinement helpers extracted from {@link CvRewriteAiService}.
 */
final class CvRewritePromptAndRefinementHelper {

    private static final int QUESTION_MAX = 300;
    private static final long REFINE_TOKENS = 2_000;
    private static final String QUESTIONS_SYSTEM = """
        You read blocks of a French freelance IT consultant's CV (dossier de compétences) and find the vague ones: a claim
        without its scale, a result without its measure, a migration without what it changed. For at most five of them, ask
        the freelancer one short question each that would let them add a fact they know (how many users, services or
        people, what gain in time, cost or latency, what scope), only about what the block states. Never suggest a figure
        or an answer. Ask in the language asked, plainly. Skip blocks that are already precise.""";
    private static final String REFINE_SYSTEM = """
        You refine one block of a French freelance IT consultant's CV (dossier de compétences) as asked. Reword only what the
        block says: never add a skill, a tool, a figure, a client, a date, a responsibility or a result that is not written in
        it, or in the freelancer's answer when one is given. Keep every phrase given as locked exactly as written. Write in the language asked, in the third person or without a
        subject as French dossiers do, plainly, without superlatives. Answer with the block's new text only.""";

    private final AiService ai;

    CvRewritePromptAndRefinementHelper(AiService ai) {
        this.ai = ai;
    }

    List<Question> questions(Long userId, List<BlockText> blocks, DocumentLanguage language) {
        List<BlockText> given = blocks.stream()
            .filter(block -> block != null && block.key() != null && block.text() != null && !block.text().isBlank())
            .limit(CvRewriteAiService.QUESTION_BLOCKS_MAX).toList();
        if (given.isEmpty()) {
            return List.of();
        }
        StringBuilder context = new StringBuilder("Answer in ").append(language == DocumentLanguage.EN ? "English" : "French").append(".\n");
        given.forEach(block -> context.append("<block key=\"").append(block.key().strip()).append("\">\n").append(block.text().strip())
            .append("\n</block>\n"));
        Questions asked = ai.structured(userId, AiFeature.DOSSIER, QUESTIONS_SYSTEM, context.toString(), Questions.class, REFINE_TOKENS,
            OutputConfig.Effort.LOW);
        Set<String> keys = given.stream().map(block -> block.key().strip()).collect(Collectors.toSet());
        Map<String, Question> byKey = new LinkedHashMap<>();
        asked.questions().stream().filter(question -> question.key() != null && keys.contains(question.key().strip()))
            .map(question -> new Question(question.key().strip(),
                CvRewritePromptHelper.cut(CvRewritePromptHelper.clean(question.question()), QUESTION_MAX)))
            .filter(question -> question.question() != null).forEach(question -> byKey.putIfAbsent(question.key(), question));
        return byKey.values().stream().limit(CvRewriteAiService.QUESTIONS_MAX).toList();
    }

    String refine(Long userId, String text, Refinement refinement, String focus, String answer,
                  List<String> locked, DocumentLanguage language) {
        List<String> kept = locked == null ? List.of() : locked.stream().filter(Objects::nonNull).map(String::strip)
            .filter(phrase -> !phrase.isEmpty() && phrase.length() <= CvRewriteAiService.LOCKED_LENGTH && text.contains(phrase))
            .distinct().limit(CvRewriteAiService.LOCKED_MAX).toList();
        String context = refineContext(text, refinement, focus, kept, language);
        String told = Objects.toString(answer, "").strip();
        if (refinement == Refinement.WEAVE && !told.isEmpty()) {
            context += "<answer>\n" + told.substring(0, Math.min(told.length(), CvRewriteAiService.ANSWER_MAX)) + "\n</answer>\n";
        }
        Refined refined = ai.structured(userId, AiFeature.DOSSIER, REFINE_SYSTEM, context,
            Refined.class, REFINE_TOKENS, OutputConfig.Effort.LOW);
        String result = CvRewritePromptHelper.cut(CvRewritePromptHelper.clean(refined.text()), CvRewriteAiService.REFINE_TEXT_MAX);
        if (result == null || kept.stream().anyMatch(phrase -> !result.contains(phrase))) {
            throw new InvalidStateException("The AI changed a locked phrase: refine the block again or edit it by hand");
        }
        return result;
    }

    static String refineContext(String text, Refinement refinement, String focus, List<String> locked, DocumentLanguage language) {
        String english = language == DocumentLanguage.EN ? "English" : "French";
        String target = Objects.toString(focus, "").strip();
        String asked = switch (refinement == null ? Refinement.SHORTER : refinement) {
            case SHORTER -> "Make it shorter, keeping the facts that matter most.";
            case TECHNICAL -> "Make it more technical: bring out the stacks, architecture and practices it names.";
            case PLAIN -> "Use less jargon: plain words a non-technical client understands.";
            case TRANSLATE -> "Translate it into " + english + ", keeping its meaning and its technical terms.";
            case WEAVE -> "Weave the freelancer's answer below into the block, plainly, adding nothing else.";
            case HIGHLIGHT -> "Bring out " +
                (target.isEmpty() ? "what matters most" : target.substring(0, Math.min(target.length(), CvRewriteAiService.FOCUS_MAX))) +
                ", only where the block states it.";
        };
        StringBuilder context = new StringBuilder("Answer in ").append(english).append(".\n").append(asked).append("\n<block>\n")
            .append(text.strip()).append("\n</block>\n");
        if (!locked.isEmpty()) {
            context.append("<locked>\n");
            locked.forEach(phrase -> context.append("- ").append(phrase).append('\n'));
            context.append("</locked>\n");
        }
        return context.toString();
    }
}
