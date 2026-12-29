package dev.swirlit.indezy.service;

import dev.swirlit.indezy.util.SkillNames;

import java.util.ArrayList;
import java.util.List;

/** Pure skill/tag renaming helpers preserving alias deduplication (extracted from {@link ProjectService}). */
final class ProjectTagRenamer {

    private ProjectTagRenamer() {
    }

    static List<String> renameSkillList(List<String> skills, String fromTag, String toTag) {
        if (skills == null || skills.isEmpty()) {
            return null;
        }
        boolean matched = skills.stream().anyMatch(s -> s != null && s.trim().equalsIgnoreCase(fromTag));
        if (!matched) {
            return null;
        }
        List<String> renamed = new ArrayList<>();
        for (String raw : skills) {
            if (raw == null) {
                continue;
            }
            String tag = raw.trim();
            if (tag.isEmpty()) {
                continue;
            }
            boolean isMatch = tag.equalsIgnoreCase(fromTag);
            String next = isMatch ? toTag : tag;
            if ((isMatch || SkillNames.same(next, toTag)) && renamed.stream().anyMatch(existing -> SkillNames.same(existing, next))) {
                continue;
            }
            renamed.add(next);
        }
        return renamed.equals(skills) ? null : renamed;
    }

    static String renameTechStack(String techStack, String fromTag, String toTag) {
        if (techStack == null || techStack.isBlank()) {
            return null;
        }
        boolean matched = false;
        for (String rawTag : techStack.split(",")) {
            if (rawTag.trim().equalsIgnoreCase(fromTag)) {
                matched = true;
                break;
            }
        }
        if (!matched) {
            return null;
        }
        List<String> renamed = new ArrayList<>();
        for (String rawTag : techStack.split(",")) {
            String tag = rawTag.trim();
            if (tag.isEmpty()) {
                continue;
            }
            boolean isMatch = tag.equalsIgnoreCase(fromTag);
            String next = isMatch ? toTag : tag;
            // Renaming "JS" to "JavaScript" also folds a "JavaScript" already there, without touching unrelated tags.
            if ((isMatch || SkillNames.same(next, toTag)) && renamed.stream().anyMatch(existing -> SkillNames.same(existing, next))) {
                continue;
            }
            renamed.add(next);
        }
        String joined = String.join(", ", renamed);
        return joined.equals(techStack) ? null : joined;
    }
}
