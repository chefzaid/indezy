package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/** Request and response payloads for Voice-to-CRM Quick Capture. */
public final class VoiceCaptureDtos {

    public static final int TRANSCRIPT_MAX = 3_000;

    private VoiceCaptureDtos() {
    }

    public record ParseRequest(
        @NotBlank @Size(max = TRANSCRIPT_MAX) String transcript,
        Long projectId,
        Long contactId) {
    }

    public record CandidateRef(Long id, String label, String subtitle) {
    }

    public record ClientProposal(
        Long matchedClientId,
        String companyName,
        String city,
        Boolean isFinal,
        List<CandidateRef> candidates) {
        public ClientProposal {
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
        }
    }

    public record ContactProposal(
        Long matchedContactId,
        String firstName,
        String lastName,
        String jobTitle,
        String email,
        String phone,
        List<CandidateRef> candidates) {
        public ContactProposal {
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
        }

        @Override
        public String toString() {
            return "ContactProposal[matchedContactId=" + matchedContactId + ", jobTitle=" + jobTitle + "]";
        }
    }

    public record ProjectProposal(
        boolean enabled,
        Long matchedProjectId,
        String role,
        Integer dailyRate,
        Integer remoteDaysPerMonth,
        String city,
        LocalDate startDate,
        ProjectStatus status) {
    }

    public record InteractionProposal(
        InteractionChannel channel,
        InteractionDirection direction,
        String summary,
        LocalDate nextActionOn,
        String nextActionLabel) {
    }

    public record ParseResponse(
        boolean usedAi,
        ClientProposal client,
        ContactProposal contact,
        ProjectProposal project,
        InteractionProposal interaction) {
    }

    public record CommitRequest(
        boolean includeClient,
        Long existingClientId,
        String companyName,
        String companyCity,
        boolean companyIsFinal,
        boolean includeContact,
        Long existingContactId,
        String firstName,
        String lastName,
        String jobTitle,
        String email,
        String phone,
        boolean includeProject,
        Long existingProjectId,
        String role,
        Integer dailyRate,
        Integer remoteDaysPerMonth,
        String workCity,
        LocalDate startDate,
        ProjectStatus status,
        boolean logInteraction,
        InteractionChannel channel,
        InteractionDirection direction,
        String summary,
        LocalDate nextActionOn,
        String nextActionLabel) {

        @Override
        public String toString() {
            return "CommitRequest[includeClient=" + includeClient + ", existingClientId=" + existingClientId +
                ", includeContact=" + includeContact + ", existingContactId=" + existingContactId +
                ", includeProject=" + includeProject + ", logInteraction=" + logInteraction + "]";
        }
    }

    public record CommitResponse(
        Long clientId,
        String clientName,
        Long contactId,
        String contactName,
        Long projectId,
        String projectRole,
        Long interactionId,
        Long nextActionStepId) {
    }
}
