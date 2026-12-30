package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.dto.TrainingDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Restores career, training, CV profile, and testimonial sections of a GDPR workspace import
 * (extracted from {@link WorkspaceExtendedImportRun} to mirror {@link WorkspaceWaveImportSections}).
 */
final class WorkspaceCareerImportSections {

    private final Long freelanceId;
    private final ImportExtendedWriters extended;
    private final Validator validator;
    private final boolean apply;
    private final Map<Long, Long> projectIds;
    private final Map<Long, Long> experienceIds = new HashMap<>();

    WorkspaceCareerImportSections(Long freelanceId, ImportExtendedWriters extended, Validator validator,
                                  boolean apply, Map<Long, Long> projectIds) {
        this.freelanceId = freelanceId;
        this.extended = extended;
        this.validator = validator;
        this.apply = apply;
        this.projectIds = projectIds;
    }

    void run(List<WorkspaceImportReport.Section> sections, WorkspaceImportFile file) {
        sections.add(experiences(file.experiences()));
        sections.add(educations(file.educations()));
        sections.add(trainings(file.trainings()));
        sections.add(cvProfiles(file.cvProfiles()));
        sections.add(testimonials(file.testimonials()));
    }

    private WorkspaceImportReport.Section experiences(List<CareerDtos.Experience> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.EXPERIENCES);
        Map<String, Long> existing = new HashMap<>();
        for (CareerDtos.Experience e : extended.getCareer().experiences(freelanceId)) {
            existing.put(ImportWorkspaceIndex.name(e.employer()) + "|" + ImportWorkspaceIndex.name(e.title()) + "|" + e.startsOn(), e.id());
        }
        for (CareerDtos.Experience exp : items) {
            String label = Objects.toString(exp.title(), "") + " · " + Objects.toString(exp.employer(), "");
            String key = ImportWorkspaceIndex.name(exp.employer()) + "|" + ImportWorkspaceIndex.name(exp.title()) + "|" + exp.startsOn();
            if (existing.containsKey(key)) {
                if (exp.id() != null) {
                    experienceIds.put(exp.id(), existing.get(key));
                }
                section.duplicate(label);
                continue;
            }
            CareerDtos.ExperienceDetails details = new CareerDtos.ExperienceDetails(exp.employer(), exp.title(),
                exp.startsOn(), exp.endsOn(), exp.description(), exp.stack(), exp.shownPublicly());
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            Long createdId = WorkspaceImportRun.PENDING;
            if (apply) {
                CareerDtos.Experience created = extended.getCareer().createExperience(freelanceId, details);
                createdId = created.id();
            }
            if (exp.id() != null && createdId != null) {
                experienceIds.put(exp.id(), createdId);
            }
            existing.put(key, createdId);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section educations(List<CareerDtos.Education> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.EDUCATIONS);
        Set<String> existing = extended.getCareer().educations(freelanceId).stream()
            .map(e -> ImportWorkspaceIndex.name(e.school()) + "|" + ImportWorkspaceIndex.name(e.degree()) + "|" + e.endYear())
            .collect(Collectors.toCollection(HashSet::new));
        for (CareerDtos.Education edu : items) {
            String label = Objects.toString(edu.school(), "School");
            String key = ImportWorkspaceIndex.name(edu.school()) + "|" + ImportWorkspaceIndex.name(edu.degree()) + "|" + edu.endYear();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            CareerDtos.EducationDetails details = new CareerDtos.EducationDetails(edu.school(), edu.degree(),
                edu.startYear(), edu.endYear(), edu.shownPublicly());
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getCareer().createEducation(freelanceId, details);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section trainings(List<TrainingDtos.Training> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.TRAININGS);
        Set<String> existing = extended.getTrainings().list(freelanceId).stream()
            .map(t -> ImportWorkspaceIndex.name(t.title()) + "|" + ImportWorkspaceIndex.name(t.provider()) + "|" + t.startsOn())
            .collect(Collectors.toCollection(HashSet::new));
        for (TrainingDtos.Training training : items) {
            String label = Objects.toString(training.title(), "Training");
            String key = ImportWorkspaceIndex.name(training.title()) + "|" + ImportWorkspaceIndex.name(training.provider()) + "|" + training.startsOn();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            TrainingDtos.Details details = new TrainingDtos.Details(training.title(), training.provider(),
                training.startsOn(), training.endsOn(), training.hours(), training.cost(), training.certification(),
                training.certifiedOn(), training.certificationExpiresOn(), training.fund(), training.fundingStatus(),
                training.fundingDeadline(), training.fundedAmount(), training.notes(), null);
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                extended.getTrainings().create(freelanceId, details);
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private WorkspaceImportReport.Section cvProfiles(List<CvProfileDtos.Profile> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.CV_PROFILES);
        List<CvProfileDtos.Profile> current = extended.getCvProfiles().list(freelanceId);
        Set<String> existing = current.stream()
            .map(p -> ImportWorkspaceIndex.name(p.name())).collect(Collectors.toCollection(HashSet::new));
        int activeCount = (int) current.stream().filter(p -> !p.archived()).count();
        boolean hasArchived = items.stream().anyMatch(CvProfileDtos.Profile::archived);
        long incomingActive = items.stream().filter(p -> !p.archived()).count();
        boolean archivedFirst = hasArchived && activeCount < CvProfileService.PROFILES_MAX &&
            activeCount + incomingActive >= CvProfileService.PROFILES_MAX;
        List<Integer> order = new ArrayList<>();
        if (archivedFirst) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).archived()) {
                    order.add(i);
                }
            }
            for (int i = 0; i < items.size(); i++) {
                if (!items.get(i).archived()) {
                    order.add(i);
                }
            }
        } else {
            for (int i = 0; i < items.size(); i++) {
                order.add(i);
            }
        }
        Long userId = extended.userIdFor(freelanceId);
        Long defaultImportedId = null;
        Map<Integer, Long> importedByIndex = new TreeMap<>();
        for (int index : order) {
            CvProfileDtos.Profile profile = items.get(index);
            String label = Objects.toString(profile.name(), "CV profile");
            if (userId == null) {
                section.invalid(label, "No account found for workspace");
                continue;
            }
            String key = ImportWorkspaceIndex.name(profile.name());
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            if (!profile.archived() && activeCount >= CvProfileService.PROFILES_MAX) {
                section.invalid(label, CvProfileService.LIMIT_REACHED);
                continue;
            }
            List<CvProfileDtos.Item> missions = remapCvItems(profile.missions(), projectIds);
            List<CvProfileDtos.Item> positions = remapCvItems(profile.positions(), experienceIds);
            CvProfileDtos.Details details = new CvProfileDtos.Details(profile.name(), profile.language(), profile.headline(),
                profile.summary(), profile.skills(), missions, positions, profile.style(), profile.accent(), profile.photo(),
                profile.availability(), profile.dailyRate(), null, profile.showEducation(), profile.showCertifications(),
                profile.showLanguages(), profile.showSummary());
            String err = violations(details);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                CvProfileDtos.Profile created;
                if (profile.archived() && activeCount >= CvProfileService.PROFILES_MAX) {
                    created = extended.getCvProfiles().createArchived(userId, freelanceId, details);
                } else {
                    created = extended.getCvProfiles().create(userId, freelanceId, details);
                    if (profile.archived()) {
                        extended.getCvProfiles().archive(freelanceId, created.id(), true);
                    }
                }
                importedByIndex.put(index, created.id());
                if (!profile.archived()) {
                    activeCount++;
                    if (profile.isDefault()) {
                        defaultImportedId = created.id();
                    }
                }
            } else if (!profile.archived()) {
                activeCount++;
            }
            existing.add(key);
            section.add(label);
        }
        List<Long> orderedImportedIds = new ArrayList<>(importedByIndex.values());
        if (apply) {
            if (defaultImportedId != null) {
                extended.getCvProfiles().makeDefault(freelanceId, defaultImportedId);
            }
            if (orderedImportedIds.size() > 1) {
                List<Long> allOrdered = new ArrayList<>();
                current.forEach(p -> allOrdered.add(p.id()));
                allOrdered.addAll(orderedImportedIds);
                extended.getCvProfiles().reorder(freelanceId, allOrdered);
            }
        }
        return section.build();
    }

    private static List<CvProfileDtos.Item> remapCvItems(List<CvProfileDtos.Item> items, Map<Long, Long> idMap) {
        if (items == null) {
            return null;
        }
        List<CvProfileDtos.Item> remapped = new ArrayList<>();
        for (CvProfileDtos.Item item : items) {
            if (item.id() == null) {
                continue;
            }
            Long targetId = idMap.get(item.id());
            if (targetId != null) {
                remapped.add(new CvProfileDtos.Item(targetId, item.text()));
            }
        }
        return remapped;
    }

    private WorkspaceImportReport.Section testimonials(List<TestimonialDtos.Testimonial> items) {
        ImportSectionBuilder section = new ImportSectionBuilder(Kind.TESTIMONIALS);
        Set<String> existing = extended.getTestimonials().list(freelanceId).stream()
            .filter(t -> t.authorName() != null && t.text() != null)
            .map(t -> ImportWorkspaceIndex.name(t.authorName()) + "|" + t.text().strip())
            .collect(Collectors.toCollection(HashSet::new));
        for (TestimonialDtos.Testimonial testimonial : items) {
            if (testimonial.status() == TestimonialStatus.REQUESTED || blank(testimonial.authorName()) == null || blank(testimonial.text()) == null) {
                continue;
            }
            String label = testimonial.authorName();
            String key = ImportWorkspaceIndex.name(testimonial.authorName()) + "|" + testimonial.text().strip();
            if (existing.contains(key)) {
                section.duplicate(label);
                continue;
            }
            TestimonialDtos.ImportRequest req = new TestimonialDtos.ImportRequest(testimonial.authorName(),
                testimonial.authorTitle(), testimonial.text());
            String err = violations(req);
            if (!err.isEmpty()) {
                section.invalid(label, err);
                continue;
            }
            if (apply) {
                TestimonialDtos.Testimonial saved = extended.getTestimonials().importRecommendation(freelanceId, req);
                if (testimonial.status() == TestimonialStatus.APPROVED) {
                    extended.getTestimonials().setStatus(freelanceId, saved.id(), TestimonialStatus.APPROVED);
                }
            }
            existing.add(key);
            section.add(label);
        }
        return section.build();
    }

    private <T> String violations(T item) {
        Set<ConstraintViolation<T>> found = validator.validate(item);
        return found.stream().map(ConstraintViolation::getMessage).sorted().collect(Collectors.joining(", "));
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
