package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.model.enums.DossierStyle;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.util.SkillNames;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

/**
 * Matching, facts/sources extraction, and entity/DTO serialization helpers extracted from {@link CvProfileService}.
 */
final class CvProfileMatchingAndTwinHelper {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private CvProfileMatchingAndTwinHelper() {
    }

    static CvProfileDtos.Facts facts(DossierService dossiers, CareerService career, Long userId, Long freelanceId) {
        DossierDto dossier = dossiers.dossier(userId, freelanceId, DossierLayout.NAMED);
        Map<String, CvProfileDtos.ItemFacts> items = new LinkedHashMap<>();
        List<Long> missionIds = dossiers.missionIds(freelanceId);
        for (int index = 0; index < Math.min(missionIds.size(), dossier.missions().size()); index++) {
            items.put("mission-" + missionIds.get(index), itemFacts(dossier.missions().get(index)));
        }
        List<CareerDtos.Experience> experiences = career.experiences(freelanceId);
        for (int index = 0; index < Math.min(experiences.size(), dossier.positions().size()); index++) {
            items.put("position-" + experiences.get(index).id(), itemFacts(dossier.positions().get(index)));
        }
        return new CvProfileDtos.Facts(
            dossier.skills().stream().map(DossierDto.Skill::name).toList(),
            dossier.certifications(),
            items
        );
    }

    private static CvProfileDtos.ItemFacts itemFacts(DossierDto.Mission mission) {
        return new CvProfileDtos.ItemFacts(
            mission.role(),
            Objects.toString(mission.startsOn(), null),
            Objects.toString(mission.endsOn(), null),
            mission.stack()
        );
    }

    static CvProfileDtos.Sources sources(DossierService dossiers, CareerService career, Long userId, Long freelanceId) {
        DossierDto dossier = dossiers.dossier(userId, freelanceId, DossierLayout.NAMED);
        List<Long> missionIds = dossiers.missionIds(freelanceId);
        List<CareerDtos.Experience> experiences = career.experiences(freelanceId);
        List<CvProfileDtos.Source> missions = new ArrayList<>();
        for (int index = 0; index < Math.min(missionIds.size(), dossier.missions().size()); index++) {
            DossierDto.Mission mission = dossier.missions().get(index);
            missions.add(new CvProfileDtos.Source(missionIds.get(index), mission.role(), mission.description()));
        }
        return new CvProfileDtos.Sources(
            dossier.position(),
            dossier.summary(),
            dossier.skills().stream().map(DossierDto.Skill::name).toList(),
            missions,
            experiences.stream().map(exp -> new CvProfileDtos.Source(exp.id(), exp.title(), exp.description())).toList()
        );
    }

    static List<Optional<CvProfileDtos.Profile>> closest(
            List<CvProfileDtos.Profile> allProfiles,
            DossierService dossiers,
            Long userId,
            Long freelanceId,
            List<Set<String>> askedEach) {
        List<CvProfileDtos.Profile> active = allProfiles.stream().filter(profile -> !profile.archived()).toList();
        if (active.isEmpty()) {
            return askedEach.stream().map(asked -> Optional.<CvProfileDtos.Profile>empty()).toList();
        }
        List<String> all = askedEach.stream().allMatch(Set::isEmpty) ? List.of() : dossiers.dossier(userId, freelanceId, DossierLayout.NAMED)
            .skills().stream().map(DossierDto.Skill::name).toList();
        return askedEach.stream().map(asked -> {
            ToLongFunction<CvProfileDtos.Profile> matches = profile -> (profile.skills() == null ? all : profile.skills()).stream()
                .map(skill -> SkillNames.key(SkillNames.canonical(skill)))
                .filter(asked::contains)
                .distinct()
                .count();
            return active.stream().max(Comparator.comparingLong(matches)
                .thenComparing(CvProfileDtos.Profile::isDefault)
                .thenComparing(Comparator.comparing(CvProfileDtos.Profile::id).reversed()));
        }).toList();
    }

    static Set<String> offerSkillKeys(JobOfferRepository offers, Long offerId) {
        return offers.findById(offerId).orElseThrow(() -> new ResourceNotFoundException("Offer not found")).getSkills().stream()
            .map(skill -> SkillNames.key(SkillNames.canonical(skill)))
            .collect(Collectors.toSet());
    }

    static Set<String> projectSkillKeys(ProjectRepository projectRepository, Long freelanceId, Long projectId) {
        Project project = projectRepository.findById(projectId)
            .filter(found -> found.getFreelance() == null || freelanceId.equals(found.getFreelance().getId()))
            .orElseThrow(() -> new ResourceNotFoundException("Project not found"));
        String stack = Objects.toString(project.getTechStack(), "");
        return Arrays.stream(stack.split("[,;/|]"))
            .map(String::strip)
            .filter(s -> !s.isEmpty())
            .map(skill -> SkillNames.key(SkillNames.canonical(skill)))
            .filter(k -> !k.isEmpty())
            .collect(Collectors.toSet());
    }

