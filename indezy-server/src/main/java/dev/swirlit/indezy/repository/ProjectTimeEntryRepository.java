package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProjectTimeEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProjectTimeEntryRepository extends JpaRepository<ProjectTimeEntry, Long> {

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "project")
    List<ProjectTimeEntry> findByProjectIdOrderByWorkedOnDescIdDesc(Long projectId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "project")
    List<ProjectTimeEntry> findByFreelanceIdOrderByWorkedOnDescIdDesc(Long freelanceId);

    void deleteByProjectId(Long projectId);
}
