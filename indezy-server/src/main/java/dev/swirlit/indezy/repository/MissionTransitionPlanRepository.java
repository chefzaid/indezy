package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.MissionTransitionPlan;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MissionTransitionPlanRepository extends JpaRepository<MissionTransitionPlan, Long> {

    Optional<MissionTransitionPlan> findByProjectId(Long projectId);

    @EntityGraph(attributePaths = "project")
    List<MissionTransitionPlan> findByFreelanceIdOrderByIdDesc(Long freelanceId);

    void deleteByProjectId(Long projectId);
}
