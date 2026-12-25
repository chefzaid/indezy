package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.DocumentLogo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DocumentLogoRepository extends JpaRepository<DocumentLogo, Long> {

    Optional<DocumentLogo> findByIdAndFreelanceId(Long id, Long freelanceId);

    /** Lightweight metadata summary without fetching logo image bytes. */
    @Query("SELECT l.id, l.contentType, l.width, l.height, l.createdAt FROM DocumentLogo l WHERE l.freelanceId = :freelanceId ORDER BY l.id ASC")
    List<Object[]> findSummariesByFreelanceId(@Param("freelanceId") Long freelanceId);

    @Query(value = "SELECT COALESCE(SUM(OCTET_LENGTH(content)), 0) FROM document_logos WHERE freelance_id = :freelanceId", nativeQuery = true)
    long sumSizeBytesByFreelanceId(@Param("freelanceId") Long freelanceId);
}
