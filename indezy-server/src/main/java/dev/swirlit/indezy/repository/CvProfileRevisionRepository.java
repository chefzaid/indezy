package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CvProfileRevision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CvProfileRevisionRepository extends JpaRepository<CvProfileRevision, Long> {

    List<CvProfileRevision> findByProfileIdOrderByCreatedAtDescIdDesc(Long profileId);

    List<CvProfileRevision> findByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    Optional<CvProfileRevision> findByIdAndProfileId(Long id, Long profileId);

    void deleteByProfileId(Long profileId);
}
