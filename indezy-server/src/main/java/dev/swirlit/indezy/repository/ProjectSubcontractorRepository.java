package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProjectSubcontractor;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProjectSubcontractorRepository extends JpaRepository<ProjectSubcontractor, Long> {

    List<ProjectSubcontractor> findByProjectIdOrderByIdAsc(Long projectId);

    List<ProjectSubcontractor> findByFreelanceIdOrderByProjectIdAscIdAsc(Long freelanceId);

    void deleteByProjectId(Long projectId);
}
