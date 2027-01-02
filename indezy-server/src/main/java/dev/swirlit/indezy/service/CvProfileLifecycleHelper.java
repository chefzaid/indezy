package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceInUseException;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvProfileRevision;

/**
 * Lifecycle mutations (create, update, archive, default, restore, delete) extracted from {@link CvProfileService}.
 */
final class CvProfileLifecycleHelper {

    private CvProfileLifecycleHelper() {
    }

    static CvProfileDtos.Profile create(CvProfileService service, Long userId, Long freelanceId, CvProfileDtos.Details details) {
        if (service.profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= CvProfileService.PROFILES_MAX) {
            throw new InvalidStateException(CvProfileService.LIMIT_REACHED);
        }
        CvProfile profile = new CvProfile();
        profile.setFreelanceId(freelanceId);
        profile.setDefaultProfile(service.profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId).isEmpty());
        CvProfileService.write(profile, details);
        CvProfileMatchingAndTwinHelper.stamp(profile, service.facts(userId, freelanceId));
        return CvProfileService.dto(service.profiles.save(profile));
    }

    static CvProfileDtos.Profile createArchived(CvProfileService service, Long userId, Long freelanceId, CvProfileDtos.Details details) {
        CvProfile profile = new CvProfile();
        profile.setFreelanceId(freelanceId);
        profile.setDefaultProfile(false);
        profile.setArchived(true);
        CvProfileService.write(profile, details);
        CvProfileMatchingAndTwinHelper.stamp(profile, service.facts(userId, freelanceId));
        return CvProfileService.dto(service.profiles.save(profile));
    }

    static CvProfileDtos.Profile update(CvProfileService service, Long userId, Long freelanceId, Long id, CvProfileDtos.Details details) {
        CvProfile profile = service.owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, details.version(), profile.getVersion());
        service.keep(profile, CvProfileRevision.Kind.EDIT, details);
        CvProfileService.write(profile, details);
        CvProfileMatchingAndTwinHelper.stamp(profile, service.facts(userId, freelanceId));
        return CvProfileService.dto(service.profiles.saveAndFlush(profile));
    }

    static void delete(CvProfileService service, Long freelanceId, Long id, Long version) {
        CvProfile profile = service.owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, version, profile.getVersion());
        if (service.interactions.existsByCvProfileId(id) || service.attachments.existsByCvProfileId(id)) {
            throw new ResourceInUseException("This CV profile went out with emails or applications: archive it instead");
        }
        if (profile.getTwinId() != null) {
            service.profiles.findByIdAndFreelanceId(profile.getTwinId(), freelanceId).ifPresent(twin -> twin.setTwinId(null));
        }
        service.users.unlinkPublicCvProfile(profile.getId());
        if (service.scheduledEmails != null) {
            service.scheduledEmails.clearCvProfile(profile.getId());
        }
        service.shares.deleteByProfileId(profile.getId());
        service.revisions.deleteByProfileId(profile.getId());
        service.profiles.delete(profile);
        service.profiles.flush();
        if (profile.isDefaultProfile()) {
            service.profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).stream().filter(next -> !next.isArchived()).findFirst()
                .ifPresent(next -> next.setDefaultProfile(true));
        }
    }

    static CvProfileDtos.Profile archive(CvProfileService service, Long freelanceId, Long id, boolean archived, Long version) {
        CvProfile profile = service.owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, version, profile.getVersion());
        if (archived == profile.isArchived()) {
            return CvProfileService.dto(profile);
        }
        if (!archived && service.profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= CvProfileService.PROFILES_MAX) {
            throw new InvalidStateException(CvProfileService.LIMIT_REACHED);
        }
        profile.setArchived(archived);
        if (archived && profile.isDefaultProfile()) {
            profile.setDefaultProfile(false);
            service.profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).stream().filter(other -> !other.isArchived()).findFirst()
                .ifPresent(next -> next.setDefaultProfile(true));
        } else if (!archived && service.profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId).isEmpty()) {
            profile.setDefaultProfile(true);
        }
        return CvProfileService.dto(service.profiles.saveAndFlush(profile));
    }

    static CvProfileDtos.Profile makeDefault(CvProfileService service, Long freelanceId, Long id, Long version) {
        CvProfile chosen = service.owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, version, chosen.getVersion());
        if (chosen.isArchived()) {
            throw new InvalidStateException("Bring the CV profile back from the archive first");
        }
        service.profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId).forEach(profile -> profile.setDefaultProfile(profile == chosen));
        return CvProfileService.dto(service.profiles.saveAndFlush(chosen));
    }

    static CvProfileDtos.Profile restore(CvProfileService service, Long userId, Long freelanceId, Long id, Long revisionId, Long version) {
        CvProfile profile = service.owned(freelanceId, id);
        OptimisticLocks.check(CvProfile.class, id, version, profile.getVersion());
        CvProfileDtos.Details details = service.revisionService().loadRevisionDetails(id, revisionId);
        service.keep(profile, CvProfileRevision.Kind.RESTORE, details);
        CvProfileService.write(profile, details);
        CvProfileMatchingAndTwinHelper.stamp(profile, service.facts(userId, freelanceId));
        return CvProfileService.dto(service.profiles.saveAndFlush(profile));
    }
}
