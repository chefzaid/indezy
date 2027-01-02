package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitRequest;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitResponse;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.service.OptimisticLocks;

import java.time.LocalDate;
import java.util.Objects;

import static dev.swirlit.indezy.ai.VoiceCaptureDeterministicParser.blankToNull;

/**
 * Atomic CRM entity resolution and persistence helper extracted from {@link VoiceCaptureAiService}.
 */
final class VoiceCaptureCrmCommitHelper {

    private VoiceCaptureCrmCommitHelper() {
    }

    static CommitResponse commit(VoiceCaptureAiService owner, Long freelanceId, CommitRequest req, Long projectVersion) {
        Freelance freelance = owner.freelances.findById(freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Freelance workspace not found"));

        Client resolvedClient = resolveOrCreateClient(owner, freelance, req);
        Contact resolvedContact = resolveOrCreateContact(owner, freelance, resolvedClient, req);
        Project resolvedProject = resolveOrCreateProject(owner, freelance, resolvedClient, req, projectVersion);

        Long interactionId = null;
        if (req.logInteraction() && resolvedContact != null) {
            ContactInteraction interaction = new ContactInteraction();
            interaction.setContact(resolvedContact);
            interaction.setProject(resolvedProject);
            interaction.setOccurredOn(LocalDate.now(owner.clock.withZone(VoiceCaptureAiService.PARIS)));
            interaction.setChannel(req.channel() != null ? req.channel() : InteractionChannel.PHONE);
            interaction.setDirection(req.direction() != null ? req.direction() : InteractionDirection.INCOMING);
            String summary = blankToNull(req.summary());
            if (req.nextActionOn() != null && resolvedProject == null) {
                String prefix = "[Follow-up " + req.nextActionOn() + "] ";
                summary = summary == null ? prefix.strip() : prefix + summary;
            }
            if (summary != null && summary.length() > ContactInteraction.SUMMARY_MAX) {
                summary = summary.substring(0, ContactInteraction.SUMMARY_MAX);
            }
            interaction.setSummary(summary);
            interactionId = owner.interactions.save(interaction).getId();
        }

        Long stepId = null;
        if (req.nextActionOn() != null && resolvedProject != null) {
            InterviewStep step = new InterviewStep();
            step.setProject(resolvedProject);
            step.setTitle(blankToNull(req.nextActionLabel()) != null ? req.nextActionLabel().strip() : "Relance / Follow-up");
            step.setDate(req.nextActionOn().atTime(9, 0));
            step.setStatus(StepStatus.PLANNED);
            step.setNotes(blankToNull(req.summary()));
            stepId = owner.steps.save(step).getId();
        }

        return new CommitResponse(
            resolvedClient != null ? resolvedClient.getId() : null,
            resolvedClient != null ? resolvedClient.getCompanyName() : null,
            resolvedContact != null ? resolvedContact.getId() : null,
            resolvedContact != null ? resolvedContact.getFullName() : null,
            resolvedProject != null ? resolvedProject.getId() : null,
            resolvedProject != null ? resolvedProject.getRole() : null,
            interactionId,
            stepId
        );
    }

    private static Client resolveOrCreateClient(VoiceCaptureAiService owner, Freelance freelance, CommitRequest req) {
        if (req.existingClientId() != null) {
            return owner.clients.findById(req.existingClientId())
                .filter(c -> c.getFreelance() != null && Objects.equals(c.getFreelance().getId(), freelance.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Client not found"));
        }
        if (req.existingContactId() != null && !req.includeClient()) {
            return owner.contacts.findById(req.existingContactId())
                .filter(c -> c.getFreelance() != null && Objects.equals(c.getFreelance().getId(), freelance.getId()))
                .map(Contact::getClient)
                .orElse(null);
        }
        if (!req.includeClient() && !req.includeContact() && !req.includeProject()) {
            return null;
        }
        String name = blankToNull(req.companyName());
        if (name == null) {
            return null;
        }
        return owner.clients.findFirstByFreelanceIdAndCompanyNameIgnoreCase(freelance.getId(), name)
            .orElseGet(() -> {
                Client c = new Client();
                c.setFreelance(freelance);
                c.setCompanyName(name);
                c.setCity(blankToNull(req.companyCity()) != null ? req.companyCity().strip() :
                    (blankToNull(req.workCity()) != null ? req.workCity().strip() : "France"));
                c.setIsFinal(req.companyIsFinal());
                return owner.clients.save(c);
            });
    }

    private static Contact resolveOrCreateContact(VoiceCaptureAiService owner, Freelance freelance, Client client, CommitRequest req) {
        if (req.existingContactId() != null) {
            return owner.contacts.findById(req.existingContactId())
                .filter(c -> c.getFreelance() != null && Objects.equals(c.getFreelance().getId(), freelance.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Contact not found"));
        }
        if (!req.includeContact()) {
            return null;
        }
        String first = blankToNull(req.firstName());
        if (first == null) {
            return null;
        }
        if (client == null) {
            throw new FieldRejectedException("companyName", "A client company is required to create a contact");
        }
        Contact c = new Contact();
        c.setFreelance(freelance);
        c.setClient(client);
        c.setFirstName(first);
        c.setLastName(blankToNull(req.lastName()));
        c.setJobTitle(blankToNull(req.jobTitle()));
        c.setEmail(blankToNull(req.email()));
        c.setPhone(blankToNull(req.phone()));
        return owner.contacts.save(c);
    }

    private static Project resolveOrCreateProject(VoiceCaptureAiService owner, Freelance freelance, Client client,
                                                  CommitRequest req, Long projectVersion) {
        if (req.existingProjectId() != null) {
            Project p = owner.projects.findById(req.existingProjectId())
                .filter(x -> x.getFreelance() != null && Objects.equals(x.getFreelance().getId(), freelance.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
            if (req.includeProject()) {
                OptimisticLocks.check(Project.class, p.getId(), projectVersion, p.getVersion());
                if (req.dailyRate() != null && req.dailyRate() >= 0) {
                    p.setDailyRate(req.dailyRate());
                }
                if (req.status() != null) {
                    p.setStatus(req.status());
                    p.clearOtherOutcomes();
                }
                return owner.projects.saveAndFlush(p);
            }
            return p;
        }
        if (!req.includeProject()) {
            return null;
        }
        String role = blankToNull(req.role());
        if (role == null) {
            throw new FieldRejectedException("role", "An opportunity role is required");
        }
        if (client == null) {
            throw new FieldRejectedException("companyName", "A client company is required to create an opportunity");
        }
        WorkMode workMode = deriveWorkMode(req.remoteDaysPerMonth());
        ProjectStatus status = req.status() != null ? req.status() : ProjectStatus.CONTACT;
        int rate = req.dailyRate() != null && req.dailyRate() >= 0 ? req.dailyRate() : 0;
        if (owner.projectService != null) {
            ProjectDto dto = new ProjectDto();
            dto.setFreelanceId(freelance.getId());
            dto.setClientId(client.getId());
            dto.setRole(role);
            dto.setPricingKind(OfferPricingKind.REGIE);
            dto.setDailyRate(rate);
            dto.setWorkMode(workMode);
            dto.setRemoteDaysPerMonth(req.remoteDaysPerMonth());
            dto.setWorkAddress(blankToNull(req.workCity()));
            dto.setStartDate(req.startDate());
            dto.setStatus(status);
            dto.setNotes(blankToNull(req.summary()));
            ProjectDto created = owner.projectService.create(dto);
            return owner.projects.findById(created.getId()).orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        }
        Project p = new Project();
        p.setFreelance(freelance);
        p.setClient(client);
        p.setRole(role);
        p.setPricingKind(OfferPricingKind.REGIE);
        p.setDailyRate(rate);
        p.setWorkMode(workMode);
        p.setRemoteDaysPerMonth(req.remoteDaysPerMonth());
        p.setWorkAddress(blankToNull(req.workCity()));
        p.setStartDate(req.startDate());
        p.setStatus(status);
        p.setNotes(blankToNull(req.summary()));
        p.clearOtherOutcomes();
        return owner.projects.save(p);
    }

    private static WorkMode deriveWorkMode(Integer remoteDays) {
        if (remoteDays == null) {
            return null;
        }
        if (remoteDays >= 20) {
            return WorkMode.REMOTE;
        }
        return remoteDays <= 0 ? WorkMode.ONSITE : WorkMode.HYBRID;
    }
}
