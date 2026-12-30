package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.util.SkillNames;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Handles CV profile language-twin extraction/translation assembly and dossier shaping so {@link CvProfileService}
 * stays focused on CRUD, matching, and revision lifecycle.
 */
@Service
public class CvProfileTwinService {

    /** Builds the translatable wording blocks of a CV profile after verifying active twin capacity. */
    CvProfileDtos.Wording wording(CvProfile source, Long freelanceId, CvProfileRepository profiles,
                                  java.util.function.Supplier<CvProfileDtos.Sources> sourcesSupplier) {
        boolean twinActive = source.getTwinId() != null &&
            profiles.findByIdAndFreelanceId(source.getTwinId(), freelanceId).filter(twin -> !twin.isArchived()).isPresent();
        if (!twinActive && profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= CvProfileService.PROFILES_MAX) {
            throw new InvalidStateException(CvProfileService.LIMIT_REACHED);
        }
        CvProfileDtos.Profile profile = CvProfileService.dto(source);
        CvProfileDtos.Sources sources = sourcesSupplier.get();
        List<CvProfileDtos.Block> blocks = new ArrayList<>();
        add(blocks, "headline", Objects.requireNonNullElse(profile.headline(), Objects.toString(sources.headline(), "")));
        add(blocks, "summary", Objects.requireNonNullElse(profile.summary(), Objects.toString(sources.summary(), "")));
        add(blocks, "availability", profile.availability());
        shown("mission", sources.missions(), profile.missions()).forEach(block -> add(blocks, block.key(), block.text()));
        shown("position", sources.positions(), profile.positions()).forEach(block -> add(blocks, block.key(), block.text()));
        return new CvProfileDtos.Wording(profile.id(), profile.language() == DocumentLanguage.EN ? DocumentLanguage.FR : DocumentLanguage.EN, blocks);
    }

    /** Resolves or creates the target twin entity for {@code source}, checking the active profile limit. */
    CvProfile prepareTwin(CvProfile source, Long freelanceId, DocumentLanguage language, CvProfileRepository profiles) {
        CvProfile twin = source.getTwinId() == null ? null : profiles.findByIdAndFreelanceId(source.getTwinId(), freelanceId).orElse(null);
        if (twin == null) {
            if (profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= CvProfileService.PROFILES_MAX) {
                throw new InvalidStateException(CvProfileService.LIMIT_REACHED);
            }
            twin = new CvProfile();
            twin.setFreelanceId(freelanceId);
            String suffix = " (" + language.name() + ")";
            twin.setName(source.getName().length() + suffix.length() > CvProfile.NAME_MAX ? source.getName() : source.getName() + suffix);
        } else if (twin.isArchived()) {
            if (profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= CvProfileService.PROFILES_MAX) {
                throw new InvalidStateException(CvProfileService.LIMIT_REACHED);
            }
            twin.setArchived(false);
        }
        return twin;
    }

    /** Applies source layout/facts and translated text blocks onto {@code twin}. */
    void applyTranslation(CvProfile source, CvProfile twin, DocumentLanguage language, Map<String, String> translated,
                          List<Long> missionIds, List<Long> positionIds) {
        twin.setLanguage(language);
        twin.setHeadline(cut(translated.get("headline"), 120));
        twin.setSummary(cut(translated.get("summary"), CvProfileDtos.SUMMARY_MAX));
        twin.setSkills(source.getSkills());
        twin.setStyle(source.getStyle());
        twin.setAccent(source.getAccent());
        twin.setPhoto(source.getPhoto());
        // The availability line is wording, translated with the rest (kept as it is when the AI left it out); the rate is a fact.
        String translatedAvailability = cut(translated.get("availability"), CvProfile.AVAILABILITY_MAX);
        twin.setAvailability(translatedAvailability != null ? translatedAvailability : source.getAvailability());
        twin.setDailyRate(source.getDailyRate());
        twin.setShowEducation(source.getShowEducation());
        twin.setShowCertifications(source.getShowCertifications());
        twin.setShowLanguages(source.getShowLanguages());
        twin.setShowSummary(source.getShowSummary());
        CvProfileDtos.Profile from = CvProfileService.dto(source);
        twin.setMissions(CvProfileService.json(twinItems("mission", from.missions(), missionIds, translated)));
        twin.setPositions(CvProfileService.json(twinItems("position", from.positions(), positionIds, translated)));
    }

