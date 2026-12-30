package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.FreeText;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProjectNoteDto {
    private Long id;
    private Long projectId;

    @NotBlank
    @Size(max = FreeText.MAX)
    private String content;

    private LocalDateTime createdAt;

    private Long version;

    public ProjectNoteDto(Long id, Long projectId, String content, LocalDateTime createdAt) {
        this(id, projectId, content, createdAt, null);
    }
}
