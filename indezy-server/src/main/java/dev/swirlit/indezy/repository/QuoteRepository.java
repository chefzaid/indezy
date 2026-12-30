package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Quote;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface QuoteRepository extends JpaRepository<Quote, Long> {

    List<Quote> findByFreelanceIdOrderByCreatedAtDesc(Long freelanceId);

    /** The workspace's latest quote, read alone (a preview draws it, not the whole list). */
    Optional<Quote> findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    Optional<Quote> findByIdAndFreelanceId(Long id, Long freelanceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from Quote q where q.id = :id and q.freelanceId = :freelanceId")
    Optional<Quote> findByIdAndFreelanceIdForUpdate(@Param("id") Long id, @Param("freelanceId") Long freelanceId);

    boolean existsByClientId(Long clientId);

    @Query("SELECT DISTINCT q.clientId FROM Quote q WHERE q.clientId IN :clientIds")
    List<Long> findClientIdsWithQuotes(@Param("clientIds") java.util.Collection<Long> clientIds);

    boolean existsByProjectId(Long projectId);

    boolean existsByTermsFileId(Long termsFileId);

    boolean existsBySellerLogoId(Long logoId);

    boolean existsBySellerLetterheadId(Long letterheadId);

    boolean existsBySellerFontFileId(Long fontFileId);
}