    static CvProfile inLanguage(CvProfileRepository profiles, Long freelanceId, CvProfile profile, DocumentLanguage language) {
        if (language == null || language == profile.getLanguage() || profile.getTwinId() == null) {
            return profile;
        }
        return profiles.findByIdAndFreelanceId(profile.getTwinId(), freelanceId)
            .filter(twin -> !twin.isArchived() && twin.getLanguage() == language)
            .orElse(profile);
    }

    static void stamp(CvProfile profile, CvProfileDtos.Facts facts) {
        profile.setFacts(JSON.writeValueAsString(facts));
    }

    static CvProfileDtos.Facts readFacts(String json) {
        return JSON.readValue(json, CvProfileDtos.Facts.class);
    }

    static CvProfileDtos.Details details(CvProfile profile) {
        CvProfileDtos.Profile dto = dto(profile);
        return new CvProfileDtos.Details(dto.name(), dto.language(), dto.headline(), dto.summary(), dto.skills(), dto.missions(), dto.positions(),
            dto.style(), dto.accent(), dto.photo(), dto.availability(), dto.dailyRate(), null,
            dto.showEducation(), dto.showCertifications(), dto.showLanguages(), dto.showSummary());
    }

    static void write(CvProfile profile, CvProfileDtos.Details details) {
        profile.setName(details.name().strip());
        profile.setLanguage(details.language() == null ? DocumentLanguage.FR : details.language());
        profile.setHeadline(blank(details.headline()));
        profile.setSummary(blank(details.summary()));
        profile.setSkills(details.skills() == null ? null : JSON.writeValueAsString(
            details.skills().stream().filter(Objects::nonNull).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList()));
        profile.setMissions(json(details.missions()));
        profile.setPositions(json(details.positions()));
        profile.setStyle(details.style() == null ? DossierStyle.CLASSIC : details.style());
        profile.setAccent(blank(details.accent()) == null ? null : details.accent().strip().toUpperCase(Locale.ROOT));
        profile.setPhoto(Boolean.TRUE.equals(details.photo()) ? Boolean.TRUE : null);
        profile.setAvailability(blank(details.availability()));
        profile.setDailyRate(details.dailyRate());
        profile.setShowEducation(Boolean.FALSE.equals(details.showEducation()) ? Boolean.FALSE : null);
        profile.setShowCertifications(Boolean.FALSE.equals(details.showCertifications()) ? Boolean.FALSE : null);
        profile.setShowLanguages(Boolean.FALSE.equals(details.showLanguages()) ? Boolean.FALSE : null);
        profile.setShowSummary(Boolean.FALSE.equals(details.showSummary()) ? Boolean.FALSE : null);
    }

    static String json(List<CvProfileDtos.Item> items) {
        if (items == null) {
            return null;
        }
        Map<Long, CvProfileDtos.Item> byId = new LinkedHashMap<>();
        items.forEach(item -> byId.putIfAbsent(item.id(), new CvProfileDtos.Item(item.id(), blank(item.text()))));
        return JSON.writeValueAsString(List.copyOf(byId.values()));
    }

    static CvProfileDtos.Profile dto(CvProfile profile) {
        return new CvProfileDtos.Profile(profile.getId(), profile.getName(), profile.isDefaultProfile(), profile.getLanguage(), profile.getHeadline(),
            profile.getSummary(), profile.getSkills() == null ? null : Arrays.asList(JSON.readValue(profile.getSkills(), String[].class)),
            read(profile.getMissions()), read(profile.getPositions()), profile.getUpdatedAt(), profile.getTwinId(), profile.isArchived(),
            profile.getStyle() == null ? DossierStyle.CLASSIC : profile.getStyle(), profile.getAccent(), Boolean.TRUE.equals(profile.getPhoto()), List.of(),
            profile.getAvailability(), profile.getDailyRate(), profile.getVersion(),
            !Boolean.FALSE.equals(profile.getShowEducation()), !Boolean.FALSE.equals(profile.getShowCertifications()),
            !Boolean.FALSE.equals(profile.getShowLanguages()), !Boolean.FALSE.equals(profile.getShowSummary()), profile.getDisplayOrder());
    }

    private static List<CvProfileDtos.Item> read(String json) {
        return json == null ? null : Arrays.asList(JSON.readValue(json, CvProfileDtos.Item[].class));
    }

    private static String blank(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
