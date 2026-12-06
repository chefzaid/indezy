package dev.swirlit.indezy.tax;

import dev.swirlit.indezy.model.enums.VehicleType;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The tax administration's kilometre scale (barème kilométrique, BOI-BAREME-000001; see
 * docs/features.md#professional-kilometres): for a car and the year's professional distance d, a rate per kilometre up
 * to 5 000 km, a rate plus a fixed amount from 5 001 to 20 000 km, a rate beyond; for a motorcycle (1 or 2 CV, 3 to 5,
 * more than 5) or a moped, the same up to 3 000 km, from 3 001 to 6 000 and beyond; 20 % more for an electric vehicle.
 * The scale of the 2022 incomes, still the one impots.gouv.fr's simulator applies (checked 2026-11-24), unchanged for
 * the 2025 incomes (service-public.gouv.fr, 9 April 2026). The expenses' mileage allowances are priced with it too.
 */
public final class KilometreScale {

    /** The lowest and highest fiscal horsepower of the scale: 3 CV and less, 7 CV and more. */
    public static final int MIN_HORSEPOWER = 3;
    public static final int MAX_HORSEPOWER = 7;

    private static final BigDecimal FIRST_BAND = BigDecimal.valueOf(5_000);
    private static final BigDecimal SECOND_BAND = BigDecimal.valueOf(20_000);
    private static final BigDecimal TWO_WHEELS_FIRST_BAND = BigDecimal.valueOf(3_000);
    private static final BigDecimal TWO_WHEELS_SECOND_BAND = BigDecimal.valueOf(6_000);
    private static final BigDecimal ELECTRIC = new BigDecimal("1.20");

    /** Per horsepower, from 3 CV: the rate up to 5 000 km, the rate and the fixed amount up to 20 000 km, the rate beyond. */
    private static final String[][] RATES = {
        {"0.529", "0.316", "1065", "0.370"},
        {"0.606", "0.340", "1330", "0.407"},
        {"0.636", "0.357", "1395", "0.427"},
        {"0.665", "0.374", "1457", "0.447"},
        {"0.697", "0.394", "1515", "0.470"},
    };

    /** Per motorcycle band, 1 or 2 CV, 3 to 5, more than 5: the rate up to 3 000 km, the rate and the fixed amount up to 6 000, the rate beyond. */
    private static final String[][] MOTORCYCLE_RATES = {
        {"0.395", "0.099", "891", "0.248"},
        {"0.468", "0.082", "1158", "0.275"},
        {"0.606", "0.079", "1583", "0.343"},
    };
    private static final String[] MOPED_RATES = {"0.315", "0.079", "711", "0.198"};

    private KilometreScale() {
    }

    /** The amount, in euros to the cent, for {@code kilometres} driven in the year with a car of {@code horsepower} CV. */
    public static BigDecimal amount(int horsepower, BigDecimal kilometres, boolean electric) {
        return amount(VehicleType.CAR, horsepower, kilometres, electric);
    }

    /**
     * The amount, in euros to the cent, for {@code kilometres} driven in the year with a vehicle of that type: a car
     * (no type) or a motorcycle by its horsepower, which a moped needs not.
     */
    public static BigDecimal amount(VehicleType type, Integer horsepower, BigDecimal kilometres, boolean electric) {
        BigDecimal amount = switch (type == null ? VehicleType.CAR : type) {
            case CAR -> banded(RATES[horsepower(VehicleType.CAR, horsepower) - MIN_HORSEPOWER], FIRST_BAND, SECOND_BAND, kilometres);
            case MOTORCYCLE -> banded(MOTORCYCLE_RATES[motorcycleBand(horsepower)], TWO_WHEELS_FIRST_BAND, TWO_WHEELS_SECOND_BAND, kilometres);
            case MOPED -> banded(MOPED_RATES, TWO_WHEELS_FIRST_BAND, TWO_WHEELS_SECOND_BAND, kilometres);
        };
        return (electric ? amount.multiply(ELECTRIC) : amount).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * The horsepower the scale reads for a vehicle: a car's from 3 to 7, a motorcycle's band as 2 (1 or 2 CV), 5 (3 to 5)
     * or 6 (more than 5), none for a moped.
     */
    public static Integer horsepower(VehicleType type, Integer horsepower) {
        return switch (type == null ? VehicleType.CAR : type) {
            case CAR -> Math.max(MIN_HORSEPOWER, Math.min(MAX_HORSEPOWER, horsepower == null ? MIN_HORSEPOWER : horsepower));
            case MOTORCYCLE -> new int[] {2, 5, 6}[motorcycleBand(horsepower)];
            case MOPED -> null;
        };
    }

    private static int motorcycleBand(Integer horsepower) {
        int value = horsepower == null ? 1 : horsepower;
        if (value <= 2) {
            return 0;
        }
        return value <= 5 ? 1 : 2;
    }

    private static BigDecimal banded(String[] rates, BigDecimal first, BigDecimal second, BigDecimal kilometres) {
        if (kilometres.compareTo(first) <= 0) {
            return kilometres.multiply(new BigDecimal(rates[0]));
        }
        if (kilometres.compareTo(second) <= 0) {
            return kilometres.multiply(new BigDecimal(rates[1])).add(new BigDecimal(rates[2]));
        }
        return kilometres.multiply(new BigDecimal(rates[3]));
    }
}
