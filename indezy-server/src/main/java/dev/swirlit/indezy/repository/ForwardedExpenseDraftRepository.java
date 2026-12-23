package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ForwardedExpenseDraft;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ForwardedExpenseDraftRepository extends JpaRepository<ForwardedExpenseDraft, Long> {

    List<ForwardedExpenseDraft> findByFreelanceIdAndStatusOrderBySpentOnDescIdDesc(
        Long freelanceId, ForwardedExpenseDraft.Status status);

    List<ForwardedExpenseDraft> findByFreelanceIdOrderBySpentOnDescIdDesc(Long freelanceId);

    boolean existsByInboundEmailId(String inboundEmailId);
}
