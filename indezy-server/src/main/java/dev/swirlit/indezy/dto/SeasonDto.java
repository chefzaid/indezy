package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.FreeText;
import dev.swirlit.indezy.util.WholeNumberDeserializer;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class SeasonDto {
    private Long id;

    /** The version read: a season saved from one that changed meanwhile (another tab) is refused; absent, it is not checked. */
    private Long version;

    @NotBlank(message = "Season name is required")
    @Size(max = 255)
    private String name;

    @NotNull(message = "Season start date is required")
    private LocalDate startDate;

    private LocalDate endDate;
    private Boolean closed;
    @Size(max = FreeText.MAX)
    private String objective;

    @Min(value = 1, message = "Target daily rate must be positive")
    @Max(100_000)
    @JsonDeserialize(using = WholeNumberDeserializer.class)
    private Integer targetDailyRate;

    private Long freelanceId;

    // Computed fields
    private Boolean active;
    private Integer projectCount;

    // Audit fields
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
