package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.MissionLogEntry;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Payloads for the Weekly Mission Log ("Journal de mission"). */
public final class MissionLogDtos {

    private MissionLogDtos() {
    }

    public record EntryView(
        Long id,
        Long projectId,
        LocalDate weekStart,
        String summary,
        List<String> impactTags,
        boolean includeInCra,
        Long version,
        LocalDateTime updatedAt) {
        public EntryView {
            impactTags = impactTags == null ? List.of() : List.copyOf(impactTags);
        }
    }

    public record EntryWrite(
        @NotNull LocalDate weekStart,
        @NotBlank @Size(max = MissionLogEntry.SUMMARY_MAX) String summary,
        @Size(max = 12) List<@NotBlank @Size(max = 40) String> impactTags,
        Boolean includeInCra,
        Long version) {
        public EntryWrite {
            impactTags = impactTags == null ? List.of() :
                List.copyOf(impactTags.stream().filter(java.util.Objects::nonNull).toList());
        }
    }

    public record SynthesisResponse(
        boolean usedAi,
        int entriesCount,
        List<String> bullets,
        String renewalPitch) {
        public SynthesisResponse {
            bullets = bullets == null ? List.of() : List.copyOf(bullets);
        }
    }
}
