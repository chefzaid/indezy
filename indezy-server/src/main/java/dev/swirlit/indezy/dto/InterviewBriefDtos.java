package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Composite read & quick-notes payloads for the Live Interview Cheat Sheet focus view. */
public final class InterviewBriefDtos {

    private InterviewBriefDtos() {
    }

    public record CompanyBrief(Long id, String name, String city, String domain, Boolean isFinal, String notes) {
    }

    public record ContactBrief(Long id, String firstName, String lastName, String jobTitle, String email, String phone, String companyName) {
        @Override
        public String toString() {
            return "ContactBrief[id=" + id + ", jobTitle=" + jobTitle + ", companyName=" + companyName + "]";
        }
    }

    public record InteractionBrief(Long id, LocalDate occurredOn, String channel, String contactName, String summary) {
    }

    public record ChecklistItemBrief(String text, boolean done) {
    }

    public record CvBrief(String kind, Long id, String name, String language) {
    }

    public record StepBrief(
        Long id,
        String title,
        LocalDateTime date,
        StepStatus status,
        String notes,
        List<ChecklistItemBrief> checklist,
        Long version) {
        public StepBrief {
            checklist = List.copyOf(checklist);
        }
    }

    public record InterviewBrief(
        Long projectId,
        String projectRole,
        ProjectStatus projectStatus,
        Integer dailyRate,
        Integer askedDailyRate,
        Integer offeredDailyRate,
        Integer fixedBudget,
        WorkMode workMode,
        String place,
        String techStack,
        String description,
        String advantages,
        String projectNotes,
        String link,
        CompanyBrief client,
        CompanyBrief middleman,
        List<ContactBrief> contacts,
        List<InteractionBrief> recentInteractions,
        StepBrief step,
        List<CvBrief> cvs) {
        public InterviewBrief {
            contacts = List.copyOf(contacts);
            recentInteractions = List.copyOf(recentInteractions);
            cvs = cvs == null ? List.of() : List.copyOf(cvs);
        }
    }

    public record NotesPatch(@Size(max = 20000) String notes, Long version) {
    }
}
