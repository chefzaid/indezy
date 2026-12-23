package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.OfferClusterDtos;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.service.OfferClusteringService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end ESN Duplicate-Offer & Margin Radar clustering, rate spread and doublon warning integration test. */
class OfferClusterIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private JobOfferRepository offers;

    @Autowired
    private OfferClusteringService clusteringService;

    private JobOffer saveOffer(OfferSite site, String extId, String company, int rateMin, int rateMax, String description) {
        JobOffer o = new JobOffer();
        o.setSite(site);
        o.setExternalId(extId);
        o.setUrl("https://example.test/" + extId);
        o.setTitle("Lead Java Spring Boot Kubernetes Microservices");
        o.setCompany(company);
        o.setDescription(description);
        o.setRateMin(rateMin);
        o.setRateMax(rateMax);
        o.setPricingKind(OfferPricingKind.REGIE);
        o.setCity("Paris");
        o.setDepartmentCode("75");
        o.setRegionCode("11");
        o.setCountryCode("FR");
        o.setWorkMode(WorkMode.HYBRID);
        o.setSkills(List.of("Java", "Spring Boot", "Kubernetes", "Kafka", "PostgreSQL"));
        Instant now = Instant.now();
        o.setPublishedAt(now);
        o.setDatePrecision(OfferDatePrecision.EXACT);
        o.setFirstSeenAt(now);
        o.setLastSeenAt(now);
        return offers.save(o);
    }

    @Test
    void computesClusterSummaryRateSpreadAndDoublonWarningAcrossDistinctEsns() {
        String desc1 = "Mission longue durée au sein d'une grande banque française à Paris pour la refonte de la plateforme paiement " +
            "en Java Spring Boot Kubernetes Kafka PostgreSQL. Travail en équipe agile avec CI/CD GitLab et architecture événementielle.";
        String desc2 = "Mission longue durée au sein d'une grande banque française à Paris : refonte de la plateforme paiement " +
            "en Java Spring Boot Kubernetes Kafka PostgreSQL. Équipe agile, CI/CD GitLab et architecture événementielle haute disponibilité.";

        JobOffer lowEsn = saveOffer(OfferSite.FREE_WORK, "cluster-low-1", "ESN LowMargin", 560, 580, desc1);
        JobOffer highEsn = saveOffer(OfferSite.COLLECTIVE, "cluster-high-2", "ESN HighRate", 650, 670, desc2);

        int count = clusteringService.refresh();
        assertThat(count).isGreaterThanOrEqualTo(1);

        // Import lowEsn into Alice's pipeline -> highEsn must now show doublon warning naming ESN LowMargin
        ResponseEntity<String> imported = call(alice, HttpMethod.POST, "/offers/" + lowEsn.getId() + "/import", null, String.class);
        assertThat(imported.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<OfferDto> highOffer = call(alice, HttpMethod.GET, "/offers/" + highEsn.getId(), null, OfferDto.class);
        assertThat(highOffer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(highOffer.getBody()).isNotNull();
        assertThat(highOffer.getBody().clusterSummary()).isNotNull();
        assertThat(highOffer.getBody().clusterSummary().publisherCount()).isEqualTo(2);
        assertThat(highOffer.getBody().clusterSummary().minDailyRate()).isEqualTo(580);
        assertThat(highOffer.getBody().clusterSummary().maxDailyRate()).isEqualTo(670);
        assertThat(highOffer.getBody().clusterSummary().alreadyInPipelineCompany()).isEqualTo("ESN LowMargin");

        // Cluster detail returns highest-rate ESN first with rate spread = 90 EUR
        ResponseEntity<OfferClusterDtos.Detail> detail = call(alice, HttpMethod.GET,
            "/offers/" + highEsn.getId() + "/cluster", null, OfferClusterDtos.Detail.class);
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detail.getBody()).isNotNull();
        assertThat(detail.getBody().rateSpread()).isEqualTo(90);
        assertThat(detail.getBody().siblings()).hasSize(2);
        assertThat(detail.getBody().siblings().getFirst().company()).isEqualTo("ESN HighRate");
        assertThat(detail.getBody().alreadyInPipelineCompany()).isEqualTo("ESN LowMargin");

        // Bob has no doublon warning for Alice's imported opportunity
        ResponseEntity<OfferClusterDtos.Detail> bobDetail = call(bob, HttpMethod.GET,
            "/offers/" + highEsn.getId() + "/cluster", null, OfferClusterDtos.Detail.class);
        assertThat(bobDetail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bobDetail.getBody()).isNotNull();
        assertThat(bobDetail.getBody().alreadyInPipelineCompany()).isNull();
    }
}
