package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ForwardedExpenseDraft;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ForwardedExpenseDraftRepository extends JpaRepository<ForwardedExpenseDraft, Long> {

    List<ForwardedExpenseDraft> findByFreelanceIdAndStatusOrderBySpentOnDescIdDesc(
        Long freelanceId, ForwardedExpenseDraft.Status status);

    List<ForwardedExpenseDraft> findByFreelanceIdOrderBySpentOnDescIdDesc(Long freelanceId);

    List<ForwardedExpenseDraft> findByFreelanceIdAndSenderEmailIgnoreCaseOrderByIdDesc(Long freelanceId, String senderEmail);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ForwardedExpenseDraft d SET d.senderEmail = NULL, d.subject = NULL " +
        "WHERE d.freelanceId = :freelanceId AND LOWER(d.senderEmail) IN :emails")
    int clearSenderByEmails(@Param("freelanceId") Long freelanceId, @Param("emails") Collection<String> emails);

    boolean existsByInboundEmailId(String inboundEmailId);
}
