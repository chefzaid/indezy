package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Pure diffing helper computing fact drift between a CV profile's stamped snapshot and the workspace's current facts. */
final class CvProfileDiff {

    private CvProfileDiff() {
    }

    static List<CvProfileDtos.Change> changes(CvProfileDtos.Facts was, CvProfileDtos.Facts now, List<String> skills,
                                              List<CvProfileDtos.Item> missions, List<CvProfileDtos.Item> positions,
                                              boolean includeCertifications) {
        List<CvProfileDtos.Change> changes = new ArrayList<>();
        if (skills != null) {
            List<String> current = now.skills().stream().map(skill -> skill.toLowerCase(Locale.ROOT)).toList();
            List<String> before = was.skills().stream().map(skill -> skill.toLowerCase(Locale.ROOT)).toList();
            skills.stream().filter(skill -> before.contains(skill.toLowerCase(Locale.ROOT)) && !current.contains(skill.toLowerCase(Locale.ROOT)))
                .forEach(skill -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.SKILL_REMOVED, skill, null)));
            now.skills().stream().filter(skill -> !before.contains(skill.toLowerCase(Locale.ROOT)))
                .forEach(skill -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.SKILL_ADDED, skill, null)));
        }
        if (includeCertifications) {
            now.certifications().stream().filter(certification -> !was.certifications().contains(certification))
                .forEach(certification -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.CERTIFICATION_ADDED, certification, null)));
            was.certifications().stream().filter(certification -> !now.certifications().contains(certification))
                .forEach(certification -> changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.CERTIFICATION_REMOVED, certification, null)));
        }
        items(changes, "mission", missions, was, now);
        items(changes, "position", positions, was, now);
        return changes;
    }

    private static void items(List<CvProfileDtos.Change> changes, String kind, List<CvProfileDtos.Item> chosen, CvProfileDtos.Facts was,
                              CvProfileDtos.Facts now) {
        if (chosen == null) {
            return;
        }
        for (CvProfileDtos.Item item : chosen) {
            String key = kind + "-" + item.id();
            CvProfileDtos.ItemFacts before = was.items().get(key);
            CvProfileDtos.ItemFacts after = now.items().get(key);
            if (after == null) {
                if (before != null) {
                    changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_REMOVED, before.title(), null));
                }
            } else if (before != null && item.text() != null && !item.text().isBlank()) {
                List<String> fields = new ArrayList<>();
                if (!Objects.equals(before.title(), after.title())) {
                    fields.add("title");
                }
                if (!Objects.equals(before.startsOn(), after.startsOn()) || !Objects.equals(before.endsOn(), after.endsOn())) {
                    fields.add("dates");
                }
                if (!Objects.equals(before.stack(), after.stack())) {
                    fields.add("stack");
                }
                if (!fields.isEmpty()) {
                    changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_CHANGED, after.title(), fields));
                }
            }
        }
        List<String> shown = chosen.stream().map(item -> kind + "-" + item.id()).toList();
        now.items().forEach((key, facts) -> {
            if (key.startsWith(kind + "-") && !shown.contains(key) && !was.items().containsKey(key)) {
                changes.add(new CvProfileDtos.Change(CvProfileDtos.ChangeKind.ITEM_ADDED, facts.title(), null));
            }
        });
    }
}
