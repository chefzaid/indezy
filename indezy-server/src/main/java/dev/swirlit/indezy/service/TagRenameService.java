package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.ProfileExperience;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.SkillNames;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Cross-workspace skill/tag rename propagation across projects, past experiences, user profile skills/details,
 * CV profiles, and saved offer searches.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TagRenameService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int EXPERIENCE_STACK_MAX = 500;

    private final ProjectRepository projectRepository;
    private final FreelanceRepository freelanceRepository;
    private final UserRepository userRepository;
    private final ProfileExperienceRepository profileExperienceRepository;
    private final CvProfileRepository cvProfileRepository;
    private final SavedOfferSearchRepository savedOfferSearchRepository;

    /**
     * Renames a skill/tech-stack tag across every project of a freelance, and propagates the rename to profile skills
     * and details, past experiences, CV profiles, and saved offer searches. Returns the number of projects changed.
     */
    @Transactional
    public int renameTag(Long freelanceId, String from, String to) {
        String fromTag = from == null ? "" : from.trim();
        String toTag = to == null ? "" : to.trim();
        if (fromTag.isEmpty() || toTag.isEmpty()) {
            throw new IllegalArgumentException("Both the current and new tag names are required");
        }
        if (toTag.contains(",") || toTag.length() > ProjectService.TAG_MAX) {
            throw new IllegalArgumentException("The new name must be one skill of at most " +
                ProjectService.TAG_MAX + " characters, without a comma");
        }

        List<Map.Entry<Project, String>> changes = new ArrayList<>();
        for (Project project : projectRepository.findByFreelanceId(freelanceId)) {
            String renamed = ProjectTagRenamer.renameTechStack(project.getTechStack(), fromTag, toTag);
            if (renamed != null) {
                if (renamed.length() > Project.TECH_STACK_MAX) {
                    throw new IllegalArgumentException(String.format("Renamed, the skills of an opportunity would be longer than %d characters",
                        Project.TECH_STACK_MAX));
                }
                changes.add(Map.entry(project, renamed));
            }
        }
        List<Map.Entry<ProfileExperience, String>> experienceChanges = new ArrayList<>();
        if (profileExperienceRepository != null) {
            for (ProfileExperience experience : profileExperienceRepository.findByFreelanceId(freelanceId)) {
                String renamed = ProjectTagRenamer.renameTechStack(experience.getStack(), fromTag, toTag);
                if (renamed != null) {
                    if (renamed.length() > EXPERIENCE_STACK_MAX) {
                        throw new IllegalArgumentException(String.format("Renamed, the skills of an experience would be longer than %d characters",
                            EXPERIENCE_STACK_MAX));
                    }
                    experienceChanges.add(Map.entry(experience, renamed));
                }
            }
        }
        if (!changes.isEmpty()) {
            List<Project> toSave = new ArrayList<>(changes.size());
            for (Map.Entry<Project, String> change : changes) {
                change.getKey().setTechStack(change.getValue());
                toSave.add(change.getKey());
            }
            projectRepository.saveAllAndFlush(toSave);
        }
        if (!experienceChanges.isEmpty()) {
            List<ProfileExperience> toSave = new ArrayList<>(experienceChanges.size());
            for (Map.Entry<ProfileExperience, String> change : experienceChanges) {
                change.getKey().setStack(change.getValue());
                toSave.add(change.getKey());
            }
            profileExperienceRepository.saveAllAndFlush(toSave);
        }
        propagateToProfile(freelanceId, fromTag, toTag);
        propagateToCvProfiles(freelanceId, fromTag, toTag);
        propagateToSavedSearches(freelanceId, fromTag, toTag);
        return changes.size();
    }

    private void propagateToProfile(Long freelanceId, String fromTag, String toTag) {
        if (userRepository == null) {
            return;
        }
        Freelance freelance = freelanceRepository.findById(freelanceId).orElse(null);
        if (freelance == null || freelance.getEmail() == null) {
            return;
        }
        User user = userRepository.findByEmail(freelance.getEmail()).orElse(null);
        if (user == null) {
            return;
        }
        boolean changed = false;
        List<String> renamedSkills = ProjectTagRenamer.renameSkillList(user.getSkills(), fromTag, toTag);
        if (renamedSkills != null) {
            user.setSkills(renamedSkills);
            changed = true;
        }
        Map<String, SkillDetail> details = user.getSkillDetails();
        if (!details.isEmpty()) {
            String matchedKey = details.keySet().stream()
                .filter(k -> k.equalsIgnoreCase(fromTag) && !k.equals(toTag))
                .findFirst()
                .orElseGet(() -> details.keySet().stream()
                    .filter(k -> !k.equals(toTag) && SkillNames.same(k, fromTag))
                    .findFirst().orElse(null));
            if (matchedKey != null) {
                SkillDetail moved = details.remove(matchedKey);
                String targetKey = details.keySet().stream()
                    .filter(k -> k.equalsIgnoreCase(toTag))
                    .findFirst()
                    .orElseGet(() -> details.keySet().stream().filter(k -> SkillNames.same(k, toTag)).findFirst().orElse(toTag));
                SkillDetail existing = details.get(targetKey);
                if (existing == null) {
                    details.put(targetKey, moved);
                } else {
                    if (existing.getLevel() == null && moved.getLevel() != null) {
                        existing.setLevel(moved.getLevel());
                    }
                    if (existing.getYears() == null && moved.getYears() != null) {
                        existing.setYears(moved.getYears());
                    }
                }
                user.setSkillDetails(details);
                changed = true;
            }
        }
        if (changed) {
            userRepository.saveAndFlush(user);
        }
    }

    private void propagateToCvProfiles(Long freelanceId, String fromTag, String toTag) {
        if (cvProfileRepository == null) {
            return;
        }
        List<CvProfile> modified = new java.util.ArrayList<>();
        for (CvProfile profile : cvProfileRepository.findByFreelanceIdOrderByCreatedAtAscIdAsc(freelanceId)) {
            if (profile.getSkills() == null || profile.getSkills().isBlank()) {
                continue;
            }
            try {
                List<String> current = JSON.readValue(profile.getSkills(), new TypeReference<List<String>>() { });
                List<String> renamed = ProjectTagRenamer.renameSkillList(current, fromTag, toTag);
                if (renamed != null) {
                    profile.setSkills(JSON.writeValueAsString(renamed));
                    modified.add(profile);
                }
            } catch (Exception e) {
                log.debug("Skipping CV profile {} skills during tag rename: {}", profile.getId(), e.getMessage());
            }
        }
        if (!modified.isEmpty()) {
            cvProfileRepository.saveAllAndFlush(modified);
        }
    }

    private void propagateToSavedSearches(Long freelanceId, String fromTag, String toTag) {
        if (savedOfferSearchRepository == null) {
            return;
        }
        List<SavedOfferSearch> modified = new java.util.ArrayList<>();
        for (SavedOfferSearch search : savedOfferSearchRepository.findByFreelanceIdOrderByNameAsc(freelanceId)) {
            if (search.getFilters() == null || search.getFilters().isBlank()) {
                continue;
            }
            try {
                OfferSearchRequest filters = JSON.readValue(search.getFilters(), OfferSearchRequest.class);
                List<String> renamed = ProjectTagRenamer.renameSkillList(filters.getSkills(), fromTag, toTag);
                if (renamed != null) {
                    filters.setSkills(renamed);
                    search.setFilters(JSON.writeValueAsString(filters));
                    modified.add(search);
                }
            } catch (Exception e) {
                log.debug("Skipping saved search {} filters during tag rename: {}", search.getId(), e.getMessage());
            }
        }
        if (!modified.isEmpty()) {
            savedOfferSearchRepository.saveAllAndFlush(modified);
        }
    }
}