    /**
     * The source's items, in its order (all of the profile's, in the profile's order, when it shows all), each with its
     * translated wording; an item without any stays as the profile says.
     */
    static List<CvProfileDtos.Item> twinItems(String kind, List<CvProfileDtos.Item> chosen, List<Long> allIds, Map<String, String> translated) {
        List<Long> ids = chosen != null ? chosen.stream().map(CvProfileDtos.Item::id).toList() : allIds;
        return ids.stream().map(itemId -> new CvProfileDtos.Item(itemId, cut(translated.get(kind + "-" + itemId), CvProfileDtos.TEXT_MAX))).toList();
    }

    /**
     * The dossier with a profile's choices: its headline and summary instead of the profile's, the skills it names in its
     * order (those the profile no longer holds left out), the missions and positions it names in its order with its
     * wording (those gone from the profile left out); a choice left null keeps the profile's. The facts stay the dossier's.
     */
    public static DossierDto shape(DossierDto dossier, List<Long> missionIds, List<Long> positionIds, CvProfileDtos.Profile profile) {
        List<DossierDto.Skill> skills = dossier.skills();
        if (profile.skills() != null) {
            Map<String, DossierDto.Skill> byName = new LinkedHashMap<>();
            dossier.skills().forEach(skill -> byName.putIfAbsent(
                SkillNames.key(SkillNames.canonical(skill.name())), skill));
            skills = profile.skills().stream()
                .map(name -> byName.remove(SkillNames.key(SkillNames.canonical(name))))
                .filter(Objects::nonNull).toList();
        }
        String summary = Boolean.FALSE.equals(profile.showSummary()) ? null :
            (blank(profile.summary()) == null ? dossier.summary() : profile.summary().strip());
        return new DossierDto(dossier.name(), blank(profile.headline()) == null ? dossier.position() : profile.headline().strip(), dossier.city(),
            dossier.contact(), summary, skills,
            Boolean.FALSE.equals(profile.showLanguages()) ? List.of() : dossier.languages(),
            Boolean.FALSE.equals(profile.showCertifications()) ? List.of() : dossier.certifications(),
            items(dossier.missions(), missionIds, profile.missions()),
            items(dossier.positions(), positionIds, profile.positions()),
            Boolean.FALSE.equals(profile.showEducation()) ? List.of() : dossier.education(), null, null)
            .withTerms(profile.availability(), profile.dailyRate());
    }

    private static List<DossierDto.Mission> items(List<DossierDto.Mission> items, List<Long> ids, List<CvProfileDtos.Item> chosen) {
        if (chosen == null) {
            return items;
        }
        Map<Long, DossierDto.Mission> byId = new LinkedHashMap<>();
        for (int index = 0; index < Math.min(items.size(), ids.size()); index++) {
            byId.put(ids.get(index), items.get(index));
        }
        List<DossierDto.Mission> shown = new ArrayList<>();
        for (CvProfileDtos.Item item : chosen) {
            DossierDto.Mission mission = byId.remove(item.id());
            if (mission != null) {
                String text = blank(item.text());
                shown.add(text == null ? mission : new DossierDto.Mission(mission.role(), mission.client(), mission.startsOn(), mission.endsOn(),
                    mission.stack(), cut(text, CvProfileDtos.TEXT_MAX)));
            }
        }
        return shown;
    }

    private static void add(List<CvProfileDtos.Block> blocks, String key, String text) {
        if (text != null && !text.isBlank()) {
            blocks.add(new CvProfileDtos.Block(key, text.strip()));
        }
    }

    /** The items a profile shows, in its order, each with its own wording or the profile's description. */
    private static List<CvProfileDtos.Block> shown(String kind, List<CvProfileDtos.Source> sources, List<CvProfileDtos.Item> chosen) {
        Map<Long, CvProfileDtos.Source> byId = new LinkedHashMap<>();
        sources.forEach(source -> byId.put(source.id(), source));
        List<CvProfileDtos.Item> items = chosen != null ? chosen : sources.stream().map(source -> new CvProfileDtos.Item(source.id(), null)).toList();
        return items.stream().filter(item -> byId.containsKey(item.id()))
            .map(item -> new CvProfileDtos.Block(kind + "-" + item.id(), blank(item.text()) != null ? item.text().strip() : byId.get(item.id()).description()))
            .toList();
    }

    static String cut(String text, int max) {
        String clean = blank(text);
        return clean == null || clean.length() <= max ? clean : clean.substring(0, max);
    }

    private static String blank(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
