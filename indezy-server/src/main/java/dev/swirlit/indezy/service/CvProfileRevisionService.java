package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvProfileRevision;
import dev.swirlit.indezy.repository.CvProfileRevisionRepository;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * Manages bounded CV profile revision snapshots (edit/export/restore/translation history and retention)
 * extracted from {@link CvProfileService}.
 */
final class CvProfileRevisionService {

    /** A profile keeps at most this many revisions, the oldest dropped first. */
    static final int REVISIONS_MAX = 20;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CvProfileRevisionRepository revisions;

    CvProfileRevisionService(CvProfileRevisionRepository revisions) {
        this.revisions = revisions;
    }

    /**
     * Keeps the profile as it is before {@code kind} changes it, unless the change leaves it as it was ({@code next}, when
     * known); the oldest revisions past {@link #REVISIONS_MAX} go.
     */
    void keep(CvProfile profile, CvProfileRevision.Kind kind, CvProfileDtos.Details next) {
        CvProfileDtos.Details before = CvProfileService.details(profile);
        if (next != null) {
            CvProfile after = new CvProfile();
            CvProfileService.write(after, next);
            if (CvProfileService.details(after).equals(before)) {
                return;
            }
        }
        save(profile, kind, before);
    }

    /** Keeps the profile as it goes out in a download, unless the latest revision kept is that same download. */
    void exported(CvProfile profile) {
        CvProfileDtos.Details now = CvProfileService.details(profile);
        List<CvProfileRevision> kept = revisions.findByProfileIdOrderByCreatedAtDescIdDesc(profile.getId());
        if (!kept.isEmpty() && kept.getFirst().getKind() == CvProfileRevision.Kind.EXPORT &&
                JSON.readValue(kept.getFirst().getDetails(), CvProfileDtos.Details.class).equals(now)) {
            return;
        }
        save(profile, CvProfileRevision.Kind.EXPORT, now);
    }

    List<CvProfileDtos.Revision> history(Long profileId) {
        return revisions.findByProfileIdOrderByCreatedAtDescIdDesc(profileId).stream()
            .map(CvProfileRevisionService::toDto).toList();
    }

    List<CvProfileDtos.Revision> exportHistory(Long freelanceId) {
        return revisions.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId).stream()
            .map(CvProfileRevisionService::toDto).toList();
    }

    CvProfileDtos.Details loadRevisionDetails(Long profileId, Long revisionId) {
        CvProfileRevision revision = revisions.findByIdAndProfileId(revisionId, profileId)
            .orElseThrow(() -> new ResourceNotFoundException("CV profile revision not found"));
        return JSON.readValue(revision.getDetails(), CvProfileDtos.Details.class);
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

    private static CvProfileDtos.Revision toDto(CvProfileRevision revision) {
        return new CvProfileDtos.Revision(revision.getId(), revision.getProfileId(), revision.getKind().name(),
            revision.getCreatedAt(), JSON.readValue(revision.getDetails(), CvProfileDtos.Details.class));
    }
}
