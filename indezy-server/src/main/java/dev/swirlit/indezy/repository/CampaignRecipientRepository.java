package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface CampaignRecipientRepository extends JpaRepository<CampaignRecipient, Long> {

    List<CampaignRecipient> findByCampaignIdOrderByIdAsc(Long campaignId);

    List<CampaignRecipient> findByFreelanceIdOrderByCampaignIdDescIdAsc(Long freelanceId);

    List<CampaignRecipient> findByContactIdOrderByIdAsc(Long contactId);

    List<CampaignRecipient> findByContactIdAndStatusIn(Long contactId, Collection<CampaignRecipientStatus> statuses);

    List<CampaignRecipient> findByContactIdInAndStatusIn(Collection<Long> contactIds, Collection<CampaignRecipientStatus> statuses);

    List<CampaignRecipient> findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(
        CampaignRecipientStatus status, Instant cutoff);

    List<CampaignRecipient> findByStatusAndNextSendAtBeforeOrderByNextSendAtAsc(
        CampaignRecipientStatus status, Instant cutoff, Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM CampaignRecipient r WHERE r.contactId IN :contactIds")
    int deleteByContactIdIn(@Param("contactIds") Collection<Long> contactIds);
}
