package dev.swirlit.indezy.dto;

import java.util.List;

/** Payloads for the Skill ROI & Rate-Lift Advisor. */
public final class SkillRoiDtos {

    private SkillRoiDtos() {
    }

    public record SkillLift(
        String skill,
        int sampleCount,
        int incrementalOffers,
        Integer medianTjm,
        Integer medianDeltaEur,
        int recent30dCount,
        int prior60dCount) {
    }

    public record SkillRoiReport(
        List<String> profileSkills,
        int baselineOffers,
        Integer baselineMedianTjm,
        int minSampleThreshold,
        List<SkillLift> topAdjacentSkills) {
        public SkillRoiReport {
            profileSkills = List.copyOf(profileSkills);
            topAdjacentSkills = List.copyOf(topAdjacentSkills);
        }
    }
}
