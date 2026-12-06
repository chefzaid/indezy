package dev.swirlit.indezy.tax;

import dev.swirlit.indezy.model.enums.VehicleType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class KilometreScaleTest {

    @Test
    void appliesTheBandOfTheYearsDistanceAndTwentyPercentMoreForAnElectricCar() {
        // 4 000 km in a 5 CV: d x 0,636.
        assertThat(KilometreScale.amount(5, new BigDecimal("4000"), false)).isEqualByComparingTo("2544.00");
        // 12 000 km in a 4 CV: (d x 0,340) + 1 330.
        assertThat(KilometreScale.amount(4, new BigDecimal("12000"), false)).isEqualByComparingTo("5410.00");
        // 25 000 km in a 7 CV or more: d x 0,470.
        assertThat(KilometreScale.amount(9, new BigDecimal("25000"), false)).isEqualByComparingTo("11750.00");
        // 3 CV or less, electric: 1 000 x 0,529 x 1,2.
        assertThat(KilometreScale.amount(2, new BigDecimal("1000"), true)).isEqualByComparingTo("634.80");
        // Either side of 5 000 km in a 6 CV.
        assertThat(KilometreScale.amount(6, new BigDecimal("5000"), false)).isEqualByComparingTo("3325.00");
        assertThat(KilometreScale.amount(6, new BigDecimal("5001"), false)).isEqualByComparingTo("3327.37");
    }

    @Test
    void appliesTheTwoWheelersScalesByThreeAndSixThousandKilometres() {
        // A motorcycle of 1 or 2 CV: d x 0,395 up to 3 000 km, then (d x 0,099) + 891.
        assertThat(KilometreScale.amount(VehicleType.MOTORCYCLE, 1, new BigDecimal("3000"), false)).isEqualByComparingTo("1185.00");
        assertThat(KilometreScale.amount(VehicleType.MOTORCYCLE, 2, new BigDecimal("3001"), false)).isEqualByComparingTo("1188.10");
        // 3 to 5 CV, 5 000 km: (d x 0,082) + 1 158.
        assertThat(KilometreScale.amount(VehicleType.MOTORCYCLE, 4, new BigDecimal("5000"), false)).isEqualByComparingTo("1568.00");
        // More than 5 CV, 7 000 km: d x 0,343.
        assertThat(KilometreScale.amount(VehicleType.MOTORCYCLE, 6, new BigDecimal("7000"), false)).isEqualByComparingTo("2401.00");
        // A moped, its horsepower not read: (d x 0,079) + 711 at 6 000 km; electric, 20 % more.
        assertThat(KilometreScale.amount(VehicleType.MOPED, null, new BigDecimal("6000"), false)).isEqualByComparingTo("1185.00");
        assertThat(KilometreScale.amount(VehicleType.MOPED, 9, new BigDecimal("100"), true)).isEqualByComparingTo("37.80");
        // No type is a car.
        assertThat(KilometreScale.amount(null, 5, new BigDecimal("4000"), false)).isEqualByComparingTo("2544.00");
    }

    @Test
    void readsAVehiclesHorsepowerAsItsScaleDoes() {
        assertThat(KilometreScale.horsepower(VehicleType.CAR, 9)).isEqualTo(7);
        assertThat(KilometreScale.horsepower(null, 2)).isEqualTo(3);
        assertThat(KilometreScale.horsepower(VehicleType.MOTORCYCLE, 1)).isEqualTo(2);
        assertThat(KilometreScale.horsepower(VehicleType.MOTORCYCLE, 3)).isEqualTo(5);
        assertThat(KilometreScale.horsepower(VehicleType.MOTORCYCLE, 7)).isEqualTo(6);
        assertThat(KilometreScale.horsepower(VehicleType.MOPED, 4)).isNull();
    }
}
