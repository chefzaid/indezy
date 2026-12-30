package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferMatchDto;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.TravelMode;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferSpecifications.Origin;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.scraping.GeoLocator;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Freelancer match-profile assembly and location/commute reach calculations extracted from {@link OfferSearchService}.
 */
final class OfferSearchProfileHelper {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final double REACHABLE_COMMUTE_FACTOR = 1.5;

    private OfferSearchProfileHelper() {
    }

    static OfferMatch.Profile profile(FreelanceRepository freelances, GeoLocator geoLocator,
                                      OfferMentionIndexer mentions, Clock clock, Long freelanceId) {
        List<Object[]> rows = freelances.findMatchProfileData(freelanceId);
        Optional<GeoLocator.Place> home;
        Integer targetDailyRate;
        LocalDate availability;
        Integer maxDrive;
        Integer maxTransit;
        OfferMatch.Weights weights;
        if (rows != null && !rows.isEmpty()) {
            Object[] row = rows.getFirst();
            String city = (String) row[0];
            home = city == null || city.isBlank() ? Optional.empty() : geoLocator.cachedCity(city);
            targetDailyRate = (Integer) row[1];
            availability = (LocalDate) row[2];
            maxDrive = (Integer) row[3];
            maxTransit = (Integer) row[4];
            weights = OfferMatch.Weights.of((Integer) row[5], (Integer) row[6], (Integer) row[7], (Integer) row[8]);
        } else {
            home = home(freelances, geoLocator, freelanceId);
            targetDailyRate = freelances.findTargetDailyRate(freelanceId).orElse(null);
            availability = freelances.findAvailabilityDate(freelanceId).orElse(null);
            maxDrive = freelances.findMaxDriveMinutes(freelanceId).orElse(null);
            maxTransit = freelances.findMaxTransitMinutes(freelanceId).orElse(null);
            weights = freelances.findMatchWeights(freelanceId).stream().findFirst()
                .map(row -> OfferMatch.Weights.of((Integer) row[0], (Integer) row[1], (Integer) row[2], (Integer) row[3]))
                .orElse(OfferMatch.Weights.USUAL);
        }
        boolean homeIdf = home.map(CommuteService::ileDeFrance).orElse(false);
        OfferMatch.Profile profile = new OfferMatch.Profile(freelances.findProfileSkills(freelanceId),
            targetDailyRate, home.map(OfferSearchProfileHelper::origin).orElse(null),
            availability, LocalDate.now(clock.withZone(PARIS)))
            .inIleDeFrance(homeIdf);
        if (maxDrive != null || maxTransit != null) {
            profile = profile.reaching(reach(maxDrive, maxTransit, 1, homeIdf),
                reach(maxDrive, maxTransit, REACHABLE_COMMUTE_FACTOR, homeIdf));
        }
        profile = profile.weighing(weights);
        return profile.canMatch() && mentions != null ? profile.recording(mentions.indexed(profile.terms())) : profile;
    }

    static OfferMatchDto matchProject(OfferMatch.Profile profile, GeoLocator geoLocator, Project project) {
        if (project == null || profile == null || !profile.canMatch()) {
            return null;
        }
        String place = project.getPlace();
        GeoLocator.Place located = place == null || place.isBlank() ? null : geoLocator.cachedCity(place).orElse(null);
        return OfferMatch.score(project,
            located == null ? null : located.latitude(),
            located == null ? null : located.longitude(),
            profile);
    }

    static Optional<GeoLocator.Place> home(FreelanceRepository freelances, GeoLocator geoLocator, Long freelanceId) {
        return freelances.findProfileCity(freelanceId)
            .filter(city -> !city.isBlank())
            .or(() -> freelances.findById(freelanceId).map(Freelance::getCity).filter(city -> !city.isBlank()))
            .flatMap(geoLocator::cachedCity);
    }

    static Origin origin(GeoLocator.Place place) {
        return new Origin(place.latitude(), place.longitude());
    }

    private static double reach(Integer drive, Integer transit, double factor, boolean ileDeFrance) {
        double byCar = drive == null ? 0 : CommuteService.reachKm((int) Math.round(drive * factor), TravelMode.DRIVING, ileDeFrance);
        double byTransit = transit == null ? 0 :
            CommuteService.reachKm((int) Math.round(transit * factor), TravelMode.TRANSIT, ileDeFrance);
        return Math.max(byCar, byTransit);
    }
}
