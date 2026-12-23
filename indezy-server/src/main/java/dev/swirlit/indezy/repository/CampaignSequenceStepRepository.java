package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CampaignSequenceStep;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CampaignSequenceStepRepository extends JpaRepository<CampaignSequenceStep, Long> {

    List<CampaignSequenceStep> findByCampaignIdOrderByStepOrderAsc(Long campaignId);

    List<CampaignSequenceStep> findByFreelanceIdOrderByCampaignIdDescStepOrderAsc(Long freelanceId);
}
