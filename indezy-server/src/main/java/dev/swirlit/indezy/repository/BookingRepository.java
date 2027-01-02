package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Booking;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    /** The workspace's calls ending after the given time, cancelled ones included, the soonest first. */
    List<Booking> findByFreelanceIdAndEndsAtAfterOrderByStartsAtAsc(Long freelanceId, Instant after);

    /** Every call of the workspace, for the account data export. */
    List<Booking> findByFreelanceIdOrderByStartsAtAsc(Long freelanceId);

    /** Every call linked to a contact, for GDPR data export. */
    List<Booking> findByContactIdOrderByStartsAtAsc(Long contactId);

    /** Unconverted/unlinked calls matching a contact's email in the same workspace, for GDPR data export. */
    List<Booking> findByFreelanceIdAndEmailIgnoreCaseOrderByStartsAtAsc(Long freelanceId, String email);

    /** Unconverted/unlinked calls matching a contact's full name in the same workspace, for GDPR data export. */
    List<Booking> findByFreelanceIdAndNameIgnoreCaseOrderByStartsAtAsc(Long freelanceId, String name);

    Optional<Booking> findByIdAndFreelanceId(Long id, Long freelanceId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = :id AND b.freelanceId = :freelanceId")
    Optional<Booking> lockByIdAndFreelanceId(@Param("id") Long id, @Param("freelanceId") Long freelanceId);

    Optional<Booking> findByCancelToken(String cancelToken);

    long countByFreelanceIdAndCreatedAtAfter(Long freelanceId, LocalDateTime after);

    /** Detaches deleted contacts from bookings so no dangling contact_id remains. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.contactId = NULL WHERE b.contactId IN :contactIds")
    int clearContact(@Param("contactIds") Collection<Long> contactIds);

    /** Detaches a deleted project from bookings so no dangling project_id remains. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.projectId = NULL WHERE b.projectId = :projectId")
    int clearProject(@Param("projectId") Long projectId);

    /** Anonymizes personal fields and revokes public cancel tokens on bookings linked to dormant/erased contacts. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.name = :placeholder, b.email = '', b.phone = NULL, b.company = NULL, b.message = NULL, " +
        "b.cancelToken = NULL, b.contactId = NULL WHERE b.contactId IN :contactIds")
    int anonymizeContacts(@Param("contactIds") Collection<Long> contactIds, @Param("placeholder") String placeholder);

    /** Anonymizes personal fields and revokes public cancel tokens on unlinked bookings matching erased/dormant emails. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.name = :placeholder, b.email = '', b.phone = NULL, b.company = NULL, b.message = NULL, " +
        "b.cancelToken = NULL, b.contactId = NULL WHERE b.freelanceId = :freelanceId AND LOWER(b.email) IN :emails")
    int anonymizeByEmails(@Param("freelanceId") Long freelanceId, @Param("emails") Collection<String> emails,
                          @Param("placeholder") String placeholder);

    /** Anonymizes personal fields and revokes public cancel tokens on unlinked bookings matching erased/dormant names. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.name = :placeholder, b.email = '', b.phone = NULL, b.company = NULL, b.message = NULL, " +
        "b.cancelToken = NULL, b.contactId = NULL WHERE b.freelanceId = :freelanceId AND LOWER(b.name) IN :names")
    int anonymizeByNames(@Param("freelanceId") Long freelanceId, @Param("names") Collection<String> names,
                         @Param("placeholder") String placeholder);

    /** The calls booked since the given time whose email is still to send, the oldest first. */
    @Query("SELECT b.id FROM Booking b WHERE b.noticeSentAt IS NULL AND b.cancelledAt IS NULL AND b.createdAt > :since ORDER BY b.id")
    List<Long> findIdsAwaitingNotice(@Param("since") LocalDateTime since);

    /** Claims the call's email for sending: 1 when this caller claimed it, 0 when another replica already did. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.noticeSentAt = :now WHERE b.id = :id AND b.noticeSentAt IS NULL")
    int claimNotice(@Param("id") Long id, @Param("now") Instant now);

    /** Gives a claimed email back, to send again later. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.noticeSentAt = NULL WHERE b.id = :id")
    int releaseNotice(@Param("id") Long id);
}
