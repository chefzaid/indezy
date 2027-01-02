package dev.swirlit.indezy.dto;

import lombok.Data;
import lombok.ToString;

import java.util.List;
import java.util.Map;

@Data
public class KanbanBoardDto {
    private Map<String, List<ProjectCardDto>> columns;
    private List<String> columnOrder;
    private int inactivityDays;
    
    @Data
    public static class ProjectCardDto {
        private Long projectId;
        private String role;
        private String status;
        @ToString.Exclude
        private String clientName;
        private String middlemanName;
        /** Its place of work, else its client's city. */
        private String place;
        private Integer dailyRate;
        private String pricingKind;
        private Integer fixedBudget;
        private String workMode;
        private String techStack;
        private String sourceName;
        private String startDate;
        private Integer durationInMonths;
        private String notes;
        private Integer personalRating;
        private Boolean isFavorite;
        private Integer boardPosition;
        private String updatedAt;
        private String refusedBy;
        private String lostReason;
        private Boolean isPotentialDuplicate;
        private Integer totalSteps;
        private Integer completedSteps;
        private Integer failedSteps;
        private Long version;
    }
}
