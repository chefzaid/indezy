package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ProfileCv;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ProfileCvRepository extends JpaRepository<ProfileCv, Long> {

    Optional<ProfileCv> findByFreelanceId(Long freelanceId);

    @Query("SELECT COALESCE(SUM(c.sizeBytes), 0) FROM ProfileCv c WHERE c.freelanceId = :freelanceId")
    long sumSizeBytesByFreelanceId(@Param("freelanceId") Long freelanceId);
}
