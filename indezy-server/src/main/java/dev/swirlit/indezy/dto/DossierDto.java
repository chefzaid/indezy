package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.SkillLevel;

import java.time.LocalDate;
import java.util.List;

/**
 * What a dossier de compétences shows (see docs/features.md#dossier-de-competences): its author (initials only when
 * anonymized, {@code contact} then empty), their summary, skills, languages and valid certifications, and the missions
 * they won, the latest first, each without its client when anonymized, then their past positions (as missions, the employer
 * as the client) and their schools; a CV profile may add the availability it states and its daily rate, excluding tax.
 */
public record DossierDto(String name, String position, String city, List<String> contact, String summary, List<Skill> skills,
                         List<String> languages, List<String> certifications, List<Mission> missions, List<Mission> positions,
                         List<Education> education, String availability, Integer dailyRate) {

    /** The same dossier stating {@code stated} as its availability (a line, such as "From 5 January, four days a week") and {@code rate} as its daily rate. */
    public DossierDto withTerms(String stated, Integer rate) {
        return new DossierDto(name, position, city, contact, summary, skills, languages, certifications, missions, positions, education,
            stated == null || stated.isBlank() ? null : stated.strip(), rate);
    }

    public DossierDto {
        contact = List.copyOf(contact);
        skills = List.copyOf(skills);
        languages = List.copyOf(languages);
        certifications = List.copyOf(certifications);
        missions = List.copyOf(missions);
        positions = positions == null ? List.of() : List.copyOf(positions);
        education = education == null ? List.of() : List.copyOf(education);
    }

    /** A school, its degree and years when known. */
    public record Education(String school, String degree, Integer startYear, Integer endYear) {
    }

    /** A skill of the profile, with its level and years when set. */
    public record Skill(String name, SkillLevel level, Integer years) {
    }

    /** A won mission: {@code endsOn} empty while it runs open-ended, {@code client} empty when anonymized. */
    public record Mission(String role, String client, LocalDate startsOn, LocalDate endsOn, String stack, String description) {
    }

    // Spring MVC logs bodies through toString at DEBUG: nothing about the person (see docs/security.md).
    @Override
    public String toString() {
        return "DossierDto[missions=" + missions.size() + ", positions=" + positions.size() + "]";
    }
}
