package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ContactInteraction;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ContactInteractionRepository extends JpaRepository<ContactInteraction, Long> {

    /** A contact and the day of its latest exchange. */
    interface LastInteraction {
        Long getContactId();

        LocalDate getLastOn();
    }

    @EntityGraph(attributePaths = {"contact", "project"})
    List<ContactInteraction> findByContactIdOrderByOccurredOnDescIdDesc(Long contactId);

    @EntityGraph(attributePaths = {"contact", "project"})
    List<ContactInteraction> findByContactIdInOrderByOccurredOnDescIdDesc(Collection<Long> contactIds);

    /** Each contact's exchanges, the latest first, read in one query per 1,000 contacts rather than one per contact. */
    default java.util.Map<Long, List<ContactInteraction>> exchangesOf(Collection<Long> contactIds) {
        java.util.Map<Long, List<ContactInteraction>> byContact = new java.util.HashMap<>();
        List<Long> ids = contactIds.stream().distinct().toList();
        for (int start = 0; start < ids.size(); start += 1_000) {
            findByContactIdInOrderByOccurredOnDescIdDesc(ids.subList(start, Math.min(ids.size(), start + 1_000)))
                .forEach(exchange -> byContact.computeIfAbsent(exchange.getContact().getId(), key -> new java.util.ArrayList<>()).add(exchange));
        }
        return byContact;
    }

    @EntityGraph(attributePaths = {"contact", "contact.client", "project"})
    List<ContactInteraction> findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(Long freelanceId);

    /** All interactions of a workspace in a date window (used by the activity heatmap). */
    @EntityGraph(attributePaths = {"project", "project.client"})
    List<ContactInteraction> findByContactFreelanceIdAndOccurredOnBetween(Long freelanceId, java.time.LocalDate from, java.time.LocalDate to);

    Optional<ContactInteraction> findByIdAndContactId(Long id, Long contactId);

    @EntityGraph(attributePaths = {"contact", "project"})
    List<ContactInteraction> findByProjectIdOrderByOccurredOnDescIdDesc(Long projectId);

    /** The exchanges with {@code contactIds} recorded after {@code since}. */
    @EntityGraph(attributePaths = "contact")
    List<ContactInteraction> findByContactIdInAndCreatedAtAfter(Collection<Long> contactIds, java.time.LocalDateTime since);

    /** The emails these campaigns sent. */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"contact", "contact.client"})
    List<ContactInteraction> findByCampaignIdIn(java.util.Collection<Long> campaignIds);

    /** The workspace's emails that carried a CV profile, since the day given. */
    @EntityGraph(attributePaths = {"contact", "contact.client"})
    List<ContactInteraction> findByContactFreelanceIdAndCvProfileIdNotNullAndOccurredOnGreaterThanEqual(Long freelanceId, java.time.LocalDate since);

    /** The workspace's emails that carried an opportunity's CV version, since the day given. */
    @EntityGraph(attributePaths = {"contact", "contact.client"})
    List<ContactInteraction> findByContactFreelanceIdAndCvVersionIdNotNullAndOccurredOnGreaterThanEqual(Long freelanceId, java.time.LocalDate since);

    /** The exchanges about the opportunity are about none: run before deleting it. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ContactInteraction i SET i.project = null WHERE i.project.id = :projectId")
    int clearProject(@Param("projectId") Long projectId);

    /** Unlinks a CV version from historical interactions before deleting the version. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ContactInteraction i SET i.cvVersionId = null WHERE i.cvVersionId = :cvVersionId")
    int clearCvVersion(@Param("cvVersionId") Long cvVersionId);

    /** Unlinks all CV versions belonging to a project before deleting the project. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ContactInteraction i SET i.cvVersionId = null WHERE i.cvVersionId IN (SELECT v.id FROM CvVersion v WHERE v.projectId = :projectId)")
    int clearCvVersionsOfProject(@Param("projectId") Long projectId);

    long countByContactId(Long contactId);

    /** The emails Indezy sent for workspace {@code freelanceId} since {@code since}. */
    long countByContactFreelanceIdAndEmailSentAtAfter(Long freelanceId, Instant since);

    @EntityGraph(attributePaths = {"contact", "contact.freelance", "project"})
    Optional<ContactInteraction> findByEmailToken(String emailToken);

    /** Counts an opening of a tracked email in the database itself, the first one's time kept. */
    @Modifying
    @Query("UPDATE ContactInteraction i SET i.emailOpens = COALESCE(i.emailOpens, 0) + 1, i.emailOpenedAt = COALESCE(i.emailOpenedAt, :now) " +
        "WHERE i.id = :id")
    int emailOpened(@Param("id") Long id, @Param("now") Instant now);

    @EntityGraph(attributePaths = {"contact", "contact.freelance", "project"})
    Optional<ContactInteraction> findByObjectionToken(String objectionToken);

    @EntityGraph(attributePaths = {"contact", "contact.freelance", "project"})
    Optional<ContactInteraction> findByReplyToken(String replyToken);

    boolean existsByInboundEmailId(String inboundEmailId);

    /** Whether an email went out carrying the CV profile. */
    boolean existsByCvProfileId(Long cvProfileId);

    long countByContactFreelanceIdAndOccurredOnBetween(Long freelanceId, LocalDate from, LocalDate to);

    @Query("SELECT i.contact.id AS contactId, MAX(i.occurredOn) AS lastOn FROM ContactInteraction i " +
        "WHERE i.contact.id IN :contactIds GROUP BY i.contact.id")
    List<LastInteraction> findLastByContactIds(@Param("contactIds") Collection<Long> contactIds);

    @Query("SELECT i.contact.id AS contactId, MAX(i.occurredOn) AS lastOn FROM ContactInteraction i " +
        "WHERE i.contact.freelance.id = :freelanceId GROUP BY i.contact.id")
    List<LastInteraction> findLastByFreelanceId(@Param("freelanceId") Long freelanceId);
}
