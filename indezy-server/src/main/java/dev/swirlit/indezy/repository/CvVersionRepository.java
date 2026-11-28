package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CvVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CvVersionRepository extends JpaRepository<CvVersion, Long> {

    List<CvVersion> findByProjectIdOrderByCreatedAtDescIdDesc(Long projectId);

    List<CvVersion> findByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    Optional<CvVersion> findByIdAndProjectId(Long id, Long projectId);

    long countByProjectId(Long projectId);

    void deleteByProjectId(Long projectId);
}
