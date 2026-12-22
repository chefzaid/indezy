package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.DocumentFontFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface DocumentFontFileRepository extends JpaRepository<DocumentFontFile, Long> {

    /** Lightweight metadata summary without fetching font binary data. */
    @Query("SELECT f.id, f.family, f.createdAt FROM DocumentFontFile f WHERE f.freelanceId = :freelanceId ORDER BY f.id ASC")
    List<Object[]> findSummariesByFreelanceId(@Param("freelanceId") Long freelanceId);
}
