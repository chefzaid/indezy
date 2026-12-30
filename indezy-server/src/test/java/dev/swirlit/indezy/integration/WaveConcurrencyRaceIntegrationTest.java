package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.CompanyWatchRepository;
import dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository;
import dev.swirlit.indezy.repository.MissionTransitionPlanRepository;
import dev.swirlit.indezy.repository.OfferSiteStatusRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.scraping.OfferSiteRuns;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrency race tests ({@link RacedOnce}) verifying {@code @RetriedOnRace} recovers cleanly when two requests
 * race on the first find-or-create write across Wave 1-5 and Reputation repositories.
 */
@MockitoSpyBean(types = {
    MissionTransitionPlanRepository.class,
    CompanyWatchRepository.class,
    ExternalCompanySnapshotRepository.class,
    OfferSiteStatusRepository.class
})
class WaveConcurrencyRaceIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private MissionTransitionPlanRepository transitionPlans;
    @Autowired
    private CompanyWatchRepository companyWatches;
    @Autowired
    private ExternalCompanySnapshotRepository externalSnapshots;
    @Autowired
    private OfferSiteStatusRepository offerSiteStatuses;
    @Autowired
    private OfferSiteRuns offerSiteRuns;
    @Autowired
    private UserRepository users;

    @Test
    void retriesUniqueKeyRacesAcrossTransitionPlanWatchlistBenchmarksAndOfferSiteRuns() {
        long aliceUserId = users.findByEmail(aliceEmail).orElseThrow().getId();
        ResponseEntity<Map> createdProject = call(alice, HttpMethod.POST, "/projects", Map.of(
            "role", "Java Lead", "dailyRate", 700, "workMode", "REMOTE", "status", "WON",
            "freelanceId", alice.freelanceId(), "clientId", aliceClientId), Map.class);
        assertThat(createdProject.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long projectId = ((Number) createdProject.getBody().get("id")).longValue();

        // 1. MissionTransitionService.update race on first plan creation
        assertThat(call(alice, HttpMethod.PUT, "/projects/" + projectId + "/transition-plan",
            Map.of("stepRenewalDone", true), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        racedOnce(transitionPlans).findByProjectId(projectId);
        ResponseEntity<Map> racedPlan = call(alice, HttpMethod.PUT, "/projects/" + projectId + "/transition-plan",
            Map.of("stepMissionLogDone", true), Map.class);
        assertThat(racedPlan.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(racedPlan.getBody().get("stepMissionLogDone")).isEqualTo(true);

        // 2. ExternalBenchmarksService.saveSnapshot race on (freelance, client, source)
        assertThat(call(alice, HttpMethod.PUT, "/clients/" + aliceClientId + "/external-benchmarks/snapshot",
            Map.of("source", "GLASSDOOR", "overallRating", 4.1), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        racedOnce(externalSnapshots).findByFreelanceIdAndClientIdAndSource(alice.freelanceId(), aliceClientId, "GLASSDOOR");
        ResponseEntity<Map> racedSnap = call(alice, HttpMethod.PUT, "/clients/" + aliceClientId + "/external-benchmarks/snapshot",
            Map.of("source", "GLASSDOOR", "overallRating", 4.5), Map.class);
        assertThat(racedSnap.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(externalSnapshots.findByFreelanceIdOrderByCapturedAtDescIdDesc(alice.freelanceId())).hasSize(1);

        // 3. CompanyWatchService.watch race on (user_id, company_key)
        Map<String, Object> fields = Map.of("photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", false);
        call(alice, HttpMethod.PUT, "/network/membership", Map.of("handle", "alice_race", "fields", fields), Map.class);
        assertThat(call(alice, HttpMethod.POST, "/network/companies/watchlist", Map.of(
            "companyKey", "name:race corp", "companyName", "Race Corp", "kind", "CLIENT"), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        racedOnce(companyWatches).findByUserIdAndCompanyKey(aliceUserId, "name:race corp");
        ResponseEntity<Map> racedWatch = call(alice, HttpMethod.POST, "/network/companies/watchlist", Map.of(
            "companyKey", "name:race corp", "companyName", "Race Corp", "kind", "CLIENT"), Map.class);
        assertThat(racedWatch.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.GET, "/network/companies/watchlist", null, List.class).getBody()).hasSize(1);

        // 4. OfferSiteRuns.requestRefresh race on first OfferSiteStatus creation
        Instant now = Instant.parse("2026-12-30T08:00:00Z");
        offerSiteRuns.requestRefresh(OfferSite.FREE_WORK, now);
        racedOnce(offerSiteStatuses).existsById(OfferSite.FREE_WORK);
        offerSiteRuns.requestRefresh(OfferSite.FREE_WORK, now.plusSeconds(10));
        assertThat(offerSiteStatuses.findById(OfferSite.FREE_WORK)).isPresent();
    }
}
