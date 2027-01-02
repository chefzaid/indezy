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

    List<Testimonial> findByFreelanceIdAndRecipientEmailIgnoreCaseOrderByIdDesc(Long freelanceId, String recipientEmail);

    @Query("SELECT t FROM Testimonial t WHERE t.freelanceId = :freelanceId " +
        "AND (LOWER(t.recipientName) IN :names OR LOWER(t.authorName) IN :names) ORDER BY t.id DESC")
    List<Testimonial> findByFreelanceIdAndNameLowerIn(@Param("freelanceId") Long freelanceId,
                                                      @Param("names") Collection<String> names);

    Optional<Testimonial> findByIdAndFreelanceId(Long id, Long freelanceId);

    Optional<Testimonial> findByTokenHash(String tokenHash);

    long countByFreelanceIdAndStatus(Long freelanceId, TestimonialStatus status);

    /** How many testimonials the workspace asked by email since the given time. */
    long countByFreelanceIdAndRecipientEmailIsNotNullAndCreatedAtAfter(Long freelanceId, LocalDateTime since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Testimonial t WHERE t.contactId IN :contactIds")
    int deleteByContactIdIn(@Param("contactIds") Collection<Long> contactIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Testimonial t WHERE t.freelanceId = :freelanceId AND LOWER(t.recipientEmail) IN :emails")
    int deleteByFreelanceIdAndEmails(@Param("freelanceId") Long freelanceId, @Param("emails") Collection<String> emails);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Testimonial t WHERE t.freelanceId = :freelanceId " +
        "AND (LOWER(t.recipientName) IN :names OR LOWER(t.authorName) IN :names)")
    int deleteByFreelanceIdAndNames(@Param("freelanceId") Long freelanceId, @Param("names") Collection<String> names);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Testimonial t SET t.recipientName = :placeholder, t.recipientEmail = NULL, " +
        "t.authorName = NULL, t.authorTitle = NULL, t.text = NULL, t.tokenHash = NULL, t.contactId = NULL, " +
        "t.status = dev.swirlit.indezy.model.enums.TestimonialStatus.HIDDEN WHERE t.contactId IN :contactIds")
    int anonymizeContacts(@Param("contactIds") Collection<Long> contactIds, @Param("placeholder") String placeholder);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Testimonial t SET t.recipientName = :placeholder, t.recipientEmail = NULL, " +
        "t.authorName = NULL, t.authorTitle = NULL, t.text = NULL, t.tokenHash = NULL, t.contactId = NULL, " +
        "t.status = dev.swirlit.indezy.model.enums.TestimonialStatus.HIDDEN " +
        "WHERE t.freelanceId = :freelanceId AND LOWER(t.recipientEmail) IN :emails")
    int anonymizeByEmails(@Param("freelanceId") Long freelanceId, @Param("emails") Collection<String> emails,
                          @Param("placeholder") String placeholder);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Testimonial t SET t.recipientName = :placeholder, t.recipientEmail = NULL, " +
        "t.authorName = NULL, t.authorTitle = NULL, t.text = NULL, t.tokenHash = NULL, t.contactId = NULL, " +
        "t.status = dev.swirlit.indezy.model.enums.TestimonialStatus.HIDDEN " +
        "WHERE t.freelanceId = :freelanceId AND (LOWER(t.recipientName) IN :names OR LOWER(t.authorName) IN :names)")
    int anonymizeByNames(@Param("freelanceId") Long freelanceId, @Param("names") Collection<String> names,
                         @Param("placeholder") String placeholder);
}
