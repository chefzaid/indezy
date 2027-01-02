package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.VehicleType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A business expense of a workspace: when, what for, how much (VAT included) and its VAT, optionally for a mission. */
@Entity
@Table(name = "expenses", indexes = {
    @Index(name = "idx_expenses_freelance_date", columnList = "freelance_id, spent_on"),
    @Index(name = "idx_expenses_project", columnList = "project_id"),
    @Index(name = "idx_expenses_project_rebillable", columnList = "project_id, rebillable, invoice_id"),
    @Index(name = "idx_expenses_project_rebillable_spent", columnList = "project_id, rebillable, invoice_id, spent_on"),
    @Index(name = "idx_expenses_invoice", columnList = "invoice_id"),
    @Index(name = "idx_expenses_freelance_category_spent", columnList = "freelance_id, category, spent_on"),
    @Index(name = "idx_expenses_freelance_label", columnList = "freelance_id, label"),
    @Index(name = "idx_expenses_freelance_label_notes", columnList = "freelance_id, label, notes")
})
@Getter
@Setter
public class Expense extends BaseEntity {

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "spent_on", nullable = false)
    private LocalDate spentOn;

    /** What it was for, as the expenses were once written; null for those the month and category organize. */
    @Column(name = "label", length = 200)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 20)
    private ExpenseCategory category;

    /** What was paid, VAT included. */
    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    /** The VAT it includes; zero when none. */
    @Column(name = "vat", precision = 12, scale = 2)
    private BigDecimal vat;

    /**
     * The French VAT rate it was charged at, in percent (20, 10, 5.5, 2.1 or 0), from which its VAT is computed; null when
     * its VAT was typed: several rates on one receipt, another country's, or an expense written before the rates.
     */
    @Column(name = "vat_rate", precision = 4, scale = 1)
    private BigDecimal vatRate;

    /** The mission it was spent for, held by id like an invoice's, so deleting the mission keeps the expense. */
    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "project_role", length = 255)
    private String projectRole;

    @Column(name = "notes", length = 500)
    private String notes;

    /** Rebilled to the mission's client on the month's invoice; otherwise an internal cost. Null in a schema before it. */
    @Column(name = "rebillable")
    private Boolean rebillable;

    /** The invoice it was rebilled on; null until the month's invoice is drafted, and again if that draft is deleted. */
    @Column(name = "invoice_id")
    private Long invoiceId;

    /**
     * A mileage allowance's distance, in kilometres, its amount following from the kilometre scale; null for any other
     * expense, and for an allowance whose amount was typed.
     */
    @Column(name = "distance_km")
    private Integer distanceKm;

    /** The vehicle the distance was driven with, from the profile when it was saved; null for a car. */
    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", length = 20)
    private VehicleType vehicleType;

    /** That vehicle's fiscal horsepower as the scale reads it (a car's 3 to 7, a motorcycle's band); null for a moped. */
    @Column(name = "vehicle_horsepower")
    private Integer vehicleHorsepower;

    /** Whether that vehicle is electric, the scale's amount then 20 % more. */
    @Column(name = "vehicle_electric")
    private Boolean vehicleElectric;

    public boolean isVehicleElectric() {
        return Boolean.TRUE.equals(vehicleElectric);
    }

    /** The vehicle driven, a car when none was saved. */
    public VehicleType vehicleTypeOrCar() {
        return vehicleType == null ? VehicleType.CAR : vehicleType;
    }

    public boolean isRebillable() {
        return Boolean.TRUE.equals(rebillable);
    }

    public BigDecimal getVat() {
        return vat == null ? BigDecimal.ZERO.setScale(2) : vat;
    }
}
