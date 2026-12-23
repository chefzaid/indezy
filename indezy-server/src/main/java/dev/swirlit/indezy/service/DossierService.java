package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.dto.SkillDetailDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.pdf.DossierLook;
import dev.swirlit.indezy.pdf.DossierPdfRenderer;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.SkillNames;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * The dossier de compétences (see docs/features.md#dossier-de-compétences): the profile, the valid certifications and
 * the won missions as a PDF, named or anonymized, in French or English. Nothing is written by AI here: see
 * {@link dev.swirlit.indezy.ai.DossierAiService} for a dossier tailored to an opportunity.
 */
@Service
@RequiredArgsConstructor
public class DossierService {

    /** A mission's description is cut to this many characters, at a word. */
    static final int DESCRIPTION_LENGTH = 600;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    /** A preview's resolution: a page about 660 pixels wide. */
    static final float PREVIEW_DPI = 80;

    private final UserService users;
    private final ProjectRepository projects;
    private final TrainingService trainings;
    private final CareerService career;
    private final DossierPdfRenderer renderer;
    private final Clock clock;
    private final Transactions transactions;

    @Transactional(readOnly = true)
    public DossierDto dossier(Long userId, Long freelanceId, DossierLayout layout) {
        return read(userId, freelanceId, layout);
    }

    /** The dossier, read in the caller's transaction. */
    private DossierDto read(Long userId, Long freelanceId, DossierLayout layout) {
        UserDto profile = users.getUserProfile(userId);
        boolean named = layout == DossierLayout.NAMED;
        Map<String, SkillDetailDto> details = profile.getSkillDetails() == null ? Map.of() : profile.getSkillDetails();
        List<DossierDto.Skill> skills = (profile.getSkills() == null ? List.<String>of() : profile.getSkills()).stream()
            .map(skill -> {
                SkillDetailDto detail = details.get(skill);
                return new DossierDto.Skill(skill, detail == null ? null : detail.level(), detail == null ? null : detail.years());
            })
            .toList();
        List<DossierDto.Mission> missions = won(freelanceId).stream()
            .map(project -> new DossierDto.Mission(project.getRole(),
                named && project.getClient() != null ? project.getClient().getCompanyName() : null,
                project.getStartDate(), project.lastDay(), blankToNull(project.getTechStack()), excerpt(project.getDescription())))
            .toList();
        String availability = profile.getAvailabilityDate() == null ? null : profile.getAvailabilityDate().toString();
        return new DossierDto(named ? fullName(profile) : initials(profile), blankToNull(profile.getPosition()), blankToNull(profile.getCity()),
            named ? contact(profile) : List.of(), blankToNull(profile.getBio()), skills,
            profile.getLanguages() == null ? List.of() : profile.getLanguages(), trainings.validCertifications(freelanceId), missions,
            career.experiences(freelanceId).stream().map(experience -> new DossierDto.Mission(experience.title(),
                named ? experience.employer() : null, experience.startsOn(), experience.endsOn(), experience.stack(),
                excerpt(experience.description()))).toList(),
            career.educations(freelanceId).stream().map(school -> new DossierDto.Education(school.school(), school.degree(),
                school.startYear(), school.endYear())).toList(), availability, profile.getTargetDailyRate());
    }

    /** The won missions' ids, in the dossier's order: the latest first. */
    @Transactional(readOnly = true)
    public List<Long> missionIds(Long freelanceId) {
        return won(freelanceId).stream().map(Project::getId).toList();
    }

    private List<Project> won(Long freelanceId) {
        return projects.findByFreelanceIdAndStatus(freelanceId, ProjectStatus.WON).stream()
            .filter(project -> project.getStatus() == ProjectStatus.WON)
            .sorted(Comparator.comparing(Project::getStartDate, Comparator.nullsLast(Comparator.reverseOrder())))
            .toList();
    }

    /** The dossier as a PDF; read in a short transaction, drawn after it (drawing takes a moment, no connection held). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile pdf(Long userId, Long freelanceId, DossierLayout layout, DocumentLanguage language) {
        return render(transactions.read(() -> read(userId, freelanceId, layout)), language);
    }

    /** The dossier as a PDF or as an editable Word document, read and drawn as {@link #pdf} is. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile file(Long userId, Long freelanceId, DossierLayout layout, DocumentLanguage language, DossierFormat format) {
        return render(transactions.read(() -> read(userId, freelanceId, layout)), language, format);
    }

    /** A dossier as a PDF named after its author, e.g. one tailored to an opportunity. */
    public ActivityReportService.PdfFile render(DossierDto dossier, DocumentLanguage language) {
        return render(dossier, language, DossierFormat.PDF);
    }

    /** A dossier as a PDF or a {@code .docx} file named after its author. */
    public ActivityReportService.PdfFile render(DossierDto dossier, DocumentLanguage language, DossierFormat format) {
        return render(dossier, language, format, DossierLook.CLASSIC);
    }

    /** As above, laid out and coloured as {@code look} says. */
    public ActivityReportService.PdfFile render(DossierDto dossier, DocumentLanguage language, DossierFormat format, DossierLook look) {
        LocalDate today = LocalDate.now(clock.withZone(PARIS));
        boolean word = format == DossierFormat.DOCX;
        byte[] content = word ? renderer.docx(dossier, language, today, look) : renderer.render(dossier, language, today, look);
        String prefix = language == DocumentLanguage.EN ? "skills-profile" : "dossier-competences";
        return new ActivityReportService.PdfFile(prefix + "-" + fileWord(dossier.name()) + (word ? ".docx" : ".pdf"), content);
    }

    /** The first page of a dossier as a PNG image, to see it before downloading it. */
    public dev.swirlit.indezy.pdf.PagePreview preview(DossierDto dossier, DocumentLanguage language, DossierLook look, int page) {
        return renderer.preview(dossier, language, LocalDate.now(clock.withZone(PARIS)), look, page, PREVIEW_DPI);
    }

    /**
     * The dossier focused on what a company hires for: the skills it asked for lately first, then the missions and
     * positions whose stack names most of them, the rest in their usual order; nothing is left out or rewritten.
     * {@code asked} holds skill keys ({@link SkillNames#key} of the canonical name); empty, the dossier is returned as is.
     */
    public static DossierDto focused(DossierDto dossier, Set<String> asked) {
        if (asked.isEmpty()) {
            return dossier;
        }
        ToIntFunction<DossierDto.Mission> matches = mission -> mission.stack() == null ? 0 : (int) Stream.of(mission.stack().split("[,;/|]"))
            .map(String::strip).filter(part -> !part.isEmpty()).map(part -> SkillNames.key(SkillNames.canonical(part)))
            .filter(asked::contains).distinct().count();
        Comparator<DossierDto.Mission> byMatches = Comparator.comparingInt(matches).reversed();
        return new DossierDto(dossier.name(), dossier.position(), dossier.city(), dossier.contact(), dossier.summary(),
            dossier.skills().stream().sorted(Comparator.comparing((DossierDto.Skill skill) ->
                !asked.contains(SkillNames.key(SkillNames.canonical(skill.name()))))).toList(),
            dossier.languages(), dossier.certifications(), dossier.missions().stream().sorted(byMatches).toList(),
            dossier.positions().stream().sorted(byMatches).toList(), dossier.education(), dossier.availability(), dossier.dailyRate());
    }

    private static String fullName(UserDto profile) {
        return Stream.of(profile.getFirstName(), profile.getLastName()).filter(Objects::nonNull).map(String::strip)
            .filter(part -> !part.isEmpty()).reduce((first, last) -> first + " " + last).orElse("");
    }

    /** "A. M." from Alice Martin: an anonymized dossier names no one. */
    static String initials(UserDto profile) {
        return Stream.of(profile.getFirstName(), profile.getLastName()).filter(Objects::nonNull).map(String::strip)
            .filter(part -> !part.isEmpty()).map(part -> part.substring(0, 1).toUpperCase(Locale.ROOT) + ".")
            .reduce((first, last) -> first + " " + last).orElse("");
    }

    private static List<String> contact(UserDto profile) {
        return Stream.of(profile.getEmail(), profile.getPhone(), profile.getLinkedin(), profile.getGithub(), profile.getWebsite())
            .map(DossierService::blankToNull).filter(Objects::nonNull).toList();
    }

    /** The description on one paragraph per line break, cut at a word with an ellipsis past {@value #DESCRIPTION_LENGTH}. */
    public static String excerpt(String description) {
        String text = blankToNull(description);
        if (text == null || text.length() <= DESCRIPTION_LENGTH) {
            return text;
        }
        int cut = text.lastIndexOf(' ', DESCRIPTION_LENGTH);
        return text.substring(0, cut > DESCRIPTION_LENGTH / 2 ? cut : DESCRIPTION_LENGTH).strip() + "…";
    }

    /** The name as a file name word: "alice-martin", "a-m"; "profile" without one. */
    static String fileWord(String name) {
        String word = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-").replaceAll("(?:^-)|(?:-$)", "");
        return word.isEmpty() ? "profile" : word;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
