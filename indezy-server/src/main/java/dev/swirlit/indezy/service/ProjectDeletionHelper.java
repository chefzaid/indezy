package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.exception.ResourceInUseException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import lombok.extern.slf4j.Slf4j;

/**
 * Orchestrates cascading cleanup before deleting a {@link dev.swirlit.indezy.model.Project}, keeping
 * {@link ProjectService} focused on opportunity lifecycle operations.
 */
@Slf4j
final class ProjectDeletionHelper {

    private ProjectDeletionHelper() {
    }

    static void deleteProject(Long id, ProjectService service) {
        deleteProject(id, null, service);
    }

    static void deleteProject(Long id, Long version, ProjectService service) {
        log.debug("Deleting project with id: {}", id);

        if (version != null) {
            dev.swirlit.indezy.model.Project project = service.projectRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id)));
            OptimisticLocks.check(project, version);
        } else if (!service.projectRepository.existsById(id)) {
            throw new ResourceNotFoundException(String.format(ErrorMessages.PROJECT_NOT_FOUND, id));
        }
        if ((service.invoiceRepository != null && service.invoiceRepository.existsByProjectId(id)) ||
            (service.quoteRepository != null && service.quoteRepository.existsByProjectId(id))) {
            throw new ResourceInUseException(String.format(ErrorMessages.PROJECT_HAS_DOCUMENTS, id));
        }

        // Interview steps cascade with the project; journal notes, files and activity reports are not mapped on it.
        service.contactInteractionRepository.clearProject(id);
        if (service.expenseRepository != null) {
            service.expenseRepository.clearProject(id);
        }
        if (service.autopilotDraftRepository != null) {
            service.autopilotDraftRepository.deleteByProjectId(id);
        }
        if (service.inboxEmailRepository != null) {
            service.inboxEmailRepository.clearProject(id);
        }
        if (service.networkMissionTakeRepository != null) {
            service.networkMissionTakeRepository.deleteByProjectId(id);
        }
        if (service.bookingRepository != null) {
            service.bookingRepository.clearProject(id);
        }
        if (service.recurringExpenseRepository != null) {
            service.recurringExpenseRepository.clearProject(id);
        }
        if (service.subcontractorEntryRepository != null) {
            service.subcontractorEntryRepository.deleteBySubcontractorProjectId(id);
        }
        if (service.projectSubcontractorRepository != null) {
            service.projectSubcontractorRepository.deleteByProjectId(id);
        }
        if (service.projectMilestoneRepository != null) {
            service.projectMilestoneRepository.deleteByProjectId(id);
        }
        if (service.projectTimeEntryRepository != null) {
            service.projectTimeEntryRepository.deleteByProjectId(id);
        }
        if (service.missionLogEntryRepository != null) {
            service.missionLogEntryRepository.deleteByProjectId(id);
        }
        if (service.missionTransitionPlanRepository != null) {
            service.missionTransitionPlanRepository.deleteByProjectId(id);
        }
        if (service.missionPortalLinkRepository != null) {
            service.missionPortalLinkRepository.deleteByProjectId(id);
        }
        if (service.networkMessageRepository != null) {
            service.networkMessageRepository.clearCardTakenProject(id);
        }
        service.projectNoteRepository.deleteByProjectId(id);
        service.projectChatMessageRepository.deleteByProjectId(id);
        service.projectAttachmentRepository.deleteByProjectId(id);
        service.cvShareRepository.deleteByVersionsOfProject(id);
        service.contactInteractionRepository.clearCvVersionsOfProject(id);
        service.cvVersionRepository.deleteByProjectId(id);
        service.activityReportRepository.deleteByProjectId(id);
        service.purchaseOrderRepository.deleteByProjectId(id);
        service.projectReferralRepository.findByProjectId(id).ifPresent(service.projectReferralRepository::delete);
        // An offer imported as this project can be imported again.
        service.jobOfferStateRepository.clearImportedProject(id);
        service.projectRepository.deleteById(id);
        log.info("Deleted project with id: {}", id);
    }
}
