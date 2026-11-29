package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.ProjectAttachmentRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SeasonRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.function.Function;

/**
 * Resource ownership checks: every freelance workspace (projects, clients, contacts, sources,
 * interview steps, seasons) is visible only to the account it belongs to. The workspace of the caller is
 * resolved by {@link CurrentWorkspaceResolver} from the authenticated account (JWT principal) through its email.
 *
 * <p>Resources of another workspace are reported as not found so their existence is not
 * revealed; an explicit foreign workspace id is rejected with 403. Checks are skipped only when
 * {@code indezy.security.permit-all} is enabled for tests that call endpoints anonymously.
 */
@Component
@RequiredArgsConstructor
public class AccessGuard {

    private final CurrentWorkspaceResolver currentWorkspaceResolver;
    private final ProjectRepository projectRepository;
    private final ClientRepository clientRepository;
    private final ContactRepository contactRepository;
    private final SourceRepository sourceRepository;
    private final InterviewStepRepository interviewStepRepository;
    private final SeasonRepository seasonRepository;
    private final PipelineTemplateRepository pipelineTemplateRepository;
    private final ProjectAttachmentRepository projectAttachmentRepository;

    /**
     * The caller's freelance workspace id, or empty when checks are disabled (permit-all test
     * mode without an authenticated account).
     */
    public Optional<Long> currentFreelanceId() {
        return currentWorkspaceResolver.currentFreelanceId();
    }

    /** The workspace a create request should use: the caller's own, whatever the payload says. */
    public Long resolveFreelanceId(Long requested) {
        return currentFreelanceId()
            .map(current -> {
                if (requested != null && !requested.equals(current)) {
                    throw new AccessDeniedException("Access denied to resource");
                }
                return current;
            })
            .orElse(requested);
    }

    /** The workspace an action applies to, as {@link #resolveFreelanceId}; refused when there is none. */
    public Long requireWorkspace(Long requested) {
        Long freelanceId = resolveFreelanceId(requested);
        if (freelanceId == null) {
            throw new IllegalArgumentException(ErrorMessages.WORKSPACE_REQUIRED);
        }
        return freelanceId;
    }

    /** Rejects a request addressed to another workspace. */
    public void requireFreelance(Long freelanceId) {
        currentFreelanceId().ifPresent(current -> {
            if (!current.equals(freelanceId)) {
                throw new AccessDeniedException("Access denied to resource");
            }
        });
    }

    public void requireProject(Long projectId) {
        requireOwned(projectId, projectRepository::findOwnerFreelanceIdById, "Project");
    }

    /** Checks many at once, in one query; any one missing or another workspace's refuses them all. */
    public void requireProjects(java.util.Collection<Long> ids) {
        requireAllOwned(ids, projectRepository::findOwnerFreelanceIds, "Project");
    }

    /** Checks an optional opportunity reference (e.g. the one an exchange was about). */
    public void requireProjectIfPresent(Long projectId) {
        if (projectId != null) {
            requireProject(projectId);
        }
    }

    public void requireClient(Long clientId) {
        requireOwned(clientId, clientRepository::findOwnerFreelanceIdById, "Client");
    }

    /** Checks many at once, in one query; any one missing or another workspace's refuses them all. */
    public void requireClients(java.util.Collection<Long> ids) {
        requireAllOwned(ids, clientRepository::findOwnerFreelanceIds, "Client");
    }

    /** Checks an optional client reference (e.g. a project's intermediary). */
    public void requireClientIfPresent(Long clientId) {
        if (clientId != null) {
            requireClient(clientId);
        }
    }

    public void requireContact(Long contactId) {
        requireOwned(contactId, contactRepository::findOwnerFreelanceIdById, "Contact");
    }

    /** Checks many contacts at once, in one query; any one missing or another workspace's refuses them all. */
    public void requireContacts(java.util.Collection<Long> contactIds) {
        requireAllOwned(contactIds, contactRepository::findOwnerFreelanceIds, "Contact");
    }

    /** Checks an optional contact reference (e.g. whom a contact reports to). */
    public void requireContactIfPresent(Long contactId) {
        if (contactId != null) {
            requireContact(contactId);
        }
    }

    public void requireSource(Long sourceId) {
        requireOwned(sourceId, sourceRepository::findOwnerFreelanceIdById, "Source");
    }

    public void requireSourceIfPresent(Long sourceId) {
        if (sourceId != null) {
            requireSource(sourceId);
        }
    }

    public void requireInterviewStep(Long stepId) {
        requireOwned(stepId, interviewStepRepository::findOwnerFreelanceIdById, "Interview step");
    }

    public void requireSeason(Long seasonId) {
        requireOwned(seasonId, seasonRepository::findOwnerFreelanceIdById, "Season");
    }

    public void requireSeasonIfPresent(Long seasonId) {
        if (seasonId != null) {
            requireSeason(seasonId);
        }
    }

    public void requireProjectAttachment(Long attachmentId) {
        requireOwned(attachmentId, projectAttachmentRepository::findOwnerFreelanceIdById, "Attachment");
    }

    public void requirePipelineTemplate(Long templateId) {
        requireOwned(templateId, pipelineTemplateRepository::findOwnerFreelanceIdById, "Pipeline template");
    }

    private void requireAllOwned(java.util.Collection<Long> ids, Function<java.util.Collection<Long>, java.util.List<Object[]>> ownersLookup,
                                 String label) {
        currentFreelanceId().ifPresent(current -> {
            if (ids.stream().anyMatch(java.util.Objects::isNull)) {
                throw new ResourceNotFoundException(label + " not found");
            }
            java.util.Set<Long> asked = java.util.Set.copyOf(ids);
            java.util.Map<Long, Long> owners = new java.util.HashMap<>();
            if (!asked.isEmpty()) {
                ownersLookup.apply(asked).forEach(row -> owners.put((Long) row[0], (Long) row[1]));
            }
            for (Long id : ids) {
                // Same answer as a missing resource so ids of other workspaces cannot be probed.
                if (!current.equals(owners.get(id))) {
                    throw new ResourceNotFoundException(label + " not found with id: " + id);
                }
            }
        });
    }

    private void requireOwned(Long id, Function<Long, Optional<Long>> ownerLookup, String label) {
        currentFreelanceId().ifPresent(current -> {
            if (id == null) {
                throw new ResourceNotFoundException(label + " not found");
            }
            Long owner = ownerLookup.apply(id)
                .orElseThrow(() -> new ResourceNotFoundException(label + " not found with id: " + id));
            if (!owner.equals(current)) {
                // Same answer as a missing resource so ids of other workspaces cannot be probed.
                throw new ResourceNotFoundException(label + " not found with id: " + id);
            }
        });
    }
}
