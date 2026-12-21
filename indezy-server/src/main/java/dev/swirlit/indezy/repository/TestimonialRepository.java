package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TestimonialRepository extends JpaRepository<Testimonial, Long> {

    List<Testimonial> findByFreelanceIdOrderByIdDesc(Long freelanceId);

    List<Testimonial> findByFreelanceIdAndStatusOrderByReceivedAtDesc(Long freelanceId, TestimonialStatus status);

    List<Testimonial> findByContactIdOrderByIdDesc(Long contactId);

    Optional<Testimonial> findByIdAndFreelanceId(Long id, Long freelanceId);

    Optional<Testimonial> findByTokenHash(String tokenHash);

    long countByFreelanceIdAndStatus(Long freelanceId, TestimonialStatus status);

    /** How many testimonials the workspace asked by email since the given time. */
    long countByFreelanceIdAndRecipientEmailIsNotNullAndCreatedAtAfter(Long freelanceId, LocalDateTime since);

    @Modifying
    @Query("DELETE FROM Testimonial t WHERE t.contactId IN :contactIds")
    int deleteByContactIdIn(@Param("contactIds") Collection<Long> contactIds);

    @Modifying
    @Query("UPDATE Testimonial t SET t.recipientName = :placeholder, t.recipientEmail = NULL, " +
        "t.authorName = NULL, t.authorTitle = NULL WHERE t.contactId IN :contactIds")
    int anonymizeContacts(@Param("contactIds") Collection<Long> contactIds, @Param("placeholder") String placeholder);
}
