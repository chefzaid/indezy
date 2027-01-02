package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ScheduledContactEmail;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ScheduledContactEmailRepository extends JpaRepository<ScheduledContactEmail, Long> {

    /** The workspace's emails waiting to go, the soonest first. */
    @Query("select e from ScheduledContactEmail e join fetch e.contact c left join fetch c.client where e.freelanceId = :freelanceId order by e.sendAt asc, e.id asc")
    List<ScheduledContactEmail> findWaiting(@Param("freelanceId") Long freelanceId);

    long countByFreelanceId(Long freelanceId);

    long countByFreelanceIdAndFailedAtIsNull(Long freelanceId);

    /** The emails of these campaigns still waiting to go. */
    @EntityGraph(attributePaths = {"contact", "contact.client"})
    List<ScheduledContactEmail> findByCampaignIdIn(java.util.Collection<Long> campaignIds);

    /** Batch-loads claimed due scheduled emails with their contact initialized in one query. */
    @EntityGraph(attributePaths = "contact")
    List<ScheduledContactEmail> findWithContactByIdIn(java.util.Collection<Long> ids);

    Optional<ScheduledContactEmail> findByIdAndFreelanceId(Long id, Long freelanceId);

    /** The ids of the emails whose time came, not failed, and not taken yet (or taken by a replica that stopped long ago). */
    @Query("select e.id from ScheduledContactEmail e where e.failedAt is null and e.sendAt <= :now and (e.claimedAt is null or e.claimedAt < :stale) order by e.sendAt asc")
    List<Long> findDue(@Param("now") Instant now, @Param("stale") Instant stale, Pageable page);

    /** Takes an email to send; 1 for the replica that gets it, 0 for the others. */
    @Modifying(flushAutomatically = true)
    @Query("update ScheduledContactEmail e set e.claimedAt = :now where e.id = :id and e.failedAt is null and (e.claimedAt is null or e.claimedAt < :stale)")
    int claim(@Param("id") Long id, @Param("now") Instant now, @Param("stale") Instant stale);

    List<ScheduledContactEmail> findByContactIdOrderBySendAtAsc(Long contactId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ScheduledContactEmail e WHERE e.contact.id IN :contactIds")
    int deleteByContactIdIn(@Param("contactIds") java.util.Collection<Long> contactIds);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ScheduledContactEmail e WHERE e.contact.id = :contactId AND e.campaignId IN :campaignIds")
    int deleteByContactIdAndCampaignIdIn(@Param("contactId") Long contactId,
                                         @Param("campaignIds") java.util.Collection<Long> campaignIds);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ScheduledContactEmail e WHERE e.contact.id IN :contactIds AND e.campaignId IN :campaignIds")
    int deleteByContactIdInAndCampaignIdIn(@Param("contactIds") java.util.Collection<Long> contactIds,
                                           @Param("campaignIds") java.util.Collection<Long> campaignIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ScheduledContactEmail e WHERE e.freelanceId = :freelanceId AND e.id IN :ids")
    int deleteByFreelanceIdAndIdIn(@Param("freelanceId") Long freelanceId, @Param("ids") java.util.Collection<Long> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ScheduledContactEmail e WHERE e.freelanceId = :freelanceId AND e.campaignId = :campaignId")
    int deleteByFreelanceIdAndCampaignId(@Param("freelanceId") Long freelanceId, @Param("campaignId") Long campaignId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ScheduledContactEmail e WHERE e.freelanceId = :freelanceId AND e.campaignId = :campaignId AND e.contact.id = :contactId")
    int deleteByFreelanceIdAndCampaignIdAndContactId(@Param("freelanceId") Long freelanceId, @Param("campaignId") Long campaignId,
                                                     @Param("contactId") Long contactId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ScheduledContactEmail e WHERE e.freelanceId = :freelanceId")
    int deleteByFreelanceId(@Param("freelanceId") Long freelanceId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE ScheduledContactEmail e SET e.cvProfileId = null WHERE e.cvProfileId = :cvProfileId")
    int clearCvProfile(@Param("cvProfileId") Long cvProfileId);
}
