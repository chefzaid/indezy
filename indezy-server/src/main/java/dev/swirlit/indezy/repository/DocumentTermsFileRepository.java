package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.DocumentTermsFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DocumentTermsFileRepository extends JpaRepository<DocumentTermsFile, Long> {

    Optional<DocumentTermsFile> findByIdAndFreelanceId(Long id, Long freelanceId);

    /** Lightweight metadata summary without fetching terms PDF bytes. */
    @Query("SELECT t.id, t.fileName, t.pages, t.createdAt FROM DocumentTermsFile t WHERE t.freelanceId = :freelanceId ORDER BY t.id ASC")
    List<Object[]> findSummariesByFreelanceId(@Param("freelanceId") Long freelanceId);
}
