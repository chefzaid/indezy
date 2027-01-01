package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Saved freelance financial / legal-status simulation scenario owned by a workspace. */
@Entity
@Table(name = "simulation_scenarios", indexes = {
    @Index(name = "idx_simulation_scenarios_freelance", columnList = "freelance_id"),
    @Index(name = "idx_simulation_scenarios_freelance_fav_updated", columnList = "freelance_id, is_favorite, updated_at")
})
@Getter
@Setter
public class SimulationScenario extends BaseEntity {

    public static final int NAME_MAX = 120;
    public static final int DESCRIPTION_MAX = 500;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "name", nullable = false, length = NAME_MAX)
    private String name;

    @Column(name = "description", length = DESCRIPTION_MAX)
    private String description;

    @Column(name = "tax_year", nullable = false)
    private int taxYear = 2026;

    @Column(name = "is_favorite", nullable = false)
    private boolean favorite;

    @Column(name = "input_json", nullable = false, columnDefinition = "TEXT")
    private String inputJson;
}
