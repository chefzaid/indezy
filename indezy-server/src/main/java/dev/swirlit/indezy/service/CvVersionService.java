package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.CvRewriteAiService;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvVersion;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.repository.CvVersionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;

/**
 * CV versions (see docs/features.md#cv-profiles): the wording of a dossier tailored to an opportunity, saved and dated
 * with it, each save a new version, drawn again from the profile's facts as they are when it is downloaded.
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

    /** A version to keep: its label (none for the date only), its language, the wording kept in the review. */
    public record VersionRequest(@Size(max = CvVersion.LABEL_MAX) String label, DocumentLanguage language,
                                 @NotNull @Valid CvRewriteAiService.Reviewed wording) {
    }

    /** A version kept, with its wording. */
    public record Version(Long id, Long projectId, String label, DocumentLanguage language, LocalDateTime createdAt,
                          CvRewriteAiService.Reviewed wording) {
    }

    @Transactional(readOnly = true)
    public List<Version> list(Long projectId) {
        return versions.findByProjectIdOrderByCreatedAtDescIdDesc(projectId).stream().map(CvVersionService::dto).toList();
    }

    /** All the workspace's versions, for its data export. */
    @Transactional(readOnly = true)
    public List<Version> export(Long freelanceId) {
        return versions.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream().map(CvVersionService::dto).toList();
    }

    @Transactional
    public Version create(Long freelanceId, Long projectId, VersionRequest request) {
        if (versions.countByProjectId(projectId) >= VERSIONS_MAX) {
            throw new InvalidStateException("This opportunity already keeps " + VERSIONS_MAX + " CV versions: delete one first");
        }
        CvVersion version = new CvVersion();
        version.setFreelanceId(freelanceId);
        version.setProjectId(projectId);
        version.setLabel(request.label() == null || request.label().isBlank() ? null : request.label().strip());
        version.setLanguage(request.language() == null ? DocumentLanguage.FR : request.language());
        version.setWording(JSON.writeValueAsString(request.wording()));
        return dto(versions.save(version));
    }

    /** The version's dossier, named or anonymized, as a PDF or a Word document, drawn from the profile's facts now. */
    @Transactional(readOnly = true)
    public ActivityReportService.PdfFile file(Long userId, Long freelanceId, Long projectId, Long id, DossierLayout layout, DossierFormat format) {
        Version version = dto(owned(projectId, id));
        return dossiers.render(CvRewriteAiService.applied(dossiers.dossier(userId, freelanceId, layout), version.wording()), version.language(),
            format);
    }

    /** The version's wording as a review again, against the profile as it is now, to edit and keep as a new version. */
    @Transactional(readOnly = true)
    public CvRewriteAiService.CvRewrite review(Long userId, Long freelanceId, Long projectId, Long id) {
        return rewrites.restored(userId, freelanceId, dto(owned(projectId, id)).wording());
    }

    @Transactional
    public void delete(Long projectId, Long id) {
        versions.delete(owned(projectId, id));
    }

    private CvVersion owned(Long projectId, Long id) {
        return versions.findByIdAndProjectId(id, projectId).orElseThrow(() -> new ResourceNotFoundException("CV version not found"));
    }

    private static Version dto(CvVersion version) {
        return new Version(version.getId(), version.getProjectId(), version.getLabel(), version.getLanguage(), version.getCreatedAt(),
            JSON.readValue(version.getWording(), CvRewriteAiService.Reviewed.class));
    }
}
