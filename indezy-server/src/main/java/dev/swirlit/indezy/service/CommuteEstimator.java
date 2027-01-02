package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferCommuteDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.CommuteUnavailable;
import dev.swirlit.indezy.model.enums.TravelMode;
import dev.swirlit.indezy.repository.JobOfferSpecifications;
import dev.swirlit.indezy.scraping.GeoLocator;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Straight-line commute speed-band estimation, rush-hour multipliers, Île-de-France classification, and address
 * formatting extracted from {@link CommuteService}.
 */
final class CommuteEstimator {

    static final double ROAD_FACTOR = 1.3;
    static final double RUSH_ILE_DE_FRANCE = 2.7;
    static final double RUSH_CITY = 1.4;
    static final double RUSH_SHORT = 1.2;
    static final double RUSH_TRANSIT = 1.15;
    static final double RUSH_SHORT_KM = 10;
    private static final double[][] CAR_BANDS = {{5, 30}, {20, 70}, {Double.MAX_VALUE, 100}};
    private static final double[][] TRANSIT_BANDS = {{10, 18}, {40, 45}, {150, 70}, {Double.MAX_VALUE, 200}};
    private static final double PARKING_MINUTES = 5;
    private static final double TRANSIT_ACCESS_MINUTES = 15;
    private static final Set<String> ILE_DE_FRANCE = Set.of("75", "77", "78", "91", "92", "93", "94", "95");
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private CommuteEstimator() {
    }

    static Map<String, CommuteService.Trip> estimate(GeoLocator geoLocator, String origin,
                                                     List<String> destinations, TravelMode mode) {
        Map<String, CommuteService.Trip> found = new HashMap<>();
        if (!geoLocator.canLocate()) {
            destinations.forEach(destination -> found.put(destination, CommuteService.Trip.none(CommuteUnavailable.NO_API_KEY)));
            return found;
        }
        Optional<GeoLocator.Place> home = geoLocator.locateAddress(origin);
        for (String destination : new LinkedHashSet<>(destinations)) {
            Optional<GeoLocator.Place> place = home.isEmpty() ? Optional.empty() : geoLocator.locateAddress(destination);
            found.put(destination, place.map(there -> estimated(Math.sqrt(JobOfferSpecifications.squaredDistanceKm(
                new JobOfferSpecifications.Origin(home.get().latitude(), home.get().longitude()), there.latitude(), there.longitude())), mode,
                ileDeFrance(home.get()) || ileDeFrance(there)))
                .orElseGet(() -> CommuteService.Trip.none(CommuteUnavailable.NOT_FOUND)));
        }
        return found;
    }

    static CommuteService.Trip estimated(double straightKm, TravelMode mode, boolean ileDeFrance) {
        double roadKm = straightKm * ROAD_FACTOR;
        double minutes;
        double rushMinutes;
        if (mode == TravelMode.DRIVING) {
            double town = PARKING_MINUTES + minutes(Math.min(roadKm, RUSH_SHORT_KM), CAR_BANDS);
            double beyond = minutes(roadKm, CAR_BANDS) - minutes(Math.min(roadKm, RUSH_SHORT_KM), CAR_BANDS);
            minutes = town + beyond;
            rushMinutes = town * RUSH_SHORT + beyond * (ileDeFrance ? RUSH_ILE_DE_FRANCE : RUSH_CITY);
        } else {
            minutes = TRANSIT_ACCESS_MINUTES + minutes(roadKm, TRANSIT_BANDS);
            rushMinutes = minutes * RUSH_TRANSIT;
        }
        return new CommuteService.Trip((int) Math.round(minutes * 60), (int) Math.round(rushMinutes * 60), null,
            (int) Math.round(roadKm * 1000), null, null, true);
    }

    private static double minutes(double km, double[][] bands) {
        double minutes = 0;
        double from = 0;
        for (double[] band : bands) {
            double to = Math.min(km, band[0]);
            if (to > from) {
                minutes += (to - from) / band[1] * 60;
            }
            from = band[0];
        }
        return minutes;
    }

    static boolean ileDeFrance(GeoLocator.Place place) {
        return ileDeFrance(place.departmentCode());
    }

    static boolean ileDeFrance(String departmentCode) {
        return departmentCode != null && ILE_DE_FRANCE.contains(departmentCode);
    }

    static OfferCommuteDto offerCommute(double straightKm, String departmentCode, boolean homeIleDeFrance) {
        boolean idf = homeIleDeFrance || ileDeFrance(departmentCode);
        CommuteService.Trip car = estimated(straightKm, TravelMode.DRIVING, idf);
        CommuteService.Trip transit = estimated(straightKm, TravelMode.TRANSIT, idf);
        return new OfferCommuteDto(minutes(car.seconds()), minutes(car.rushSeconds()), minutes(transit.seconds()),
            minutes(transit.rushSeconds()));
    }

    private static int minutes(int seconds) {
        return (int) Math.round(seconds / 60.0);
    }

    static Instant rushHour(Instant now) {
        ZonedDateTime day = now.atZone(PARIS).toLocalDate().plusDays(1).atTime(8, 30).atZone(PARIS);
        while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        return day.toInstant();
    }

    static String address(String street, String city) {
        StringBuilder sb = new StringBuilder();
        if (street != null && !street.isBlank()) {
            sb.append(street.trim());
        }
        if (city != null && !city.isBlank()) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append(city.trim());
        }
        return sb.toString();
    }

    static String destination(Project project) {
        if (project.getWorkAddress() != null && !project.getWorkAddress().isBlank()) {
            return project.getWorkAddress().strip();
        }
        Client client = project.getClient();
        return client == null ? "" : address(client.getAddress(), client.getCity());
    }
}
