package dev.swirlit.indezy.repository;

import java.util.Optional;
import dev.swirlit.indezy.model.Contact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ContactRepository extends JpaRepository<Contact, Long> {

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "manager"})
    List<Contact> findByFreelanceId(Long freelanceId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "manager"})
    List<Contact> findByClientId(Long clientId);

    @Query("SELECT c.id FROM Contact c WHERE c.client.id IN :clientIds")
    List<Long> findIdsByClientIdIn(@Param("clientIds") Collection<Long> clientIds);

    List<Contact> findByEmailIgnoreCase(String email);

    @Query("SELECT c FROM Contact c WHERE LOWER(c.email) IN :emails")
    List<Contact> findByLowerEmailIn(@Param("emails") Collection<String> emails);

    /** The workspace's contacts among those ids, with their company read in the same query. */
    @Query("SELECT c FROM Contact c JOIN FETCH c.client WHERE c.id IN :ids AND c.freelance.id = :freelanceId")
    List<Contact> findWithClientByIdInAndFreelanceId(@Param("ids") java.util.Collection<Long> ids, @Param("freelanceId") Long freelanceId);

    /** Loads a single contact with its company fetched in one query to avoid a lazy follow-up query. */
    @Query("SELECT c FROM Contact c LEFT JOIN FETCH c.client WHERE c.id = :id")
    Optional<Contact> findWithClientById(@Param("id") Long id);

    /** Which of these lower-case emails the workspace's contacts have, case aside: {@code Marie@Acme.fr} is {@code marie@acme.fr}. */
    @Query("SELECT DISTINCT LOWER(c.email) FROM Contact c WHERE c.freelance.id = :freelanceId AND LOWER(c.email) IN :emails")
    List<String> findLowerEmailsIn(@Param("freelanceId") Long freelanceId, @Param("emails") Collection<String> emails);

    /** Owner workspace of the contact, used by access checks without loading the entity graph. */
    @Query("SELECT c.freelance.id FROM Contact c WHERE c.id = :id")
    Optional<Long> findOwnerFreelanceIdById(@Param("id") Long id);

    /** Each of {@code ids} with its owner workspace, for an access check of many at once. */
    @Query("SELECT c.id, c.freelance.id FROM Contact c WHERE c.id IN :ids")
    java.util.List<Object[]> findOwnerFreelanceIds(@Param("ids") java.util.Collection<Long> ids);

    /** The people {@code managerIds} managed now report to nobody: run before deleting them. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Contact c SET c.manager = null WHERE c.manager.id IN :managerIds")
    int clearManager(@Param("managerIds") Collection<Long> managerIds);

    /**
     * The workspace's contacts dormant since {@code before}: not anonymized yet, unchanged since, without an exchange
     * since, and whose company has no opportunity changed since.
     */
    @Query("SELECT c.id FROM Contact c WHERE c.freelance.id = :freelanceId AND c.anonymizedAt IS NULL " +
        "AND COALESCE(c.updatedAt, c.createdAt) < :before " +
        "AND NOT EXISTS (SELECT i.id FROM ContactInteraction i WHERE i.contact = c AND i.occurredOn >= :beforeDay) " +
        "AND NOT EXISTS (SELECT p.id FROM Project p WHERE (p.client = c.client OR p.middleman = c.client) " +
        "AND COALESCE(p.updatedAt, p.createdAt) >= :before)")
    List<Long> findDormant(@Param("freelanceId") Long freelanceId, @Param("before") LocalDateTime before,
                           @Param("beforeDay") LocalDate beforeDay);

    @Query("SELECT c.email FROM Contact c WHERE c.id IN :ids AND c.email IS NOT NULL AND TRIM(c.email) <> ''")
    List<String> findNonBlankEmailsByIdIn(@Param("ids") Collection<Long> ids);

    /** Clears what identifies the contacts, keeping them (and their exchanges' dates and channels) for the counts. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Contact c SET c.firstName = :placeholder, c.lastName = NULL, c.jobTitle = NULL, c.email = NULL, c.phone = NULL, " +
        "c.notes = NULL, c.emailBounceReason = NULL, c.emailBouncedAt = NULL, c.emailComplainedAt = NULL, c.anonymizedAt = :now WHERE c.id IN :ids")
    int anonymize(@Param("ids") Collection<Long> ids, @Param("placeholder") String placeholder, @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ContactInteraction i SET i.summary = NULL, i.emailToken = NULL, i.objectionToken = NULL, " +
        "i.replyToken = NULL, i.inboundEmailId = NULL WHERE i.contact.id IN :ids")
    int clearExchangeSummaries(@Param("ids") Collection<Long> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ContactRelation r SET r.note = NULL WHERE r.first.id IN :ids OR r.second.id IN :ids")
    int clearLinkNotes(@Param("ids") Collection<Long> ids);
}
