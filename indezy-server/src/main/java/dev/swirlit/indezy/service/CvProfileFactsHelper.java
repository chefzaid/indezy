package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.CvProfileRevision;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.CvProfileRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Package-private facts-diff, duplication, ordering and twin-translation helper extracted from {@link CvProfileService}. */
final class CvProfileFactsHelper {

    private CvProfileFactsHelper() {
    }

    static List<CvProfileDtos.Profile> listChecked(CvProfileRepository profiles, DossierService dossiers, CareerService career,
                                                   Long userId, Long freelanceId) {
        List<CvProfile> kept = profiles.findByFreelanceIdOrdered(freelanceId);
        if (kept.isEmpty()) {
            return List.of();
        }
        CvProfileDtos.Facts now = CvProfileMatchingAndTwinHelper.facts(dossiers, career, userId, freelanceId);
        return kept.stream().map(profile -> {
            CvProfileDtos.Profile dto = CvProfileService.dto(profile);
            return profile.getFacts() == null ? dto :
                dto.with(CvProfileService.changes(CvProfileMatchingAndTwinHelper.readFacts(profile.getFacts()), now, dto));
        }).toList();
    }

    static CvProfileDtos.Profile duplicate(CvProfileRepository profiles, DossierService dossiers, CareerService career,
                                           Long userId, Long freelanceId, CvProfile source) {
        if (profiles.countByFreelanceIdAndArchivedFalse(freelanceId) >= CvProfileService.PROFILES_MAX) {
            throw new InvalidStateException(CvProfileService.LIMIT_REACHED);
        }
        CvProfile copy = new CvProfile();
        copy.setFreelanceId(freelanceId);
        copy.setDefaultProfile(profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId).isEmpty());
        String suffix = " (copy)";
        copy.setName(source.getName().length() + suffix.length() > CvProfile.NAME_MAX ? source.getName() : source.getName() + suffix);
        copy.setLanguage(source.getLanguage());
        copy.setHeadline(source.getHeadline());
        copy.setSummary(source.getSummary());
        copy.setSkills(source.getSkills());
        copy.setMissions(source.getMissions());
        copy.setPositions(source.getPositions());
        copy.setStyle(source.getStyle());
        copy.setAccent(source.getAccent());
        copy.setPhoto(source.getPhoto());
        copy.setAvailability(source.getAvailability());
        copy.setDailyRate(source.getDailyRate());
        copy.setShowEducation(source.getShowEducation());
        copy.setShowCertifications(source.getShowCertifications());
        copy.setShowLanguages(source.getShowLanguages());
        copy.setShowSummary(source.getShowSummary());
        CvProfileMatchingAndTwinHelper.stamp(copy, CvProfileMatchingAndTwinHelper.facts(dossiers, career, userId, freelanceId));
        return CvProfileService.dto(profiles.save(copy));
    }

    static List<CvProfileDtos.Profile> reorder(CvProfileRepository profiles, Long freelanceId, List<Long> orderedIds) {
        List<CvProfile> existing = profiles.findByFreelanceIdOrdered(freelanceId);
        Map<Long, CvProfile> byId = new LinkedHashMap<>();
        existing.forEach(profile -> byId.put(profile.getId(), profile));
        int position = 0;
        for (Long id : orderedIds) {
            CvProfile profile = byId.remove(id);
            if (profile != null) {
                profile.setDisplayOrder(position++);
            }
        }
        for (CvProfile remaining : byId.values()) {
            remaining.setDisplayOrder(position++);
        }
        profiles.saveAllAndFlush(existing);
        return profiles.findByFreelanceIdOrdered(freelanceId).stream().map(CvProfileService::dto).toList();
    }

    static CvProfileDtos.Profile saveTwin(CvProfileService service, Long userId, Long freelanceId, CvProfile source,
                                          Map<String, String> translated) {
        DocumentLanguage language = source.getLanguage() == DocumentLanguage.EN ? DocumentLanguage.FR : DocumentLanguage.EN;
        CvProfile twin = service.twins.prepareTwin(source, freelanceId, language, service.profiles);
        if (twin.getId() != null) {
            service.keep(twin, CvProfileRevision.Kind.TRANSLATION, null);
        }
        List<Long> positionIds = service.career.experiences(freelanceId).stream().map(CareerDtos.Experience::id).toList();
        service.twins.applyTranslation(source, twin, language, translated, service.dossiers.missionIds(freelanceId), positionIds);
        CvProfileMatchingAndTwinHelper.stamp(twin, CvProfileMatchingAndTwinHelper.facts(service.dossiers, service.career, userId, freelanceId));
        twin = service.profiles.saveAndFlush(twin);
        twin.setTwinId(source.getId());
        source.setTwinId(twin.getId());
        return CvProfileService.dto(service.profiles.saveAndFlush(twin));
    }
}
