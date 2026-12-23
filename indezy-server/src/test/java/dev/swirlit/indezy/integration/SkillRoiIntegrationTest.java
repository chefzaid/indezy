package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.SkillRoiDtos.SkillRoiReport;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SkillRoiIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private JobOfferRepository jobOffers;
    @Autowired private UserRepository users;

    @Test
    void computesMedianRateLiftAndEnforcesMinimumSampleThreshold() {
        User aliceUser = users.findByEmail(aliceEmail).orElseThrow();
        aliceUser.setSkills(List.of("Java"));
        users.save(aliceUser);

        Instant now = Instant.now();
        // 25 baseline Java-only offers at 650 EUR/day
        for (int i = 0; i < 25; i++) {
            jobOffers.save(offer("roi-base-" + i, 650, List.of("Java"), now.minus(10, ChronoUnit.DAYS)));
        }
        // 18 Java + Kubernetes offers at 760 EUR/day (meets >= 15 threshold)
        for (int i = 0; i < 18; i++) {
            jobOffers.save(offer("roi-k8s-" + i, 760, List.of("Java", "Kubernetes"), now.minus(5, ChronoUnit.DAYS)));
        }
        // 4 sparse Java + Rust offers at 950 EUR/day (must be excluded by >= 15 guard)
        for (int i = 0; i < 4; i++) {
            jobOffers.save(offer("roi-rust-" + i, 950, List.of("Java", "Rust"), now.minus(3, ChronoUnit.DAYS)));
        }

        ResponseEntity<SkillRoiReport> resp = call(alice, HttpMethod.GET, "/analytics/skill-roi", null, SkillRoiReport.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        SkillRoiReport report = resp.getBody();
        assertThat(report.minSampleThreshold()).isEqualTo(15);
        assertThat(report.baselineOffers()).isGreaterThanOrEqualTo(40);
        assertThat(report.topAdjacentSkills()).anySatisfy(lift -> {
            assertThat(lift.skill()).isEqualTo("Kubernetes");
            assertThat(lift.sampleCount()).isGreaterThanOrEqualTo(18);
            assertThat(lift.medianTjm()).isEqualTo(760);
            assertThat(lift.medianDeltaEur()).isPositive();
        });
        assertThat(report.topAdjacentSkills()).noneSatisfy(lift -> assertThat(lift.skill()).isEqualTo("Rust"));
    }

    private static JobOffer offer(String extId, int rate, List<String> skills, Instant publishedAt) {
        JobOffer o = new JobOffer();
        o.setSite(OfferSite.FREE_WORK);
        o.setExternalId(extId);
        o.setUrl("https://example.test/" + extId);
        o.setTitle("Senior Dev " + extId);
        o.setPricingKind(OfferPricingKind.REGIE);
        o.setRateMin(rate);
        o.setRateMax(rate);
        o.setSkills(skills);
        o.setPublishedAt(publishedAt);
        o.setDatePrecision(OfferDatePrecision.EXACT);
        o.setFirstSeenAt(publishedAt);
        o.setLastSeenAt(publishedAt);
        return o;
    }
}
