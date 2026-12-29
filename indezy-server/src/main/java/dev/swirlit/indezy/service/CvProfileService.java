package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvProfileRevision;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.DossierStyle;
import dev.swirlit.indezy.pdf.DossierLook;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvProfileRevisionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * CV profiles (see docs/features.md#cv-profiles): a few named positionings of the same person, each drawn as a dossier
 * de compétences from the profile's facts with its own headline, summary, skill selection and order, and the won
 * missions and past positions it shows, in its order and wording. One is the default, drawn wherever none is chosen.
 */
@Service
@RequiredArgsConstructor
public class CvProfileService {

    /** At most this many profiles per workspace. */
    public static final int PROFILES_MAX = 20;
    static final String LIMIT_REACHED = "You already keep " + PROFILES_MAX + " CV profiles: delete or archive one first";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CvProfileRepository profiles;
    private final CvProfileRevisionRepository revisions;
    private final dev.swirlit.indezy.repository.ContactInteractionRepository interactions;
    private final dev.swirlit.indezy.repository.ProjectAttachmentRepository attachments;
    private final DossierService dossiers;
    private final CareerService career;
    private final dev.swirlit.indezy.repository.CvShareRepository shares;
    private final dev.swirlit.indezy.repository.JobOfferRepository offers;
    private final dev.swirlit.indezy.repository.UserRepository users;
    private final Transactions transactions;
    private dev.swirlit.indezy.repository.ProjectRepository projectRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjectRepository(dev.swirlit.indezy.repository.ProjectRepository repo) {
        this.projectRepository = repo;
    }

    @Transactional(readOnly = true)
    public List<CvProfileDtos.Profile> list(Long freelanceId) {
        return profiles.findByFreelanceIdOrdered(freelanceId).stream().map(CvProfileService::dto).toList();
    }

    /** The profiles, each with what changed in the facts it relies on since its wording was last saved or reviewed. */
    @Transactional(readOnly = true)
    public List<CvProfileDtos.Profile> listChecked(Long userId, Long freelanceId) {
        List<CvProfile> kept = profiles.findByFreelanceIdOrdered(freelanceId);
        if (kept.isEmpty()) {
            return List.of();
        }
        CvProfileDtos.Facts now = facts(userId, freelanceId);
        return kept.stream().map(profile -> {
            CvProfileDtos.Profile dto = dto(profile);
            return profile.getFacts() == null ? dto : dto.with(changes(JSON.readValue(profile.getFacts(), CvProfileDtos.Facts.class), now, dto));
        }).toList();
    }

    /** The wording reviewed against the facts as they are now: the profile is in step again. */
    @Transactional
    public CvProfileDtos.Profile review(Long userId, Long freelanceId, Long id) {
        CvProfile profile = owned(freelanceId, id);
        stamp(profile, facts(userId, freelanceId));
        return dto(profile);
    }

    /** The profile's facts now: its skills and certifications, its won missions' and past positions' title, dates and stack by key. */
    CvProfileDtos.Facts facts(Long userId, Long freelanceId) {
        DossierDto dossier = dossiers.dossier(userId, freelanceId, DossierLayout.NAMED);
        Map<String, CvProfileDtos.ItemFacts> items = new LinkedHashMap<>();
        List<Long> missionIds = dossiers.missionIds(freelanceId);
        for (int index = 0; index < Math.min(missionIds.size(), dossier.missions().size()); index++) {
            items.put("mission-" + missionIds.get(index), itemFacts(dossier.missions().get(index)));
        }
        List<CareerDtos.Experience> experiences = career.experiences(freelanceId);
        for (int index = 0; index < Math.min(experiences.size(), dossier.positions().size()); index++) {
            items.put("position-" + experiences.get(index).id(), itemFacts(dossier.positions().get(index)));
        }
        return new CvProfileDtos.Facts(dossier.skills().stream().map(DossierDto.Skill::name).toList(), dossier.certifications(), items);
    }

    private static CvProfileDtos.ItemFacts itemFacts(DossierDto.Mission mission) {
        return new CvProfileDtos.ItemFacts(mission.role(), Objects.toString(mission.startsOn(), null), Objects.toString(mission.endsOn(), null),
            mission.stack());
    }

    private static void stamp(CvProfile profile, CvProfileDtos.Facts facts) {
        profile.setFacts(JSON.writeValueAsString(facts));
    }

    /**
     * What changed since {@code was} that the profile relies on (gone since, not gone before: the dossier leaves out what
     * is gone): a skill it shows gone, or one added that it does not show;
     * a certification added or gone; a mission or position it words with its title, dates or stack changed, or gone; one
     * added that a profile choosing its missions or positions does not show.
     */
    static List<CvProfileDtos.Change> changes(CvProfileDtos.Facts was, CvProfileDtos.Facts now, CvProfileDtos.Profile profile) {
        return changes(was, now, profile.skills(), profile.missions(), profile.positions(), !Boolean.FALSE.equals(profile.showCertifications()));
    }

    /** As above, for wording that shows {@code skills} in its order and words {@code missions} and {@code positions} (null: all, unworded). */
    static List<CvProfileDtos.Change> changes(CvProfileDtos.Facts was, CvProfileDtos.Facts now, List<String> skills, List<CvProfileDtos.Item> missions,
                                              List<CvProfileDtos.Item> positions) {
        return changes(was, now, skills, missions, positions, true);
    }

    static List<CvProfileDtos.Change> changes(CvProfileDtos.Facts was, CvProfileDtos.Facts now, List<String> skills, List<CvProfileDtos.Item> missions,
                                              List<CvProfileDtos.Item> positions, boolean includeCertifications) {
        List<CvProfileDtos.Change> changes = new ArrayList<>();
        if (skills != null) {
            List<String> current = now.skills().stream().map(skill -> skill.toLowerCase(Locale.ROOT)).toList();
            List<String> before = was.skills().stream().map(skill -> skill.toLowerCase(Locale.ROOT)).toList();
            skills.stream().filter(skill -> before.contains(skill.toLowerCase(Locale.ROOT)) && !current.contains(skill.toLowerCase(Locale.ROOT)))
                .forEach(skill -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.SKILL_REMOVED, skill, null)));
            now.skills().stream().filter(skill -> !before.contains(skill.toLowerCase(Locale.ROOT)))
                .forEach(skill -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.SKILL_ADDED, skill, null)));
        }
        if (includeCertifications) {
            now.certifications().stream().filter(certification -> !was.certifications().contains(certification))
                .forEach(certification -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.CERTIFICATION_ADDED, certification, null)));
            was.certifications().stream().filter(certification -> !now.certifications().contains(certification))
                .forEach(certification -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.CERTIFICATION_REMOVED, certification, null)));
        }
        items(changes, "mission", missions, was, now);
        items(changes, "position", positions, was, now);
        return changes;
    }

    private static void items(List<CvProfileDtos.Change> changes, String kind, List<CvProfileDtos.Item> chosen, CvProfileDtos.Facts was,
                              CvProfileDtos.Facts now) {
        if (chosen == null) {
            return;
        }
        for (CvProfileDtos.Item item : chosen) {
            String key = kind + "-" + item.id();
            CvProfileDtos.ItemFacts before = was.items().get(key);
            CvProfileDtos.ItemFacts after = now.items().get(key);
            if (after == null) {
                if (before != null) {
                    changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_REMOVED, before.title(), null));
                }
            } else if (before != null && blank(item.text()) != null) {
                List<String> fields = new ArrayList<>();
                if (!Objects.equals(before.title(), after.title())) {
                    fields.add("title");
                }
                if (!Objects.equals(before.startsOn(), after.startsOn()) || !Objects.equals(before.endsOn(), after.endsOn())) {
                    fields.add("dates");
                }
                if (!Objects.equals(before.stack(), after.stack())) {
                    fields.add("stack");
                }
                if (!fields.isEmpty()) {
                    changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_CHANGED, after.title(), fields));
                }
            }
        }
        List<String> shown = chosen.stream().map(item -> kind + "-" + item.id()).toList();
        now.items().forEach((key, facts) -> {
            if (key.startsWith(kind + "-") && !shown.contains(key) && !was.items().containsKey(key)) {
                changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_ADDED, facts.title(), null));
            }
        });
    }

    /** A new profile; the first one is the default. */
    @Transactional
    public CvProfileDtos.Profile create(Long userId, Long freelanceId, CvProfileDtos.Details details) {
        if (profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= PROFILES_MAX) {
            throw new InvalidStateException(LIMIT_REACHED);
        }
        CvProfile profile = new CvProfile();
        profile.setFreelanceId(freelanceId);
        profile.setDefaultProfile(profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId).isEmpty());
        write(profile, details);
        stamp(profile, facts(userId, freelanceId));
        return dto(profiles.save(profile));
    }

    /** Creates an already-archived profile (for GDPR workspace import without counting against the active cap). */
    @Transactional
    CvProfileDtos.Profile createArchived(Long userId, Long freelanceId, CvProfileDtos.Details details) {
        CvProfile profile = new CvProfile();
        profile.setFreelanceId(freelanceId);
        profile.setDefaultProfile(false);
        profile.setArchived(true);
        write(profile, details);
        stamp(profile, facts(userId, freelanceId));
        return dto(profiles.save(profile));
    }

    @Transactional
    public CvProfileDtos.Profile update(Long userId, Long freelanceId, Long id, CvProfileDtos.Details details) {
        CvProfile profile = owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, details.version(), profile.getVersion());
        keep(profile, CvProfileRevision.Kind.EDIT, details);
        write(profile, details);
        stamp(profile, facts(userId, freelanceId));
        return dto(profiles.saveAndFlush(profile));
    }

    /**
     * Deletes the profile; when it was the default, the oldest one left becomes it. A profile an email or an application
     * went out with is kept for what it was sent with (see Which CV works best): it is archived instead.
     */
    @Transactional
    public void delete(Long freelanceId, Long id) {
        CvProfile profile = owned(freelanceId, id);
        if (interactions.existsByCvProfileId(id) || attachments.existsByCvProfileId(id)) {
            throw new dev.swirlit.indezy.exception.ResourceInUseException("This CV profile went out with emails or applications: archive it instead");
        }
        if (profile.getTwinId() != null) {
            profiles.findByIdAndFreelanceId(profile.getTwinId(), freelanceId).ifPresent(twin -> twin.setTwinId(null));
        }
        users.unlinkPublicCvProfile(profile.getId());
        shares.deleteByProfileId(profile.getId());
        revisions.deleteByProfileId(profile.getId());
        profiles.delete(profile);
        profiles.flush();
        if (profile.isDefaultProfile()) {
            profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).stream().filter(next -> !next.isArchived()).findFirst()
                .ifPresent(next -> next.setDefaultProfile(true));
        }
    }

    /** A copy of the profile, named "… (copy)", to change on its own: not the default, without a twin. */
    @Transactional
    public CvProfileDtos.Profile duplicate(Long userId, Long freelanceId, Long id) {
        CvProfile source = owned(freelanceId, id);
        if (profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= PROFILES_MAX) {
            throw new InvalidStateException(LIMIT_REACHED);
        }
        CvProfile copy = new CvProfile();
        copy.setFreelanceId(freelanceId);
        copy.setDefaultProfile(profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId).isEmpty());
        String suffix = " (copy)";
        copy.setName(source.getName().length() + suffix.length() > CvProfile.NAME_MAX ? source.getName() : source.getName() + suffix);
        copy.setLanguage(source.getLanguage());
        copy.setHeadline(source.getHeadline());
        copy.setSummary(source.getSummary());
        copy.setSkills(source.getSkills());
        copy.setMissions(source.getMissions());
        copy.setPositions(source.getPositions());
        copy.setStyle(source.getStyle());
        copy.setAccent(source.getAccent());
        copy.setPhoto(source.getPhoto());
        copy.setAvailability(source.getAvailability());
        copy.setDailyRate(source.getDailyRate());
        copy.setShowEducation(source.getShowEducation());
        copy.setShowCertifications(source.getShowCertifications());
        copy.setShowLanguages(source.getShowLanguages());
        copy.setShowSummary(source.getShowSummary());
        stamp(copy, facts(userId, freelanceId));
        return dto(profiles.save(copy));
    }

    /** Reorders the workspace's CV profiles according to {@code orderedIds}; unlisted profiles keep their relative order after. */
    @Transactional
    public List<CvProfileDtos.Profile> reorder(Long freelanceId, List<Long> orderedIds) {
        List<CvProfile> existing = profiles.findByFreelanceIdOrdered(freelanceId);
        Map<Long, CvProfile> byId = new LinkedHashMap<>();
        existing.forEach(profile -> byId.put(profile.getId(), profile));
        int position = 0;
        for (Long id : orderedIds) {
            CvProfile profile = byId.remove(id);
            if (profile != null) {
                profile.setDisplayOrder(position++);
            }
        }
        for (CvProfile remaining : byId.values()) {
            remaining.setDisplayOrder(position++);
        }
        profiles.saveAll(existing);
        return profiles.findByFreelanceIdOrdered(freelanceId).stream().map(CvProfileService::dto).toList();
    }

    /** The default active CV profile's look (style, accent, photo) for consistent rendering of CV versions; plain without one. */
    @Transactional(readOnly = true)
    public DossierLook defaultLook(Long userId, Long freelanceId, DossierLayout layout) {
        return profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId)
            .filter(profile -> !profile.isArchived())
            .map(profile -> look(profile, userId, layout))
            .orElse(DossierLook.CLASSIC);
    }

    /**
     * Archives the profile (kept, out of the default and of the limit; the default's place goes to the oldest active
     * one) or brings it back, within the limit.
     */
    @Transactional
    public CvProfileDtos.Profile archive(Long freelanceId, Long id, boolean archived) {
        CvProfile profile = owned(freelanceId, id);
        if (archived == profile.isArchived()) {
            return dto(profile);
        }
        if (!archived && profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= PROFILES_MAX) {
            throw new InvalidStateException(LIMIT_REACHED);
        }
        profile.setArchived(archived);
        if (archived && profile.isDefaultProfile()) {
            profile.setDefaultProfile(false);
            profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).stream().filter(other -> !other.isArchived()).findFirst()
                .ifPresent(next -> next.setDefaultProfile(true));
        } else if (!archived && profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId).isEmpty()) {
            profile.setDefaultProfile(true);
        }
        return dto(profile);
    }

    @Transactional
    public CvProfileDtos.Profile makeDefault(Long freelanceId, Long id) {
        CvProfile chosen = owned(freelanceId, id);
        if (chosen.isArchived()) {
            throw new InvalidStateException("Bring the CV profile back from the archive first");
        }
        profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).forEach(profile -> profile.setDefaultProfile(profile == chosen));
        return dto(chosen);
    }

    /** The profile's headline, summary, skills, won missions and past positions, to pick from and word. */
    @Transactional(readOnly = true)
    public CvProfileDtos.Sources sources(Long userId, Long freelanceId) {
        DossierDto dossier = dossiers.dossier(userId, freelanceId, DossierLayout.NAMED);
        List<Long> missionIds = dossiers.missionIds(freelanceId);
        List<CareerDtos.Experience> experiences = career.experiences(freelanceId);
        List<CvProfileDtos.Source> missions = new ArrayList<>();
        for (int index = 0; index < Math.min(missionIds.size(), dossier.missions().size()); index++) {
            DossierDto.Mission mission = dossier.missions().get(index);
            missions.add(new CvProfileDtos.Source(missionIds.get(index), mission.role(), mission.description()));
        }
        return new CvProfileDtos.Sources(dossier.position(), dossier.summary(), dossier.skills().stream().map(DossierDto.Skill::name).toList(),
            missions, experiences.stream().map(experience -> new CvProfileDtos.Source(experience.id(), experience.title(), experience.description()))
                .toList());
    }

    /** Whether the workspace has this profile: asked before drawing one chosen earlier, which may have been deleted since. */
    @Transactional(readOnly = true)
    public boolean exists(Long freelanceId, Long id) {
        return profiles.findByIdAndFreelanceId(id, freelanceId).isPresent();
    }

    /** Whether the workspace has this profile and it is not archived. */
    @Transactional(readOnly = true)
    public boolean existsActive(Long freelanceId, Long id) {
        return profiles.findByIdAndFreelanceId(id, freelanceId).filter(profile -> !profile.isArchived()).isPresent();
    }

    /**
     * Read-only render of a CV profile for public visitors: does not write an EXPORT revision row so it is safe to call
     * from a read-only public endpoint without mutating the database, and renders PDF/DOCX outside the DB transaction.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile publicFile(Long userId, Long freelanceId, Long id, DossierLayout layout,
                                                    DocumentLanguage language, DossierFormat format) {
        Drawing drawing = transactions.read(() -> {
            CvProfile profile = inLanguage(freelanceId, owned(freelanceId, id), language);
            return new Drawing(shaped(userId, freelanceId, profile, layout),
                language == null ? profile.getLanguage() : language, look(profile, userId, layout));
        });
        return dossiers.render(drawing.dossier(), drawing.language(), format, drawing.look());
    }

    /**
     * The profile's dossier, a PDF or a Word document, in the profile's language unless another is asked; the profile as it
     * went out is kept in its history.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile file(Long userId, Long freelanceId, Long id, DossierLayout layout, DocumentLanguage language,
                                              DossierFormat format) {
        // Read (and its export kept) in a short transaction; drawn after it, which takes a moment, with no connection held.
        Drawing drawing = transactions.write(() -> drawing(userId, freelanceId, id, layout, language));
        return dossiers.render(drawing.dossier(), drawing.language(), format, drawing.look());
    }

    /** As {@link #file}: reads and records the export in a short transaction, then renders PDF/DOCX outside any DB transaction. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile fileWithin(Long userId, Long freelanceId, Long id, DossierLayout layout, DocumentLanguage language,
                                                    DossierFormat format) {
        Drawing drawing = transactions == null ? drawing(userId, freelanceId, id, layout, language) :
            transactions.write(() -> drawing(userId, freelanceId, id, layout, language));
        return dossiers.render(drawing.dossier(), drawing.language(), format, drawing.look());
    }

    private Drawing drawing(Long userId, Long freelanceId, Long id, DossierLayout layout, DocumentLanguage language) {
        CvProfile profile = inLanguage(freelanceId, owned(freelanceId, id), language);
        exported(profile);
        return new Drawing(shaped(userId, freelanceId, profile, layout), language == null ? profile.getLanguage() : language,
            look(profile, userId, layout));
    }

    /** What a dossier is drawn from: its facts as the profile shapes them, its language and its look. */
    private record Drawing(DossierDto dossier, DocumentLanguage language, DossierLook look) {
    }

    /** The dossier as the default profile draws it, kept in its history, or as the profile says without one. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile defaultFile(Long userId, Long freelanceId, DossierLayout layout, DocumentLanguage language,
                                                     DossierFormat format) {
        // Read (and its export kept) in a short transaction; drawn after it, with no connection held.
        Optional<Drawing> drawing = transactions.write(() -> profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId)
            .filter(profile -> !profile.isArchived())
            .map(profile -> {
                CvProfile drawn = inLanguage(freelanceId, profile, language);
                exported(drawn);
                DocumentLanguage chosenLanguage = language == null ? drawn.getLanguage() : language;
                return new Drawing(shaped(userId, freelanceId, drawn, layout), chosenLanguage, look(drawn, userId, layout));
            }));
        return drawing.map(drawn -> dossiers.render(drawn.dossier(), drawn.language(), format, drawn.look()))
            .orElseGet(() -> dossiers.file(userId, freelanceId, layout, language, format));
    }

    /**
     * The active CV profile closest to what is asked ({@link dev.swirlit.indezy.util.SkillNames#key skill keys}): the one
     * showing the most of the skills asked (all the profile's when it does not choose), the default on a tie or when
     * nothing is asked; none without a profile.
     */
    @Transactional(readOnly = true)
    public Optional<CvProfileDtos.Profile> closest(Long userId, Long freelanceId, java.util.Set<String> asked) {
        return closest(userId, freelanceId, List.of(asked)).getFirst();
    }

    /** As above for each set of skills asked, in their order: the profiles and the dossier read once for them all. */
    @Transactional(readOnly = true)
    public List<Optional<CvProfileDtos.Profile>> closest(Long userId, Long freelanceId, List<java.util.Set<String>> askedEach) {
        List<CvProfileDtos.Profile> active = list(freelanceId).stream().filter(profile -> !profile.archived()).toList();
        if (active.isEmpty()) {
            return askedEach.stream().map(asked -> Optional.<CvProfileDtos.Profile>empty()).toList();
        }
        List<String> all = askedEach.stream().allMatch(java.util.Set::isEmpty) ? List.of() : dossiers.dossier(userId, freelanceId, DossierLayout.NAMED)
            .skills().stream().map(DossierDto.Skill::name).toList();
        return askedEach.stream().map(asked -> {
            java.util.function.ToLongFunction<CvProfileDtos.Profile> matches = profile -> (profile.skills() == null ? all : profile.skills()).stream()
                .map(skill -> dev.swirlit.indezy.util.SkillNames.key(dev.swirlit.indezy.util.SkillNames.canonical(skill))).filter(asked::contains)
                .distinct().count();
            return active.stream().max(java.util.Comparator.comparingLong(matches)
                .thenComparing(profile -> profile.isDefault()).thenComparing(java.util.Comparator.comparing(CvProfileDtos.Profile::id).reversed()));
        }).toList();
    }

    /** The active CV profile closest to a feed offer's skills; none without a profile. */
    @Transactional(readOnly = true)
    public Optional<CvProfileDtos.Profile> closestToOffer(Long userId, Long freelanceId, Long offerId) {
        java.util.Set<String> asked = offers.findById(offerId).orElseThrow(() -> new ResourceNotFoundException("Offer not found")).getSkills().stream()
            .map(skill -> dev.swirlit.indezy.util.SkillNames.key(dev.swirlit.indezy.util.SkillNames.canonical(skill)))
            .collect(java.util.stream.Collectors.toSet());
        return closest(userId, freelanceId, asked);
    }

    /** The active CV profile closest to a pipeline opportunity's tech stack; none without a profile. */
    @Transactional(readOnly = true)
    public Optional<CvProfileDtos.Profile> closestToProject(Long userId, Long freelanceId, Long projectId) {
        if (projectRepository == null) {
            return Optional.empty();
        }
        dev.swirlit.indezy.model.Project project = projectRepository.findById(projectId)
            .filter(found -> found.getFreelance() == null || freelanceId.equals(found.getFreelance().getId()))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        String stack = Objects.toString(project.getTechStack(), "");
        java.util.Set<String> asked = java.util.Arrays.stream(stack.split("[,;/|]"))
            .map(String::strip)
            .filter(s -> !s.isEmpty())
            .map(skill -> dev.swirlit.indezy.util.SkillNames.key(dev.swirlit.indezy.util.SkillNames.canonical(skill)))
            .filter(k -> !k.isEmpty())
            .collect(java.util.stream.Collectors.toSet());
        return closest(userId, freelanceId, asked);
    }

    /** The profile, or its active twin when one is written in the language asked and it is not. */
    private CvProfile inLanguage(Long freelanceId, CvProfile profile, DocumentLanguage language) {
        if (language == null || language == profile.getLanguage() || profile.getTwinId() == null) {
            return profile;
        }
        return profiles.findByIdAndFreelanceId(profile.getTwinId(), freelanceId)
            .filter(twin -> !twin.isArchived() && twin.getLanguage() == language).orElse(profile);
    }

    /**
     * What the profile reads as, block by block, to translate into the other language: its headline and summary (the
     * profile's when it has none), then each mission and position it shows with its wording (the profile's description
     * when it has none of its own).
     */
    @Transactional(readOnly = true)
    public CvProfileDtos.Wording wording(Long userId, Long freelanceId, Long id) {
        CvProfile source = owned(freelanceId, id);
        // A twin still to create (or bring back from the archive) needs room among the active profiles.
        boolean twinActive = source.getTwinId() != null &&
            profiles.findByIdAndFreelanceId(source.getTwinId(), freelanceId).filter(twin -> !twin.isArchived()).isPresent();
        if (!twinActive && profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= PROFILES_MAX) {
            throw new InvalidStateException(LIMIT_REACHED);
        }
        CvProfileDtos.Profile profile = dto(source);
        CvProfileDtos.Sources sources = sources(userId, freelanceId);
        List<CvProfileDtos.Block> blocks = new ArrayList<>();
        add(blocks, "headline", Objects.requireNonNullElse(profile.headline(), Objects.toString(sources.headline(), "")));
        add(blocks, "summary", Objects.requireNonNullElse(profile.summary(), Objects.toString(sources.summary(), "")));
        add(blocks, "availability", profile.availability());
        shown("mission", sources.missions(), profile.missions()).forEach(block -> add(blocks, block.key(), block.text()));
        shown("position", sources.positions(), profile.positions()).forEach(block -> add(blocks, block.key(), block.text()));
        return new CvProfileDtos.Wording(profile.id(), profile.language() == DocumentLanguage.EN ? DocumentLanguage.FR : DocumentLanguage.EN, blocks);
    }

    private static void add(List<CvProfileDtos.Block> blocks, String key, String text) {
        if (text != null && !text.isBlank()) {
            blocks.add(new CvProfileDtos.Block(key, text.strip()));
        }
    }

    /** The items a profile shows, in its order, each with its own wording or the profile's description. */
    private static List<CvProfileDtos.Block> shown(String kind, List<CvProfileDtos.Source> sources, List<CvProfileDtos.Item> chosen) {
        Map<Long, CvProfileDtos.Source> byId = new LinkedHashMap<>();
        sources.forEach(source -> byId.put(source.id(), source));
        List<CvProfileDtos.Item> items = chosen != null ? chosen : sources.stream().map(source -> new CvProfileDtos.Item(source.id(), null)).toList();
        return items.stream().filter(item -> byId.containsKey(item.id()))
            .map(item -> new CvProfileDtos.Block(kind + "-" + item.id(), blank(item.text()) != null ? item.text().strip() : byId.get(item.id()).description()))
            .toList();
    }

    /**
     * Writes the profile's twin in the other language with the blocks translated (a block not translated kept as it
     * was): the same skills, and the same missions and positions in the same order, each with its translated wording.
     * A profile without a twin gets one, named after it; the two are linked both ways.
     */
    @Transactional
    public CvProfileDtos.Profile saveTwin(Long userId, Long freelanceId, Long id, Map<String, String> translated) {
        CvProfile source = owned(freelanceId, id);
        DocumentLanguage language = source.getLanguage() == DocumentLanguage.EN ? DocumentLanguage.FR : DocumentLanguage.EN;
        CvProfile twin = source.getTwinId() == null ? null : profiles.findByIdAndFreelanceId(source.getTwinId(), freelanceId).orElse(null);
        if (twin == null) {
            if (profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= PROFILES_MAX) {
                throw new InvalidStateException(LIMIT_REACHED);
            }
            twin = new CvProfile();
            twin.setFreelanceId(freelanceId);
            String suffix = " (" + language.name() + ")";
            twin.setName(source.getName().length() + suffix.length() > CvProfile.NAME_MAX ? source.getName() : source.getName() + suffix);
        } else if (twin.isArchived()) {
            if (profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= PROFILES_MAX) {
                throw new InvalidStateException(LIMIT_REACHED);
            }
            twin.setArchived(false);
        }
        if (twin.getId() != null) {
            keep(twin, CvProfileRevision.Kind.TRANSLATION, null);
        }
        twin.setLanguage(language);
        twin.setHeadline(cut(translated.get("headline"), 120));
        twin.setSummary(cut(translated.get("summary"), CvProfileDtos.SUMMARY_MAX));
        twin.setSkills(source.getSkills());
        twin.setStyle(source.getStyle());
        twin.setAccent(source.getAccent());
        twin.setPhoto(source.getPhoto());
        // The availability line is wording, translated with the rest (kept as it is when the AI left it out); the rate is a fact.
        String translatedAvailability = cut(translated.get("availability"), CvProfile.AVAILABILITY_MAX);
        twin.setAvailability(translatedAvailability != null ? translatedAvailability : source.getAvailability());
        twin.setDailyRate(source.getDailyRate());
        twin.setShowEducation(source.getShowEducation());
        twin.setShowCertifications(source.getShowCertifications());
        twin.setShowLanguages(source.getShowLanguages());
        twin.setShowSummary(source.getShowSummary());
        CvProfileDtos.Profile from = dto(source);
        twin.setMissions(json(twinItems("mission", from.missions(), dossiers.missionIds(freelanceId), translated)));
        twin.setPositions(json(twinItems("position", from.positions(), career.experiences(freelanceId).stream().map(CareerDtos.Experience::id).toList(),
            translated)));
        stamp(twin, facts(userId, freelanceId));
        twin = profiles.save(twin);
        twin.setTwinId(source.getId());
        source.setTwinId(twin.getId());
        return dto(twin);
    }

    /**
     * The source's items, in its order (all of the profile's, in the profile's order, when it shows all), each with its
     * translated wording; an item without any stays as the profile says.
     */
    static List<CvProfileDtos.Item> twinItems(String kind, List<CvProfileDtos.Item> chosen, List<Long> allIds, Map<String, String> translated) {
        List<Long> ids = chosen != null ? chosen.stream().map(CvProfileDtos.Item::id).toList() : allIds;
        return ids.stream().map(itemId -> new CvProfileDtos.Item(itemId, cut(translated.get(kind + "-" + itemId), CvProfileDtos.TEXT_MAX))).toList();
    }

    private static String cut(String text, int max) {
        String clean = blank(text);
        return clean == null || clean.length() <= max ? clean : clean.substring(0, max);
    }

    /** The profile's dossier as it is drawn, named or anonymized: what a shared link shows of it. */
    @Transactional(readOnly = true)
    public DossierDto shapedDossier(Long userId, Long freelanceId, Long id, DossierLayout layout) {
        return shaped(userId, freelanceId, owned(freelanceId, id), layout);
    }

    private DossierDto shaped(Long userId, Long freelanceId, CvProfile profile, DossierLayout layout) {
        return shape(dossiers.dossier(userId, freelanceId, layout), dossiers.missionIds(freelanceId),
            career.experiences(freelanceId).stream().map(CareerDtos.Experience::id).toList(), dto(profile));
    }

    /**
     * The dossier with a profile's choices: its headline and summary instead of the profile's, the skills it names in its
     * order (those the profile no longer holds left out), the missions and positions it names in its order with its
     * wording (those gone from the profile left out); a choice left null keeps the profile's. The facts stay the dossier's.
     */
    public static DossierDto shape(DossierDto dossier, List<Long> missionIds, List<Long> positionIds, CvProfileDtos.Profile profile) {
        List<DossierDto.Skill> skills = dossier.skills();
        if (profile.skills() != null) {
            Map<String, DossierDto.Skill> byName = new LinkedHashMap<>();
            dossier.skills().forEach(skill -> byName.putIfAbsent(
                dev.swirlit.indezy.util.SkillNames.key(dev.swirlit.indezy.util.SkillNames.canonical(skill.name())), skill));
            skills = profile.skills().stream()
                .map(name -> byName.remove(dev.swirlit.indezy.util.SkillNames.key(dev.swirlit.indezy.util.SkillNames.canonical(name))))
                .filter(Objects::nonNull).toList();
        }
        String summary = Boolean.FALSE.equals(profile.showSummary()) ? null :
            (blank(profile.summary()) == null ? dossier.summary() : profile.summary().strip());
        return new DossierDto(dossier.name(), blank(profile.headline()) == null ? dossier.position() : profile.headline().strip(), dossier.city(),
            dossier.contact(), summary, skills,
            Boolean.FALSE.equals(profile.showLanguages()) ? List.of() : dossier.languages(),
            Boolean.FALSE.equals(profile.showCertifications()) ? List.of() : dossier.certifications(),
            items(dossier.missions(), missionIds, profile.missions()),
            items(dossier.positions(), positionIds, profile.positions()),
            Boolean.FALSE.equals(profile.showEducation()) ? List.of() : dossier.education(), null, null)
            .withTerms(profile.availability(), profile.dailyRate());
    }

    private static List<DossierDto.Mission> items(List<DossierDto.Mission> items, List<Long> ids, List<CvProfileDtos.Item> chosen) {
        if (chosen == null) {
            return items;
        }
        Map<Long, DossierDto.Mission> byId = new LinkedHashMap<>();
        for (int index = 0; index < Math.min(items.size(), ids.size()); index++) {
            byId.put(ids.get(index), items.get(index));
        }
        List<DossierDto.Mission> shown = new ArrayList<>();
        for (CvProfileDtos.Item item : chosen) {
            DossierDto.Mission mission = byId.remove(item.id());
            if (mission != null) {
                String text = blank(item.text());
                shown.add(text == null ? mission : new DossierDto.Mission(mission.role(), mission.client(), mission.startsOn(), mission.endsOn(),
                    mission.stack(), cut(text, CvProfileDtos.TEXT_MAX)));
            }
        }
        return shown;
    }

    /** A profile keeps at most this many revisions, the oldest dropped first. */
    static final int REVISIONS_MAX = 20;

    /** The profile's settings as {@link CvProfileDtos.Details}. */
    static CvProfileDtos.Details details(CvProfile profile) {
        CvProfileDtos.Profile dto = dto(profile);
        return new CvProfileDtos.Details(dto.name(), dto.language(), dto.headline(), dto.summary(), dto.skills(), dto.missions(), dto.positions(),
            dto.style(), dto.accent(), dto.photo(), dto.availability(), dto.dailyRate(), null,
            dto.showEducation(), dto.showCertifications(), dto.showLanguages(), dto.showSummary());
    }

    /**
     * Keeps the profile as it is before {@code kind} changes it, unless the change leaves it as it was ({@code next}, when
     * known); the oldest revisions past {@link #REVISIONS_MAX} go.
     */
    private void keep(CvProfile profile, CvProfileRevision.Kind kind, CvProfileDtos.Details next) {
        CvProfileDtos.Details before = details(profile);
        if (next != null) {
            CvProfile after = new CvProfile();
            write(after, next);
            if (details(after).equals(before)) {
                return;
            }
        }
        save(profile, kind, before);
    }

    /** Keeps the profile as it goes out in a download, unless the latest revision kept is that same download. */
    private void exported(CvProfile profile) {
        CvProfileDtos.Details now = details(profile);
        List<CvProfileRevision> kept = revisions.findByProfileIdOrderByCreatedAtDescIdDesc(profile.getId());
        if (!kept.isEmpty() && kept.getFirst().getKind() == CvProfileRevision.Kind.EXPORT &&
            JSON.readValue(kept.getFirst().getDetails(), CvProfileDtos.Details.class).equals(now)) {
            return;
        }
        save(profile, CvProfileRevision.Kind.EXPORT, now);
    }

    private void save(CvProfile profile, CvProfileRevision.Kind kind, CvProfileDtos.Details details) {
        CvProfileRevision revision = new CvProfileRevision();
        revision.setFreelanceId(profile.getFreelanceId());
        revision.setProfileId(profile.getId());
        revision.setKind(kind);
        revision.setDetails(JSON.writeValueAsString(details));
        revisions.save(revision);
        List<CvProfileRevision> kept = revisions.findByProfileIdOrderByCreatedAtDescIdDesc(profile.getId());
        if (kept.size() > REVISIONS_MAX) {
            revisions.deleteAll(kept.subList(REVISIONS_MAX, kept.size()));
        }
    }

    /** The profile's revisions, the latest first. */
    @Transactional(readOnly = true)
    public List<CvProfileDtos.Revision> history(Long freelanceId, Long id) {
        owned(freelanceId, id);
        return revisions.findByProfileIdOrderByCreatedAtDescIdDesc(id).stream().map(CvProfileService::revision).toList();
    }

    /** All the workspace's revisions, for its data export. */
    @Transactional(readOnly = true)
    public List<CvProfileDtos.Revision> exportHistory(Long freelanceId) {
        return revisions.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream().map(CvProfileService::revision).toList();
    }

    /** The profile set back as a revision has it; the profile as it was is kept as a revision itself. */
    @Transactional
    public CvProfileDtos.Profile restore(Long userId, Long freelanceId, Long id, Long revisionId) {
        CvProfile profile = owned(freelanceId, id);
        CvProfileRevision revision = revisions.findByIdAndProfileId(revisionId, id)
            .orElseThrow(() -> new ResourceNotFoundException("CV profile revision not found"));
        CvProfileDtos.Details details = JSON.readValue(revision.getDetails(), CvProfileDtos.Details.class);
        keep(profile, CvProfileRevision.Kind.RESTORE, details);
        write(profile, details);
        stamp(profile, facts(userId, freelanceId));
        return dto(profile);
    }

    private static CvProfileDtos.Revision revision(CvProfileRevision revision) {
        return new CvProfileDtos.Revision(revision.getId(), revision.getProfileId(), revision.getKind().name(), revision.getCreatedAt(),
            JSON.readValue(revision.getDetails(), CvProfileDtos.Details.class));
    }

    private CvProfile owned(Long freelanceId, Long id) {
        return profiles.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("CV profile not found"));
    }

    private static void write(CvProfile profile, CvProfileDtos.Details details) {
        profile.setName(details.name().strip());
        profile.setLanguage(details.language() == null ? DocumentLanguage.FR : details.language());
        profile.setHeadline(blank(details.headline()));
        profile.setSummary(blank(details.summary()));
        profile.setSkills(details.skills() == null ? null : JSON.writeValueAsString(
            details.skills().stream().filter(Objects::nonNull).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList()));
        profile.setMissions(json(details.missions()));
        profile.setPositions(json(details.positions()));
        profile.setStyle(details.style() == null ? DossierStyle.CLASSIC : details.style());
        profile.setAccent(blank(details.accent()) == null ? null : details.accent().strip().toUpperCase(Locale.ROOT));
        profile.setPhoto(Boolean.TRUE.equals(details.photo()) ? Boolean.TRUE : null);
        profile.setAvailability(blank(details.availability()));
        profile.setDailyRate(details.dailyRate());
        profile.setShowEducation(Boolean.FALSE.equals(details.showEducation()) ? Boolean.FALSE : null);
        profile.setShowCertifications(Boolean.FALSE.equals(details.showCertifications()) ? Boolean.FALSE : null);
        profile.setShowLanguages(Boolean.FALSE.equals(details.showLanguages()) ? Boolean.FALSE : null);
        profile.setShowSummary(Boolean.FALSE.equals(details.showSummary()) ? Boolean.FALSE : null);
    }

    /** How the profile's dossier looks for the account: its layout, colour and, named and when the profile shows it, the account's photo. */
    private DossierLook look(CvProfile profile, Long userId, DossierLayout layout) {
        byte[] photo = Boolean.TRUE.equals(profile.getPhoto()) && layout != DossierLayout.ANONYMOUS ?
            users.findById(userId).map(user -> DossierLook.photo(user.getAvatarImage())).orElse(null) : null;
        return new DossierLook(profile.getStyle(), profile.getAccent(), photo);
    }

    /**
     * What a profile written as {@code details} would look like, unsaved: its dossier's page at {@code page} (from 1) as a
     * PNG image, with how many pages it has, named or anonymized, drawn from the profile's facts.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public dev.swirlit.indezy.pdf.PagePreview preview(Long userId, Long freelanceId, CvProfileDtos.Details details, DossierLayout layout, int page) {
        CvProfile draft = new CvProfile();
        write(draft, details);
        // Read in a short transaction; the page drawn after it (a second for a page with a photo), no connection held.
        Drawing drawing = transactions.read(() -> new Drawing(shape(dossiers.dossier(userId, freelanceId, layout), dossiers.missionIds(freelanceId),
            career.experiences(freelanceId).stream().map(CareerDtos.Experience::id).toList(), dto(draft)), draft.getLanguage(), look(draft, userId, layout)));
        return dossiers.preview(drawing.dossier(), drawing.language(), drawing.look(), page);
    }

    private static String json(List<CvProfileDtos.Item> items) {
        if (items == null) {
            return null;
        }
        Map<Long, CvProfileDtos.Item> byId = new LinkedHashMap<>();
        items.forEach(item -> byId.putIfAbsent(item.id(), new CvProfileDtos.Item(item.id(), blank(item.text()))));
        return JSON.writeValueAsString(List.copyOf(byId.values()));
    }

    static CvProfileDtos.Profile dto(CvProfile profile) {
        return new CvProfileDtos.Profile(profile.getId(), profile.getName(), profile.isDefaultProfile(), profile.getLanguage(), profile.getHeadline(),
            profile.getSummary(), profile.getSkills() == null ? null : Arrays.asList(JSON.readValue(profile.getSkills(), String[].class)),
            read(profile.getMissions()), read(profile.getPositions()), profile.getUpdatedAt(), profile.getTwinId(), profile.isArchived(),
            profile.getStyle() == null ? DossierStyle.CLASSIC : profile.getStyle(), profile.getAccent(), Boolean.TRUE.equals(profile.getPhoto()), List.of(),
            profile.getAvailability(), profile.getDailyRate(), profile.getVersion(),
            !Boolean.FALSE.equals(profile.getShowEducation()), !Boolean.FALSE.equals(profile.getShowCertifications()),
            !Boolean.FALSE.equals(profile.getShowLanguages()), !Boolean.FALSE.equals(profile.getShowSummary()), profile.getDisplayOrder());
    }

    private static List<CvProfileDtos.Item> read(String json) {
        return json == null ? null : Arrays.asList(JSON.readValue(json, CvProfileDtos.Item[].class));
    }

    private static String blank(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
