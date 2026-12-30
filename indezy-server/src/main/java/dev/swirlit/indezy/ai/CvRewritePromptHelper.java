package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.DossierService;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Pure prompt construction, PII redaction, and dossier rewrite application helpers for {@link CvRewriteAiService}.
 */
final class CvRewritePromptHelper {

    private static final String HIDDEN = "[…]";
    static final Pattern CONTACT = Pattern.compile("[\\w.+-]++@[\\w-]++(?:\\.[\\w-]++)++|https?://\\S+|www\\.\\S+|(linkedin|github)\\.com/\\S+" +
        "|\\+?\\d[\\d .()-]{7,}\\d", Pattern.CASE_INSENSITIVE);

    private CvRewritePromptHelper() {
    }

    /** The context's part that hands the AI the kept CV file, or nothing without one. */
    static String fileContext(String file) {
        return file == null ? "" : "The freelancer's own CV file follows: bring in what it states about the same summary, missions and positions, " +
            "and nothing it does not state.\n<cv_file>\n" + file + "\n</cv_file>\n";
    }

    /** What names the author in their own CV: their name and each part of it, their contact details, clients and employers. */
    static List<String> terms(DossierDto named) {
        List<String> terms = new ArrayList<>();
        if (named.name() != null) {
            terms.add(named.name());
            terms.addAll(List.of(named.name().split("\\s+")));
        }
        terms.addAll(named.contact());
        Stream.concat(named.missions().stream(), named.positions().stream()).map(DossierDto.Mission::client).forEach(terms::add);
        return terms.stream().filter(Objects::nonNull).map(String::strip).filter(term -> term.length() >= 2).distinct()
            .sorted(Comparator.comparingInt(String::length).reversed()).toList();
    }

    /** {@code text} with each term (case and accents aside) and any email address, phone number or link replaced by "[…]". */
    static String redact(String text, List<String> terms) {
        String redacted = text;
        for (String term : terms) {
            redacted = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(redacted).replaceAll(HIDDEN);
        }
        return CONTACT.matcher(redacted).replaceAll(HIDDEN);
    }

    /** What the AI reads: the positioning and style, then the CV without its author's name or contact, nor its clients. */
    static String context(DossierDto dossier, String positioning, CvRewriteAiService.Style style, DocumentLanguage language) {
        String target = Objects.toString(positioning, "").strip();
        StringBuilder context = new StringBuilder("Answer in ").append(language == DocumentLanguage.EN ? "English" : "French").append(".\n")
            .append("<positioning>").append(target.isEmpty() ? "as the CV stands" :
                target.substring(0, Math.min(target.length(), CvRewriteAiService.POSITIONING_MAX)))
            .append("</positioning>\n<style>").append(styleText(style)).append("</style>\n<cv>\n")
            .append("Position: ").append(Objects.toString(dossier.position(), "")).append('\n')
            .append("Summary: ").append(Objects.toString(dossier.summary(), "")).append('\n')
            .append("Skills:\n");
        dossier.skills().forEach(skill -> context.append("- ").append(skill.name())
            .append(skill.level() == null ? "" : ", " + skill.level().name().toLowerCase(Locale.ROOT))
            .append(skill.years() == null ? "" : ", " + skill.years() + " years").append('\n'));
        context.append("Languages: ").append(String.join(", ", dossier.languages())).append('\n')
            .append("Certifications: ").append(String.join(", ", dossier.certifications())).append('\n');
        items(context, "Past missions", dossier.missions());
        items(context, "Past positions", dossier.positions());
        return context.append("</cv>\n").toString();
    }

    private static void items(StringBuilder context, String title, List<DossierDto.Mission> items) {
        context.append(title).append(":\n");
        for (int index = 0; index < Math.min(items.size(), CvRewriteAiService.ITEMS_MAX); index++) {
            DossierDto.Mission item = items.get(index);
            context.append(index + 1).append(". ").append(Objects.toString(item.role(), "")).append(" (")
                .append(Objects.toString(item.startsOn(), "")).append(" to ").append(Objects.toString(item.endsOn(), "now")).append(")")
                .append(item.stack() == null ? "" : ", stack: " + item.stack()).append('\n')
                .append("   Description: ").append(Objects.toString(item.description(), "none")).append('\n');
        }
    }

    private static String styleText(CvRewriteAiService.Style style) {
        return switch (style == null ? CvRewriteAiService.Style.IMPACT : style) {
            case CONCISE -> "concise, for one or two pages: short sentences, the essentials only";
            case IMPACT -> "impact: the outcomes first, only where the CV states them";
            case TECHNICAL -> "technical depth: the stacks, architecture and practices the CV names";
            case EXECUTIVE -> "for a non-technical client or manager: plain words, the business at stake, little jargon";
        };
    }

