package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Quote;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface QuoteRepository extends JpaRepository<Quote, Long> {

    List<Quote> findByFreelanceIdOrderByCreatedAtDesc(Long freelanceId);

    /** The workspace's latest quote, read alone (a preview draws it, not the whole list). */
    Optional<Quote> findFirstByFreelanceIdOrderByCreatedAtDescIdDesc(Long freelanceId);

    Optional<Quote> findByIdAndFreelanceId(Long id, Long freelanceId);

    boolean existsByClientId(Long clientId);

    boolean existsByProjectId(Long projectId);
}
