package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.CvRewriteAiService;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvVersion;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.CvVersionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * CV versions (see docs/features.md#cv-profiles): the wording of a dossier tailored to an opportunity, saved and dated
 * with it, each save a new version, drawn again from the profile's facts as they are when it is downloaded. Each text
 * stays with the mission or position it was written for, and a version whose facts changed since is flagged to review.
 */
@Service
@RequiredArgsConstructor
public class CvVersionService {

    /** At most this many versions are kept per opportunity. */
    static final int VERSIONS_MAX = 30;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CvVersionRepository versions;
    private final DossierService dossiers;
    private final CvRewriteAiService rewrites;
    private final CvProfileService profiles;
    private final CareerService career;
    private final CvShareRepository shares;
    private dev.swirlit.indezy.repository.ContactInteractionRepository interactions;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setInteractions(dev.swirlit.indezy.repository.ContactInteractionRepository repo) {
        this.interactions = repo;
    }

    /** A version to keep: its label (none for the date only), its language, the wording kept in the review. */
    public record VersionRequest(@Size(max = CvVersion.LABEL_MAX) String label, DocumentLanguage language,
                                 @NotNull @Valid CvRewriteAiService.Reviewed wording) {
    }

    /** A version's new label; none for the date only. */
    public record LabelRequest(@Size(max = CvVersion.LABEL_MAX) String label, Long version) {

        public LabelRequest(String label) {
            this(label, null);
        }
    }

    /**
     * A version kept, with its wording, its texts numbered as the missions and positions are listed now; and what changed
     * since in the facts it relies on (listed with the opportunity's versions only).
     */
    public record Version(Long id, Long projectId, String label, DocumentLanguage language, LocalDateTime createdAt,
                          CvRewriteAiService.Reviewed wording, List<CvProfileDtos.Change> changes, Long version) {

        public Version {
            changes = changes == null ? List.of() : List.copyOf(changes);
        }

        public Version(Long id, Long projectId, String label, DocumentLanguage language, LocalDateTime createdAt,
                       CvRewriteAiService.Reviewed wording, List<CvProfileDtos.Change> changes) {
            this(id, projectId, label, language, createdAt, wording, changes, null);
        }
    }

    /** The won missions' and past positions' ids, in the order the dossier lists them: text {@code n} is the {@code n}th's. */
    record Anchors(List<Long> missions, List<Long> positions) {

        Anchors {
            missions = missions == null ? List.of() : List.copyOf(missions);
            positions = positions == null ? List.of() : List.copyOf(positions);
        }
    }

    /** The opportunity's versions, the latest first, each with what changed since in the facts it relies on. */
    @Transactional(readOnly = true)
    public List<Version> list(Long userId, Long freelanceId, Long projectId) {
        List<CvVersion> kept = versions.findByProjectIdOrderByCreatedAtDescIdDesc(projectId);
        if (kept.isEmpty()) {
            return List.of();
        }
        Anchors now = anchors(freelanceId);
        CvProfileDtos.Facts facts = kept.stream().anyMatch(version -> version.getFacts() != null) ? profiles.facts(userId, freelanceId) : null;
        return kept.stream().map(version -> dto(version, now, facts)).toList();
    }

    /** All the workspace's versions, for its data export. */
    @Transactional(readOnly = true)
    public List<Version> export(Long freelanceId) {
        Anchors now = anchors(freelanceId);
        return versions.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream().map(version -> dto(version, now, null)).toList();
    }

    @Transactional
    public Version create(Long userId, Long freelanceId, Long projectId, VersionRequest request) {
        if (versions.countByProjectId(projectId) >= VERSIONS_MAX) {
            throw new InvalidStateException("This opportunity already keeps " + VERSIONS_MAX + " CV versions: delete one first");
        }
        CvVersion version = new CvVersion();
        version.setFreelanceId(freelanceId);
        version.setProjectId(projectId);
        version.setLabel(request.label() == null || request.label().isBlank() ? null : request.label().strip());
        version.setLanguage(request.language() == null ? DocumentLanguage.FR : request.language());
        version.setWording(JSON.writeValueAsString(request.wording()));
        stamp(version, userId, freelanceId);
        return dto(versions.save(version), anchors(freelanceId), null);
    }

    /** The version renamed; its wording, and what changed since in the facts it relies on, stay as they were. */
    @Transactional
    public Version rename(Long userId, Long freelanceId, Long projectId, Long id, LabelRequest request) {
        CvVersion version = owned(projectId, id);
        OptimisticLocks.check(CvVersion.class, id, request.version(), version.getVersion());
        version.setLabel(request.label() == null || request.label().isBlank() ? null : request.label().strip());
        CvVersion saved = versions.saveAndFlush(version);
        return dto(saved, anchors(freelanceId), saved.getFacts() == null ? null : profiles.facts(userId, freelanceId));
    }

    /** The wording looked over against the facts as they are now: the version is in step again, its texts with the same items. */
    @Transactional
    public Version reviewed(Long userId, Long freelanceId, Long projectId, Long id) {
        return reviewed(userId, freelanceId, projectId, id, null);
    }

    /** Marks a CV version reviewed, checking optimistic-lock version when supplied and flushing so the returned version is current. */
    @Transactional
    public Version reviewed(Long userId, Long freelanceId, Long projectId, Long id, Long expectedVersion) {
        CvVersion version = owned(projectId, id);
        OptimisticLocks.check(CvVersion.class, id, expectedVersion, version.getVersion());
        version.setWording(JSON.writeValueAsString(wording(version, anchors(freelanceId))));
        stamp(version, userId, freelanceId);
        return dto(versions.saveAndFlush(version), anchors(freelanceId), null);
    }

    private Transactions tx = Transactions.inline();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.tx = transactions;
        }
    }

    /** The version's dossier, named or anonymized, as a PDF or a Word document, drawn from the profile's facts now. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile file(Long userId, Long freelanceId, Long projectId, Long id, DossierLayout layout, DossierFormat format) {
        return renderOutsideTx(userId, freelanceId, () -> dto(owned(projectId, id), anchors(freelanceId), null), layout, format);
    }

    /** Whether the version is one of the opportunity's in the workspace; asked rather than thrown inside another transaction. */
    @Transactional(readOnly = true)
    public boolean exists(Long freelanceId, Long projectId, Long id) {
        return versions.findByIdAndProjectId(id, projectId).filter(version -> version.getFreelanceId().equals(freelanceId)).isPresent();
    }

    /** A version's label and the opportunity it was kept with, to name a link sharing it by. */
    public record Named(String label, Long projectId) {
    }

    /** The workspace's versions by id, named, without reading their wording. */
    @Transactional(readOnly = true)
    public Map<Long, Named> named(Long freelanceId) {
        return versions.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream()
            .collect(Collectors.toMap(CvVersion::getId, version -> new Named(version.getLabel(), version.getProjectId()), (first, second) -> first));
    }

    /** A version of the workspace, whichever opportunity it was kept with (a link sharing it names only the version). */
    @Transactional(readOnly = true)
    public Version find(Long freelanceId, Long id) {
        return dto(versions.findById(id).filter(version -> version.getFreelanceId().equals(freelanceId))
            .orElseThrow(() -> new ResourceNotFoundException("CV version not found")), anchors(freelanceId), null);
    }

    /** The version's dossier as it reads, named or anonymized, from the profile's facts now. */
    @Transactional(readOnly = true)
    public DossierDto shapedDossier(Long userId, Long freelanceId, Long id, DossierLayout layout) {
        return CvRewriteAiService.applied(dossiers.dossier(userId, freelanceId, layout), find(freelanceId, id).wording());
    }

    /** A version of the workspace's dossier, as {@link #file} draws it. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile file(Long userId, Long freelanceId, Long id, DossierLayout layout, DossierFormat format) {
        return renderOutsideTx(userId, freelanceId, () -> find(freelanceId, id), layout, format);
    }

    private ActivityReportService.PdfFile renderOutsideTx(Long userId, Long freelanceId, java.util.function.Supplier<Version> versionSupplier,
                                                          DossierLayout layout, DossierFormat format) {
        record RenderInput(DossierDto dossier, DocumentLanguage language, dev.swirlit.indezy.pdf.DossierLook look) {
        }
        RenderInput input = tx.read(() -> {
            Version version = versionSupplier.get();
            DossierDto shaped = CvRewriteAiService.applied(dossiers.dossier(userId, freelanceId, layout), version.wording());
            return new RenderInput(shaped, version.language(), profiles.defaultLook(userId, freelanceId, layout));
        });
        return dossiers.render(input.dossier(), input.language(), format, input.look());
    }

    /** The version's wording as a review again, against the profile as it is now, to edit and keep as a new version. */
    @Transactional(readOnly = true)
    public CvRewriteAiService.CvRewrite review(Long userId, Long freelanceId, Long projectId, Long id) {
        return rewrites.restored(userId, freelanceId, dto(owned(projectId, id), anchors(freelanceId), null).wording());
    }

    @Transactional
    public void delete(Long projectId, Long id) {
        CvVersion version = owned(projectId, id);
        if (interactions != null) {
            interactions.clearCvVersion(version.getId());
        }
        // Its links go with it: they would only answer "invalid or expired".
        shares.deleteByVersionId(version.getId());
        versions.delete(version);
    }

    private CvVersion owned(Long projectId, Long id) {
        return versions.findByIdAndProjectId(id, projectId).orElseThrow(() -> new ResourceNotFoundException("CV version not found"));
    }

    private Anchors anchors(Long freelanceId) {
        return new Anchors(dossiers.missionIds(freelanceId), career.experiences(freelanceId).stream().map(CareerDtos.Experience::id).toList());
    }

    private void stamp(CvVersion version, Long userId, Long freelanceId) {
        version.setAnchors(JSON.writeValueAsString(anchors(freelanceId)));
        version.setFacts(JSON.writeValueAsString(profiles.facts(userId, freelanceId)));
    }

    /** {@code facts}: the profile's now, to tell what changed since the version was kept; null to leave it out. */
    private static Version dto(CvVersion version, Anchors now, CvProfileDtos.Facts facts) {
        CvRewriteAiService.Reviewed kept = JSON.readValue(version.getWording(), CvRewriteAiService.Reviewed.class);
        Anchors anchors = version.getAnchors() == null ? null : JSON.readValue(version.getAnchors(), Anchors.class);
        List<CvProfileDtos.Change> changes = facts == null || version.getFacts() == null || anchors == null ? List.of() :
            CvProfileService.changes(JSON.readValue(version.getFacts(), CvProfileDtos.Facts.class), facts,
                kept.skills().isEmpty() ? null : kept.skills(), items(kept.missions(), anchors.missions()), items(kept.positions(), anchors.positions()));
        return new Version(version.getId(), version.getProjectId(), version.getLabel(), version.getLanguage(), version.getCreatedAt(),
            anchors == null ? kept : renumbered(kept, anchors, now), changes, version.getVersion());
    }

    private static CvRewriteAiService.Reviewed wording(CvVersion version, Anchors now) {
        CvRewriteAiService.Reviewed kept = JSON.readValue(version.getWording(), CvRewriteAiService.Reviewed.class);
        return version.getAnchors() == null ? kept : renumbered(kept, JSON.readValue(version.getAnchors(), Anchors.class), now);
    }

    /** The wording with each text numbered as its mission or position is listed now; a text whose item is gone is left out. */
    static CvRewriteAiService.Reviewed renumbered(CvRewriteAiService.Reviewed wording, Anchors kept, Anchors now) {
        return new CvRewriteAiService.Reviewed(wording.headline(), wording.summary(), wording.skills(),
            renumbered(wording.missions(), kept.missions(), now.missions()), renumbered(wording.positions(), kept.positions(), now.positions()));
    }

    private static List<CvRewriteAiService.Text> renumbered(List<CvRewriteAiService.Text> texts, List<Long> kept, List<Long> now) {
        List<CvRewriteAiService.Text> found = new ArrayList<>();
        for (CvRewriteAiService.Text text : texts) {
            Long id = text == null || text.number() < 1 || text.number() > kept.size() ? null : kept.get(text.number() - 1);
            int index = id == null ? -1 : now.indexOf(id);
            if (index >= 0) {
                found.add(new CvRewriteAiService.Text(index + 1, text.description()));
            }
        }
        return found;
    }

    /** The items the texts word, by their ids when kept. */
    private static List<CvProfileDtos.Item> items(List<CvRewriteAiService.Text> texts, List<Long> kept) {
        return texts.stream().filter(Objects::nonNull).filter(text -> text.number() >= 1 && text.number() <= kept.size())
            .map(text -> new CvProfileDtos.Item(kept.get(text.number() - 1), text.description())).toList();
    }
}
