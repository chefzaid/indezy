package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Payloads for multi-step prospection drip sequences with auto-stop. */
public final class ProspectionSequenceDtos {

    private ProspectionSequenceDtos() {
    }

    public record StepWrite(
        @Min(1) @Max(3) int stepOrder,
        @Min(0) @Max(30) int delayBusinessDays,
        @NotBlank @Size(max = 200) String subjectTemplate,
        @NotBlank @Size(max = 5000) String bodyTemplate,
        boolean includeBookingLink) {
    }

    public record StepView(
        Long id,
        int stepOrder,
        int delayBusinessDays,
        String subjectTemplate,
        String bodyTemplate,
        boolean includeBookingLink) {
    }

    public record RecipientView(
        Long id,
        Long contactId,
        String contactName,
        String companyName,
        int currentStep,
        Instant nextSendAt,
        CampaignRecipientStatus status,
        Long version) {
        @Override
        public String toString() {
            return "RecipientView[id=" + id + ", contactId=" + contactId + ", currentStep=" + currentStep +
                ", status=" + status + ", version=" + version + "]";
        }
    }

    public record CreateSequenceRequest(
        @NotBlank @Size(max = 200) String campaignName,
        @NotEmpty @Size(min = 1, max = 3) List<@NotNull @Valid StepWrite> steps,
        @NotEmpty @Size(min = 1, max = 200) List<@NotNull Long> contactIds) {
        public CreateSequenceRequest {
            steps = steps == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(steps));
            contactIds = contactIds == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(contactIds));
        }

        @Override
        public List<StepWrite> steps() {
            return Collections.unmodifiableList(steps);
        }

        @Override
        public List<Long> contactIds() {
            return Collections.unmodifiableList(contactIds);
        }
    }

    public record SequenceView(
        Long campaignId,
        String campaignName,
        List<StepView> steps,
        List<RecipientView> recipients) {
        public SequenceView {
            steps = steps == null ? List.of() : List.copyOf(steps);
            recipients = recipients == null ? List.of() : List.copyOf(recipients);
        }
    }
}
