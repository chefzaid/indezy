package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.FreeText;
import dev.swirlit.indezy.model.enums.SourceType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class SourceDto {
    private Long id;

    /** The version read, sent back with a change: one made from a version changed meanwhile (another tab) is refused. */
    private Long version;

    @NotBlank(message = "Source name is required")
    @Size(max = 255)
    private String name;

    @NotNull(message = "Source type is required")
    private SourceType type;

    @Size(max = 255)
    private String link;
    private Boolean isListing = false;

    @Min(value = 1, message = "Popularity rating must be between 1 and 5")
    @Max(value = 5, message = "Popularity rating must be between 1 and 5")
    private Integer popularityRating;

    @Min(value = 1, message = "Usefulness rating must be between 1 and 5")
    @Max(value = 5, message = "Usefulness rating must be between 1 and 5")
    private Integer usefulnessRating;

    @Size(max = FreeText.MAX)
    private String notes;

    // Related entities
    @NotNull(message = "Freelance ID is required")
    private Long freelanceId;

    // Computed fields
    private Integer totalProjects;
    private Integer wonProjects;
    private Double conversionRate;
    private Double averageDailyRate;

    // Audit fields
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
