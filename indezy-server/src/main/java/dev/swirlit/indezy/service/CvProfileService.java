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
import dev.swirlit.indezy.pdf.DossierLook;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.CvProfileRevisionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final CvProfileTwinService twins = new CvProfileTwinService();
    private dev.swirlit.indezy.repository.ProjectRepository projectRepository;
    private dev.swirlit.indezy.repository.ScheduledContactEmailRepository scheduledEmails;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjectRepository(dev.swirlit.indezy.repository.ProjectRepository repo) {
        this.projectRepository = repo;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setScheduledEmails(dev.swirlit.indezy.repository.ScheduledContactEmailRepository repo) {
        this.scheduledEmails = repo;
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
            return profile.getFacts() == null ? dto :
                dto.with(changes(CvProfileMatchingAndTwinHelper.readFacts(profile.getFacts()), now, dto));
        }).toList();
    }

    /** The wording reviewed against the facts as they are now: the profile is in step again. */
    @Transactional
    public CvProfileDtos.Profile review(Long userId, Long freelanceId, Long id) {
        return review(userId, freelanceId, id, null);
    }

    /** The wording reviewed against the facts as they are now, with optional optimistic-lock check. */
    @Transactional
    public CvProfileDtos.Profile review(Long userId, Long freelanceId, Long id, Long version) {
        CvProfile profile = owned(freelanceId, id);
        OptimisticLocks.check(profile, version);
        stamp(profile, facts(userId, freelanceId));
        return dto(profiles.saveAndFlush(profile));
    }

    /** The profile's facts now: its skills and certifications, its won missions' and past positions' title, dates and stack by key. */
    CvProfileDtos.Facts facts(Long userId, Long freelanceId) {
        return CvProfileMatchingAndTwinHelper.facts(dossiers, career, userId, freelanceId);
    }

    private static void stamp(CvProfile profile, CvProfileDtos.Facts facts) {
        CvProfileMatchingAndTwinHelper.stamp(profile, facts);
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
        return CvProfileDiff.changes(was, now, skills, missions, positions, includeCertifications);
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
        if (scheduledEmails != null) {
            scheduledEmails.clearCvProfile(profile.getId());
        }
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
        profiles.saveAllAndFlush(existing);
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
        return archive(freelanceId, id, archived, null);
    }

    @Transactional
    public CvProfileDtos.Profile archive(Long freelanceId, Long id, boolean archived, Long version) {
        CvProfile profile = owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, version, profile.getVersion());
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
        return dto(profiles.saveAndFlush(profile));
    }

    @Transactional
    public CvProfileDtos.Profile makeDefault(Long freelanceId, Long id) {
        return makeDefault(freelanceId, id, null);
    }

    @Transactional
    public CvProfileDtos.Profile makeDefault(Long freelanceId, Long id, Long version) {
        CvProfile chosen = owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, version, chosen.getVersion());
        if (chosen.isArchived()) {
            throw new InvalidStateException("Bring the CV profile back from the archive first");
        }
        profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).forEach(profile -> profile.setDefaultProfile(profile == chosen));
        return dto(profiles.saveAndFlush(chosen));
    }

    /** The profile's headline, summary, skills, won missions and past positions, to pick from and word. */
    @Transactional(readOnly = true)
    public CvProfileDtos.Sources sources(Long userId, Long freelanceId) {
        return CvProfileMatchingAndTwinHelper.sources(dossiers, career, userId, freelanceId);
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
        return CvProfileMatchingAndTwinHelper.closest(list(freelanceId), dossiers, userId, freelanceId, askedEach);
    }

    /** The active CV profile closest to a feed offer's skills; none without a profile. */
    @Transactional(readOnly = true)
    public Optional<CvProfileDtos.Profile> closestToOffer(Long userId, Long freelanceId, Long offerId) {
        return closest(userId, freelanceId, CvProfileMatchingAndTwinHelper.offerSkillKeys(offers, offerId));
    }

    /** The active CV profile closest to a pipeline opportunity's tech stack; none without a profile. */
    @Transactional(readOnly = true)
    public Optional<CvProfileDtos.Profile> closestToProject(Long userId, Long freelanceId, Long projectId) {
        if (projectRepository == null) {
            return Optional.empty();
        }
        return closest(userId, freelanceId, CvProfileMatchingAndTwinHelper.projectSkillKeys(projectRepository, freelanceId, projectId));
    }

    /** The profile, or its active twin when one is written in the language asked and it is not. */
    private CvProfile inLanguage(Long freelanceId, CvProfile profile, DocumentLanguage language) {
        return CvProfileMatchingAndTwinHelper.inLanguage(profiles, freelanceId, profile, language);
    }

    /**
     * What the profile reads as, block by block, to translate into the other language: its headline and summary (the
     * profile's when it has none), then each mission and position it shows with its wording (the profile's description
     * when it has none of its own).
     */
    @Transactional(readOnly = true)
    public CvProfileDtos.Wording wording(Long userId, Long freelanceId, Long id) {
        return twins.wording(owned(freelanceId, id), freelanceId, profiles, () -> sources(userId, freelanceId));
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
        CvProfile twin = twins.prepareTwin(source, freelanceId, language, profiles);
        if (twin.getId() != null) {
            keep(twin, CvProfileRevision.Kind.TRANSLATION, null);
        }
        List<Long> positionIds = career.experiences(freelanceId).stream().map(CareerDtos.Experience::id).toList();
        twins.applyTranslation(source, twin, language, translated, dossiers.missionIds(freelanceId), positionIds);
        stamp(twin, facts(userId, freelanceId));
        twin = profiles.saveAndFlush(twin);
        twin.setTwinId(source.getId());
        source.setTwinId(twin.getId());
        return dto(profiles.saveAndFlush(twin));
    }

    /**
     * The source's items, in its order (all of the profile's, in the profile's order, when it shows all), each with its
     * translated wording; an item without any stays as the profile says.
     */
    static List<CvProfileDtos.Item> twinItems(String kind, List<CvProfileDtos.Item> chosen, List<Long> allIds, Map<String, String> translated) {
        return CvProfileTwinService.twinItems(kind, chosen, allIds, translated);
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
        return CvProfileTwinService.shape(dossier, missionIds, positionIds, profile);
    }

    /** A profile keeps at most this many revisions, the oldest dropped first. */
    static final int REVISIONS_MAX = CvProfileRevisionService.REVISIONS_MAX;

    private CvProfileRevisionService revisionService() {
        return new CvProfileRevisionService(revisions);
    }

    /** The profile's settings as {@link CvProfileDtos.Details}. */
    static CvProfileDtos.Details details(CvProfile profile) {
        return CvProfileMatchingAndTwinHelper.details(profile);
    }

    private void keep(CvProfile profile, CvProfileRevision.Kind kind, CvProfileDtos.Details next) {
        revisionService().keep(profile, kind, next);
    }

    private void exported(CvProfile profile) {
        revisionService().exported(profile);
    }

    /** The profile's revisions, the latest first. */
    @Transactional(readOnly = true)
    public List<CvProfileDtos.Revision> history(Long freelanceId, Long id) {
        owned(freelanceId, id);
        return revisionService().history(id);
    }

    /** All the workspace's revisions, for its data export. */
    @Transactional(readOnly = true)
    public List<CvProfileDtos.Revision> exportHistory(Long freelanceId) {
        return revisionService().exportHistory(freelanceId);
    }

    /** The profile set back as a revision has it; the profile as it was is kept as a revision itself. */
    @Transactional
    public CvProfileDtos.Profile restore(Long userId, Long freelanceId, Long id, Long revisionId) {
        return restore(userId, freelanceId, id, revisionId, null);
    }

    /** The profile set back as a revision has it; the profile as it was is kept as a revision itself. */
    @Transactional
    public CvProfileDtos.Profile restore(Long userId, Long freelanceId, Long id, Long revisionId, Long version) {
        CvProfile profile = owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, version, profile.getVersion());
        CvProfileDtos.Details details = revisionService().loadRevisionDetails(id, revisionId);
        keep(profile, CvProfileRevision.Kind.RESTORE, details);
        write(profile, details);
        stamp(profile, facts(userId, freelanceId));
        return dto(profiles.saveAndFlush(profile));
    }

    private CvProfile owned(Long freelanceId, Long id) {
        return profiles.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("CV profile not found"));
    }

    static void write(CvProfile profile, CvProfileDtos.Details details) {
        CvProfileMatchingAndTwinHelper.write(profile, details);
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

    static String json(List<CvProfileDtos.Item> items) {
        return CvProfileMatchingAndTwinHelper.json(items);
    }

    static CvProfileDtos.Profile dto(CvProfile profile) {
        return CvProfileMatchingAndTwinHelper.dto(profile);
    }
}
