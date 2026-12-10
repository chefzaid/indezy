package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.tax.KilometreScale;
import org.springframework.beans.factory.annotation.Autowired;
import dev.swirlit.indezy.model.ActivityDay;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.VehicleType;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.util.CsvText;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The year's professional kilometres (see docs/features.md#professional-kilometres): each validated activity report's
 * days on site times its mission's round trip by car, a row per month and mission, then a total per client and the
 * year's total, for the accountant to claim mileage.
 */
@Service
@RequiredArgsConstructor
public class ProfessionalKilometresService {

    static final String SEPARATOR = ";";
    private static final BigDecimal METRES_PER_KM = BigDecimal.valueOf(1000);
    private static final String[] FRENCH_HEADERS = {"Mois", "Client", "Mission", "Jours sur site", "Aller-retour (km)", "Kilomètres"};
    private static final String[] ENGLISH_HEADERS = {"Month", "Client", "Mission", "Days on site", "Round trip (km)", "Kilometres"};

    private final ActivityReportRepository reports;
    private final CommuteService commutes;
    private final Transactions transactions;

    private FreelanceRepository freelances;
    private UserRepository users;

    /** The workspace's account, for its car: without them, the CSV gives no amount. */
    @Autowired(required = false)
    void setAccounts(FreelanceRepository freelanceRepository, UserRepository userRepository) {
        this.freelances = freelanceRepository;
        this.users = userRepository;
    }

    /** A validated month of a mission, as the CSV writes it, with its way from home read beforehand. */
    private record Row(int month, Long missionId, String client, String role, BigDecimal days, String origin, String destination) {
    }

    /** The reports and the car read in a transaction; the road distances asked of Google once it ended. */
    public String csv(Long freelanceId, int year, DocumentLanguage language) {
        boolean french = language != DocumentLanguage.EN;
        record Read(List<Row> rows, Optional<User> car) {
        }
        Read read = transactions.read(() -> new Read(reports.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(freelanceId).stream()
            .filter(report -> report.getReportYear() == year && report.getStatus() == ActivityReportStatus.VALIDATED)
            .sorted(Comparator.comparingInt(ActivityReport::getReportMonth).thenComparing(report -> report.getProject().getId()))
            .map(report -> {
                Project mission = report.getProject();
                String[] route = CommuteService.route(mission);
                return new Row(report.getReportMonth(), mission.getId(), mission.getClient() == null ? null : mission.getClient().getCompanyName(),
                    mission.getRole(), BigDecimal.valueOf(ActivityDay.daysOf(report.getDays(), ActivityDayType.ONSITE)), route[0], route[1]);
            }).toList(), car(freelanceId)));
        Map<Long, Optional<Integer>> metres = new HashMap<>();
        String[] headers = french ? FRENCH_HEADERS : ENGLISH_HEADERS;
        StringBuilder csv = new StringBuilder(CsvText.row(SEPARATOR, headers)).append("\r\n");
        BigDecimal total = BigDecimal.ZERO;
        // Per client, by name: its days on site and its kilometres (when some trip is known).
        Map<String, BigDecimal[]> byClient = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Row row : read.rows()) {
            BigDecimal days = row.days();
            Optional<BigDecimal> roundTrip = metres.computeIfAbsent(row.missionId(), id -> commutes.drivingMeters(row.origin(), row.destination()))
                .map(oneWay -> BigDecimal.valueOf(2L * oneWay).divide(METRES_PER_KM, 1, RoundingMode.HALF_UP));
            BigDecimal kilometres = roundTrip.map(trip -> trip.multiply(days).setScale(1, RoundingMode.HALF_UP)).orElse(null);
            total = kilometres == null ? total : total.add(kilometres);
            String client = row.client();
            if (client != null && !client.isBlank() && kilometres != null) {
                BigDecimal[] sums = byClient.computeIfAbsent(client.strip(), name -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                sums[0] = sums[0].add(days);
                sums[1] = sums[1].add(kilometres);
            }
            csv.append(CsvText.row(SEPARATOR, String.format("%d-%02d", year, row.month()), CsvText.text(client), CsvText.text(row.role()),
                number(days, french), roundTrip.map(trip -> number(trip, french)).orElse(""),
                kilometres == null ? "" : number(kilometres, french))).append("\r\n");
        }
        byClient.forEach((client, sums) -> csv.append(CsvText.row(SEPARATOR, "Total", CsvText.text(client), "", number(sums[0], french), "",
            number(sums[1].setScale(1, RoundingMode.HALF_UP), french))).append("\r\n"));
        csv.append(CsvText.row(SEPARATOR, "Total", "", "", "", "", number(total.setScale(1, RoundingMode.HALF_UP), french))).append("\r\n");
        // With the car's horsepower given, the amount the kilometre scale gives for the year's distance.
        BigDecimal driven = total;
        read.car().ifPresent(car -> {
            VehicleType type = car.getVehicleType() == null ? VehicleType.CAR : car.getVehicleType();
            BigDecimal amount = KilometreScale.amount(type, car.getVehicleHorsepower(), driven, Boolean.TRUE.equals(car.getVehicleElectric()));
            String label = (french ? "Barème kilométrique " : "Kilometre scale ") + vehicle(type, car.getVehicleHorsepower(), french) +
                (Boolean.TRUE.equals(car.getVehicleElectric()) ? (french ? ", électrique (+20 %)" : ", electric (+20%)") : "") + " (€)";
            csv.append(CsvText.row(SEPARATOR, label, "", "", "", "", number(amount, french))).append("\r\n");
        });
        return csv.toString();
    }

    private Optional<User> car(Long freelanceId) {
        if (freelances == null || users == null) {
            return Optional.empty();
        }
        return freelances.findById(freelanceId).map(Freelance::getEmail).flatMap(users::findByEmail)
            .filter(ExpenseService::hasVehicle);
    }

    /** The vehicle as the scale names it: a car's horsepower, a motorcycle's band, a moped. */
    static String vehicle(VehicleType type, Integer horsepower, boolean french) {
        return switch (type) {
            case CAR -> horsepower(KilometreScale.horsepower(type, horsepower), french);
            case MOTORCYCLE -> {
                int band = KilometreScale.horsepower(type, horsepower);
                String power = switch (band) {
                    case 2 -> french ? "1 ou 2 CV" : "1 or 2 CV";
                    case 5 -> french ? "3 à 5 CV" : "3 to 5 CV";
                    default -> french ? "plus de 5 CV" : "more than 5 CV";
                };
                yield (french ? "moto " : "motorcycle ") + power;
            }
            case MOPED -> french ? "cyclomoteur" : "moped";
        };
    }

    private static String horsepower(int horsepower, boolean french) {
        if (horsepower <= KilometreScale.MIN_HORSEPOWER) {
            return french ? "3 CV et moins" : "3 CV or less";
        }
        return horsepower >= KilometreScale.MAX_HORSEPOWER ? (french ? "7 CV et plus" : "7 CV or more") : horsepower + " CV";
    }

    private static String number(BigDecimal value, boolean french) {
        BigDecimal stripped = value.stripTrailingZeros();
        String plain = (stripped.scale() < 0 ? stripped.setScale(0, RoundingMode.UNNECESSARY) : stripped).toPlainString();
        return french ? plain.replace('.', ',') : plain;
    }
}
