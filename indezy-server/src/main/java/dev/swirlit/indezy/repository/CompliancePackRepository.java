package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CompliancePack;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CompliancePackRepository extends JpaRepository<CompliancePack, Long> {

    List<CompliancePack> findByFreelanceIdOrderByCreatedAtDesc(Long freelanceId);

    Optional<CompliancePack> findByIdAndFreelanceId(Long id, Long freelanceId);

    Optional<CompliancePack> findByTokenHash(String tokenHash);

    @Query("SELECT p FROM CompliancePack p WHERE p.freelanceId = :freelanceId AND LOWER(p.recipient) IN :recipients ORDER BY p.createdAt DESC")
    List<CompliancePack> findByFreelanceIdAndRecipientLowerIn(@Param("freelanceId") Long freelanceId,
                                                              @Param("recipients") Collection<String> recipients);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE CompliancePack p SET p.recipient = :placeholder WHERE p.freelanceId = :freelanceId AND LOWER(p.recipient) IN :recipients")
    int anonymizeRecipients(@Param("freelanceId") Long freelanceId,
                            @Param("recipients") Collection<String> recipients,
                            @Param("placeholder") String placeholder);

    /** The packs that share a document, to forget it once deleted. */
    @Query("SELECT p FROM CompliancePack p WHERE :documentId MEMBER OF p.documentIds")
    List<CompliancePack> findSharing(@Param("documentId") Long documentId);

    /** Counts an opening in the database itself, so that two at once both count and neither fails on the row's version. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE CompliancePack p SET p.openCount = p.openCount + 1, p.lastOpenedAt = :now WHERE p.id = :id")
    int opened(@Param("id") Long id, @Param("now") Instant now);
}