    /** The CV before and after the AI's rewording, keeping only what it may change. */
    static CvRewriteAiService.CvRewrite review(DossierDto dossier, List<CareerDtos.Experience> experiences,
                                               CvRewriteAiService.Rewriting rewriting) {
        boolean empty = dossier.summary() == null && dossier.skills().isEmpty() && dossier.missions().isEmpty() && dossier.positions().isEmpty();
        String headline = empty ? null : cut(clean(rewriting.headline()), CvRewriteAiService.HEADLINE_MAX);
        String summary = empty || dossier.summary() == null ? null : cut(clean(rewriting.summary()), DossierAiService.SUMMARY_MAX);
        List<String> before = dossier.skills().stream().map(DossierDto.Skill::name).toList();
        return new CvRewriteAiService.CvRewrite(new CvRewriteAiService.Block(dossier.position(), headline == null ? dossier.position() : headline),
            new CvRewriteAiService.Block(dossier.summary(), summary == null ? dossier.summary() : summary), before,
            order(before, rewriting.skills()),
            items(dossier.missions(), null, rewriting.missions()),
            items(dossier.positions(), experiences, rewriting.positions()), null, null);
    }

    /** The profile's skills in the order given, the ones it did not name after; a name the profile lacks is dropped. */
    static List<String> order(List<String> skills, List<String> asked) {
        Map<String, String> byName = new LinkedHashMap<>();
        skills.forEach(skill -> byName.putIfAbsent(skill.toLowerCase(Locale.ROOT), skill));
        List<String> ordered = new ArrayList<>();
        asked.stream().filter(Objects::nonNull).map(name -> byName.remove(name.strip().toLowerCase(Locale.ROOT))).filter(Objects::nonNull)
            .forEach(ordered::add);
        ordered.addAll(byName.values());
        return ordered;
    }

    private static List<CvRewriteAiService.Item> items(List<DossierDto.Mission> items, List<CareerDtos.Experience> experiences,
                                                       List<CvRewriteAiService.Text> texts) {
        Map<Integer, String> byNumber = new LinkedHashMap<>();
        texts.stream().filter(Objects::nonNull).forEach(text -> byNumber.putIfAbsent(text.number(), DossierService.excerpt(text.description())));
        List<CvRewriteAiService.Item> reviewed = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            DossierDto.Mission item = items.get(index);
            String text = index < CvRewriteAiService.ITEMS_MAX && item.description() != null ? byNumber.get(index + 1) : null;
            Long id = experiences != null && index < experiences.size() ? experiences.get(index).id() : null;
            reviewed.add(new CvRewriteAiService.Item(index + 1, id, item.role(), item.description(), text == null ? item.description() : text,
                item.stack()));
        }
        return reviewed;
    }

    /** The dossier with the reviewed wording, keeping only what may change: the headline, the summary, the order and the texts. */
    static DossierDto apply(DossierDto dossier, CvRewriteAiService.Reviewed reviewed) {
        String headline = cut(clean(reviewed.headline()), CvRewriteAiService.HEADLINE_MAX);
        String summary = cut(clean(reviewed.summary()), DossierAiService.SUMMARY_MAX);
        Map<String, DossierDto.Skill> byName = new LinkedHashMap<>();
        dossier.skills().forEach(skill -> byName.putIfAbsent(skill.name().toLowerCase(Locale.ROOT), skill));
        List<DossierDto.Skill> skills = new ArrayList<>();
        reviewed.skills().stream().filter(Objects::nonNull).map(name -> byName.remove(name.strip().toLowerCase(Locale.ROOT)))
            .filter(Objects::nonNull).forEach(skills::add);
        skills.addAll(byName.values());
        return new DossierDto(dossier.name(), headline == null ? dossier.position() : headline, dossier.city(), dossier.contact(),
            summary == null ? dossier.summary() : summary, skills, dossier.languages(), dossier.certifications(),
            texts(dossier.missions(), reviewed.missions()), texts(dossier.positions(), reviewed.positions()), dossier.education(),
            dossier.availability(), dossier.dailyRate());
    }

    private static List<DossierDto.Mission> texts(List<DossierDto.Mission> items, List<CvRewriteAiService.Text> texts) {
        Map<Integer, String> byNumber = new LinkedHashMap<>();
        texts.stream().filter(Objects::nonNull).forEach(text -> byNumber.putIfAbsent(text.number(), DossierService.excerpt(text.description())));
        List<DossierDto.Mission> written = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            DossierDto.Mission item = items.get(index);
            String text = byNumber.get(index + 1);
            written.add(text == null ? item : new DossierDto.Mission(item.role(), item.client(), item.startsOn(), item.endsOn(), item.stack(), text));
        }
        return written;
    }

    static String clean(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    static String cut(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        int limit = Math.max(1, max - 1);
        int cut = text.lastIndexOf(' ', limit);
        return text.substring(0, cut > limit / 2 ? cut : limit).strip() + "…";
    }
}
