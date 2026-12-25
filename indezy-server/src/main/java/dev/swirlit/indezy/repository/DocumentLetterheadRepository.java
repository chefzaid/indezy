package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.DocumentLetterhead;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DocumentLetterheadRepository extends JpaRepository<DocumentLetterhead, Long> {

    Optional<DocumentLetterhead> findByIdAndFreelanceId(Long id, Long freelanceId);

    /** Lightweight metadata summary without fetching letterhead PDF bytes. */
    @Query("SELECT h.id, h.fileName, h.pages, h.createdAt FROM DocumentLetterhead h WHERE h.freelanceId = :freelanceId ORDER BY h.id ASC")
    List<Object[]> findSummariesByFreelanceId(@Param("freelanceId") Long freelanceId);

    @Query(value = "SELECT COALESCE(SUM(OCTET_LENGTH(content)), 0) FROM document_letterheads WHERE freelance_id = :freelanceId", nativeQuery = true)
    long sumSizeBytesByFreelanceId(@Param("freelanceId") Long freelanceId);
}
