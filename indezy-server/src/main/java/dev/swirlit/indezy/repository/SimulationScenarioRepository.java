package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.SimulationScenario;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SimulationScenarioRepository extends JpaRepository<SimulationScenario, Long> {

    List<SimulationScenario> findByFreelanceIdOrderByFavoriteDescUpdatedAtDescIdDesc(Long freelanceId);

    Optional<SimulationScenario> findByIdAndFreelanceId(Long id, Long freelanceId);
}
