package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import dev.swirlit.indezy.service.Transactions;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.ActivityReportService;
import dev.swirlit.indezy.service.CareerService;
import dev.swirlit.indezy.service.DossierService;
import dev.swirlit.indezy.util.SkillNames;
import dev.swirlit.indezy.util.TextFolding;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The dossier de compétences tailored to an opportunity, a feed offer or a pasted job posting (see
 * docs/features.md#ai-features), none of them added to the pipeline for it: the same profile, skills,
 * certifications and won missions, with the summary rewritten for the opportunity, the skills it asks for first and each
 * mission's description bringing out what matters for it. The AI only rewords what the dossier already says: a skill it
 * names that the profile lacks is dropped, a mission without a description gets none, and nothing else changes.
 */
@Service
@RequiredArgsConstructor
public class DossierAiService {

    /** At most this many of the latest missions are rewritten; older ones stay as they are. */
    static final int MISSIONS_MAX = 15;
    static final int SUMMARY_MAX = dev.swirlit.indezy.model.User.BIO_MAX;
    private static final int DESCRIPTION_MAX = 6_000;
    private static final long MAX_TOKENS = 8_000;
    private static final String SYSTEM = """
        You tailor a French freelance IT consultant's skills profile (dossier de compétences) to one mission they apply to.
        Reword only what the profile says: never add a skill, a tool, a figure, a client, a responsibility or a result that is
        not written in it. Bring out what matters for the mission, put first what it asks for, keep the facts. Write in the
        language asked, in the third person or without a subject as French dossiers do, plainly, without superlatives.""";

    private final AiService ai;
    private final Transactions transactions;
    private final ProjectRepository projects;
    private final JobOfferRepository offers;
    private final DossierService dossiers;
    private final CareerService career;
    private final CvRewriteAiService cvRewrites;

    /** What the dossier is tailored to: an opportunity, a feed offer or a pasted posting (its text as the description). */
    public record Target(String role, String stack, String description) {

        static Target of(Project project) {
            return new Target(project.getRole(), project.getTechStack(), project.getDescription());
        }

        static Target of(JobOffer offer) {
            return new Target(offer.getTitle(), String.join(", ", offer.getSkills()), offer.getDescription());
        }

        static Target posting(String text) {
            return new Target(null, null, text);
        }
    }

    /** The rewording the AI proposes. */
    public record Tailoring(
        @JsonPropertyDescription("The profile's headline rewritten for this mission, at most 120 characters, from the profile's facts only")
        String headline,
        @JsonPropertyDescription("The profile's summary rewritten for this mission, at most 600 characters, from the profile's facts only")
        String summary,
        @JsonPropertyDescription("The profile's skill names, the ones the mission asks for first, spelled exactly as given")
        List<String> skills,
        @JsonPropertyDescription("For each past mission given with a description, that description rewritten for this mission")
        List<MissionText> missions,
        @JsonPropertyDescription("For each past salaried position given with a description, that description rewritten for this mission")
        List<MissionText> positions,
        @JsonPropertyDescription("The skills, tools and technologies the mission asks for, as it names them, at most 20, none it does not name")
        List<String> requirements) {

        public Tailoring {
            skills = skills == null ? List.of() : List.copyOf(skills);
            missions = missions == null ? List.of() : List.copyOf(missions);
            positions = positions == null ? List.of() : List.copyOf(positions);
            requirements = requirements == null ? List.of() : List.copyOf(requirements);
        }

        public Tailoring(String summary, List<String> skills, List<MissionText> missions, List<String> requirements) {
            this(null, summary, skills, missions, List.of(), requirements);
        }

        public Tailoring(String summary, List<String> skills, List<MissionText> missions) {
            this(null, summary, skills, missions, List.of(), List.of());
        }
    }

    /** At most this many skills asked for are checked against the profile. */
    static final int ASKED_MAX = 30;

    /** A past mission's rewritten description, by its number in the profile. */
    public record MissionText(
        @JsonPropertyDescription("The mission's number as given") int number,
        @JsonPropertyDescription("Its description rewritten, at most 500 characters, from its own facts only") String description) {
    }

    public ActivityReportService.PdfFile pdf(Long userId, Long freelanceId, Long projectId, DossierLayout layout, DocumentLanguage language) {
        Target target = projectTarget(projectId);
        return pdf(userId, freelanceId, target, layout, language);
    }

    /** Tailored to an offer of the feed, without adding it to the pipeline. */
    public ActivityReportService.PdfFile offerPdf(Long userId, Long freelanceId, Long offerId, DossierLayout layout, DocumentLanguage language) {
        Target target = offerTarget(offerId);
        return pdf(userId, freelanceId, target, layout, language);
    }

    /** Tailored to a job posting pasted as text or read from its PDF; nothing is kept. */
    public ActivityReportService.PdfFile postingPdf(Long userId, Long freelanceId, String text, DossierLayout layout, DocumentLanguage language) {
        return pdf(userId, freelanceId, Target.posting(text), layout, language);
    }

    /**
     * Tailored to an opportunity, block by block before and after, to review before downloading it; the kept CV file's
     * details brought in when {@code fromFile}.
     */
    public CvRewriteAiService.CvRewrite reviewProject(Long userId, Long freelanceId, Long projectId, DocumentLanguage language, boolean fromFile) {
        Target target = projectTarget(projectId);
        return review(userId, freelanceId, target, language, fromFile ? cvRewrites.fileText(userId, freelanceId) : null);
    }

    /**
     * Tailored to a feed offer, block by block, the offer left out of the pipeline; the kept CV file's details brought in
     * when {@code fromFile}.
     */
    public CvRewriteAiService.CvRewrite reviewOffer(Long userId, Long freelanceId, Long offerId, DocumentLanguage language, boolean fromFile) {
        Target target = offerTarget(offerId);
        return review(userId, freelanceId, target, language, fromFile ? cvRewrites.fileText(userId, freelanceId) : null);
    }

    /** Tailored to a pasted posting, block by block, the kept CV file's details brought in when {@code fromFile}; nothing is kept. */
    public CvRewriteAiService.CvRewrite reviewPosting(Long userId, Long freelanceId, String text, DocumentLanguage language, boolean fromFile) {
        return review(userId, freelanceId, Target.posting(text), language, fromFile ? cvRewrites.fileText(userId, freelanceId) : null);
    }

    /**
     * The tailoring as the whole-CV rewrite shows it: the headline, summary, skill order, missions and past positions
     * before and after, with mission and position IDs so it can also be saved as a reusable CV profile. Anonymized, as
     * what the AI reads is.
     */
    private CvRewriteAiService.CvRewrite review(Long userId, Long freelanceId, Target target, DocumentLanguage language, String file) {
        DossierDto dossier = dossiers.dossier(userId, freelanceId, DossierLayout.ANONYMOUS);
        List<dev.swirlit.indezy.dto.CareerDtos.Experience> experiences = career.experiences(freelanceId);
        Tailoring tailoring = ai.structured(userId, AiFeature.DOSSIER, SYSTEM, context(target, dossier, language) +
            CvRewriteAiService.fileContext(file), Tailoring.class, MAX_TOKENS, OutputConfig.Effort.LOW);
        List<CvRewriteAiService.Text> rewrittenMissions = tailoring.missions().stream().filter(Objects::nonNull)
            .map(text -> new CvRewriteAiService.Text(text.number(), text.description())).toList();
        List<CvRewriteAiService.Text> rewrittenPositions = tailoring.positions().stream().filter(Objects::nonNull)
            .map(text -> new CvRewriteAiService.Text(text.number(), text.description())).toList();
        return CvRewriteAiService.review(dossier, experiences,
            new CvRewriteAiService.Rewriting(tailoring.headline(), tailoring.summary(), tailoring.skills(), rewrittenMissions, rewrittenPositions))
            .with(coverage(dossier, target, tailoring.requirements())).withFile(file).withMissionIds(dossiers.missionIds(freelanceId));
    }

    /**
     * What the target asks for (its stack, then the requirements the AI read in it) against the profile, aliases folded
     * to one name: covered when the profile lists the skill, partial when only a mission's or a position's stack or
     * description names it, a gap otherwise. Nothing here is written by the AI: it only says what the posting names.
     */
    static CvRewriteAiService.Coverage coverage(DossierDto dossier, Target target, List<String> requirements) {
        Map<String, String> asked = new LinkedHashMap<>();
        Stream.concat(Stream.of(Objects.toString(target.stack(), "").split("[,;/|]")), requirements.stream().filter(Objects::nonNull))
            .map(String::strip).filter(name -> !name.isEmpty() && name.length() <= 60).map(SkillNames::canonical)
            .forEach(name -> asked.putIfAbsent(SkillNames.key(name), name));
        Set<String> listed = dossier.skills().stream().map(skill -> SkillNames.key(SkillNames.canonical(skill.name()))).collect(Collectors.toSet());
        String named = " " + TextFolding.words(Stream.concat(dossier.missions().stream(), dossier.positions().stream())
            .flatMap(mission -> Stream.of(mission.stack(), mission.description())).filter(Objects::nonNull)
            .collect(Collectors.joining(" "))).replaceAll("[.,;:!?)]+(?=\\s|$)", "") + " ";
        List<String> covered = new ArrayList<>();
        List<String> partial = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        asked.entrySet().stream().limit(ASKED_MAX).forEach(skill -> {
            if (listed.contains(skill.getKey())) {
                covered.add(skill.getValue());
            } else if (SkillNames.variants(skill.getValue()).stream().anyMatch(variant -> named.contains(" " + variant + " "))) {
                partial.add(skill.getValue());
            } else {
                gaps.add(skill.getValue());
            }
        });
        return new CvRewriteAiService.Coverage(covered, partial, gaps);
    }

    private ActivityReportService.PdfFile pdf(Long userId, Long freelanceId, Target target, DossierLayout layout, DocumentLanguage language) {
        return dossiers.render(tailored(userId, freelanceId, target, layout, language), language);
    }

    DossierDto tailored(Long userId, Long freelanceId, Target target, DossierLayout layout, DocumentLanguage language) {
        DossierDto dossier = dossiers.dossier(userId, freelanceId, layout);
        Tailoring tailoring = ai.structured(userId, AiFeature.DOSSIER, SYSTEM, context(target, dossier, language), Tailoring.class,
            MAX_TOKENS, OutputConfig.Effort.LOW);
        return apply(dossier, tailoring);
    }

    /** What an opportunity asks for: its role, stack and description. */
    Target projectTarget(Long projectId) {
        return transactions.read(() -> Target.of(projects.findById(projectId).orElseThrow(() -> new ResourceNotFoundException("Project not found"))));
    }

    /** What a feed offer asks for: its title, skills and description. */
    Target offerTarget(Long offerId) {
        return transactions.read(() -> Target.of(offers.findById(offerId).orElseThrow(() -> new ResourceNotFoundException("Offer not found"))));
    }

    /** The mission as the AI reads it: its role, stack and description (the first 6,000 characters). */
    static String missionContext(Target target) {
        String description = Objects.toString(target.description(), "");
        return "<mission>\nRole: " + Objects.toString(target.role(), "") + "\nStack: " + Objects.toString(target.stack(), "") +
            "\nDescription: " + description.substring(0, Math.min(description.length(), DESCRIPTION_MAX)) + "\n</mission>\n";
    }

    /** What the AI reads: the mission, then the profile without its author's name or contact, nor its clients. */
    static String context(Target target, DossierDto dossier, DocumentLanguage language) {
        StringBuilder context = new StringBuilder("Answer in ").append(language == DocumentLanguage.EN ? "English" : "French").append(".\n")
            .append(missionContext(target)).append("<profile>\n")
            .append("Position: ").append(Objects.toString(dossier.position(), "")).append('\n')
            .append("Summary: ").append(Objects.toString(dossier.summary(), "")).append('\n')
            .append("Skills:\n");
        dossier.skills().forEach(skill -> context.append("- ").append(skill.name())
            .append(skill.level() == null ? "" : ", " + skill.level().name().toLowerCase(Locale.ROOT))
            .append(skill.years() == null ? "" : ", " + skill.years() + " years").append('\n'));
        context.append("Languages: ").append(String.join(", ", dossier.languages())).append('\n')
            .append("Certifications: ").append(String.join(", ", dossier.certifications())).append('\n')
            .append("Past missions:\n");
        List<DossierDto.Mission> missions = dossier.missions();
        for (int index = 0; index < Math.min(missions.size(), MISSIONS_MAX); index++) {
            DossierDto.Mission mission = missions.get(index);
            context.append(index + 1).append(". ").append(Objects.toString(mission.role(), "")).append(" (")
                .append(Objects.toString(mission.startsOn(), "")).append(" to ").append(Objects.toString(mission.endsOn(), "now")).append(")")
                .append(mission.stack() == null ? "" : ", stack: " + mission.stack()).append('\n')
                .append("   Description: ").append(Objects.toString(mission.description(), "none")).append('\n');
        }
        List<DossierDto.Mission> positions = dossier.positions();
        if (!positions.isEmpty()) {
            context.append("Past positions:\n");
            for (int index = 0; index < Math.min(positions.size(), MISSIONS_MAX); index++) {
                DossierDto.Mission position = positions.get(index);
                context.append(index + 1).append(". ").append(Objects.toString(position.role(), "")).append(" (")
                    .append(Objects.toString(position.startsOn(), "")).append(" to ").append(Objects.toString(position.endsOn(), "now")).append(")")
                    .append(position.stack() == null ? "" : ", stack: " + position.stack()).append('\n')
                    .append("   Description: ").append(Objects.toString(position.description(), "none")).append('\n');
            }
        }
        return context.append("</profile>\n").toString();
    }

    /** The dossier with the AI's rewording, keeping only what it may change. */
    static DossierDto apply(DossierDto dossier, Tailoring tailoring) {
        String headline = clean(tailoring.headline());
        if (headline != null && headline.length() > 120) {
            headline = headline.substring(0, 120).strip();
        }
        String summary = clean(tailoring.summary());
        if (summary != null && summary.length() > SUMMARY_MAX) {
            int cut = summary.lastIndexOf(' ', SUMMARY_MAX);
            summary = summary.substring(0, cut > SUMMARY_MAX / 2 ? cut : SUMMARY_MAX).strip() + "…";
        }
        Map<String, DossierDto.Skill> byName = new LinkedHashMap<>();
        dossier.skills().forEach(skill -> byName.putIfAbsent(skill.name().toLowerCase(Locale.ROOT), skill));
        List<DossierDto.Skill> skills = new ArrayList<>();
        tailoring.skills().stream().filter(Objects::nonNull).map(name -> byName.remove(name.strip().toLowerCase(Locale.ROOT)))
            .filter(Objects::nonNull).forEach(skills::add);
        skills.addAll(byName.values());

        List<DossierDto.Mission> missions = applyItems(dossier.missions(), tailoring.missions());
        List<DossierDto.Mission> positions = applyItems(dossier.positions(), tailoring.positions());
        // A profile with nothing in it gets no summary or headline made up for it.
        boolean empty = dossier.summary() == null && dossier.skills().isEmpty() && dossier.missions().isEmpty() && dossier.positions().isEmpty();
        return new DossierDto(dossier.name(), headline == null || empty || dossier.position() == null ? dossier.position() : headline,
            dossier.city(), dossier.contact(), summary == null || empty ? dossier.summary() : summary, skills, dossier.languages(),
            dossier.certifications(), missions, positions, dossier.education(), dossier.availability(), dossier.dailyRate());
    }

    private static List<DossierDto.Mission> applyItems(List<DossierDto.Mission> originals, List<MissionText> rewritten) {
        Map<Integer, String> texts = new LinkedHashMap<>();
        rewritten.stream().filter(Objects::nonNull)
            .forEach(text -> texts.putIfAbsent(text.number(), DossierService.excerpt(text.description())));
        List<DossierDto.Mission> result = new ArrayList<>();
        for (int index = 0; index < originals.size(); index++) {
            DossierDto.Mission item = originals.get(index);
            String text = index < MISSIONS_MAX && item.description() != null ? texts.get(index + 1) : null;
            result.add(text == null ? item :
                new DossierDto.Mission(item.role(), item.client(), item.startsOn(), item.endsOn(), item.stack(), text));
        }
        return result;
    }

    private static String clean(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
