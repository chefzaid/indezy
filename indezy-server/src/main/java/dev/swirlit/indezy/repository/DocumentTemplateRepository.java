package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.DocumentTemplate;
import dev.swirlit.indezy.model.enums.DocumentTemplateKind;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DocumentTemplateRepository extends JpaRepository<DocumentTemplate, Long> {

    Optional<DocumentTemplate> findByFreelanceIdAndKind(Long freelanceId, DocumentTemplateKind kind);

    List<DocumentTemplate> findByFreelanceId(Long freelanceId);

    /** Lightweight metadata summary (id, kind, fileName, createdAt) without fetching template BLOBs. */
    @Query("SELECT t.id, t.kind, t.fileName, t.createdAt FROM DocumentTemplate t WHERE t.freelanceId = :freelanceId ORDER BY t.id ASC")
    List<Object[]> findSummariesByFreelanceId(@Param("freelanceId") Long freelanceId);
}
