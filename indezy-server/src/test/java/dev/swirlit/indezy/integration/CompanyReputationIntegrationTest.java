package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end HTTP checks for the 360° Company & ESN Reputation Hub (/network/companies). */
class CompanyReputationIntegrationTest extends TwoAccountsIntegrationTest {

    private static final Map<String, Object> ALL_SHOWN = Map.of("photo", true, "headline", true, "stack", true, "location", true,
        "availability", true, "languages", true, "remote", false);

    private void join(Account account) {
        String handle = "hub_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        call(account, HttpMethod.PUT, "/network/membership", Map.of("handle", handle, "fields", ALL_SHOWN), Map.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchesCompaniesReadsProfileAndAddsToCrmInOneClick() {
        join(alice);
        join(bob);
        long aliceEsn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of(
            "companyName", "HubTech ESN", "city", "Lyon", "isFinal", false, "siren", "777666555",
            "freelanceId", alice.freelanceId()), Map.class));
        call(alice, HttpMethod.POST, "/projects", Map.of(
            "role", "Staff Engineer", "dailyRate", 720, "status", "WON", "clientId", aliceClientId,
            "middlemanId", aliceEsn, "freelanceId", alice.freelanceId()), Map.class);
        call(alice, HttpMethod.PUT, "/network/reviews/client/" + aliceEsn, Map.of(
            "paymentRating", 5, "processRating", 4, "rateRating", 5, "wouldWorkAgain", true,
            "text", "Reliable 30-day payment and transparent rate negotiation."), Map.class);

        // Bob searches for HubTech ESN even though it is not yet in Bob's CRM
        List<Map<String, Object>> found = call(bob, HttpMethod.GET, "/network/companies?q=HubTech&withReviewsOnly=true", null, List.class).getBody();
        assertThat(found).singleElement().satisfies(c -> assertThat(c)
            .containsEntry("companyKey", "siren:777666555")
            .containsEntry("inMyCrm", false)
            .containsEntry("reviewCount", 1));

        // Bob reads full 360° profile and leaderboards
        Map<String, Object> profile = call(bob, HttpMethod.GET, "/network/companies/siren:777666555", null, Map.class).getBody();
        assertThat((Map<String, Object>) profile.get("summary")).containsEntry("companyName", "HubTech ESN");
        assertThat((List<Map<String, Object>>) profile.get("externalLinks")).isNotEmpty();
        assertThat(call(bob, HttpMethod.GET, "/network/companies/leaderboards", null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Bob adds HubTech ESN to his CRM in 1 click (idempotent on second call)
        Map<String, Object> firstAdd = call(bob, HttpMethod.POST, "/network/companies/add-to-crm", Map.of(
            "companyName", "HubTech ESN", "siren", "777666555", "kind", "ESN", "city", "Lyon"), Map.class).getBody();
        assertThat(firstAdd).containsEntry("created", true);
        Map<String, Object> secondAdd = call(bob, HttpMethod.POST, "/network/companies/add-to-crm", Map.of(
            "companyName", "HubTech ESN", "siren", "777666555", "kind", "ESN"), Map.class).getBody();
        assertThat(secondAdd).containsEntry("created", false).containsEntry("clientId", firstAdd.get("clientId"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void watchesCompanyReceivesAlertOnNewReviewGeneratesBriefAndPolishesDraft() {
        join(alice);
        join(bob);
        long aliceEsn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of(
            "companyName", "WatchTarget ESN", "city", "Paris", "isFinal", false, "siren", "888555444",
            "freelanceId", alice.freelanceId()), Map.class));
        call(alice, HttpMethod.POST, "/projects", Map.of(
            "role", "Architect", "dailyRate", 750, "status", "WON", "clientId", aliceClientId,
            "middlemanId", aliceEsn, "freelanceId", alice.freelanceId()), Map.class);

        // Bob watches WatchTarget ESN before any review exists
        Map<String, Object> watched = call(bob, HttpMethod.POST, "/network/companies/watchlist", Map.of(
            "companyKey", "siren:888555444", "companyName", "WatchTarget ESN", "siren", "888555444", "kind", "ESN"), Map.class).getBody();
        assertThat(watched).containsEntry("companyKey", "siren:888555444");
        List<Map<String, Object>> watchlist = call(bob, HttpMethod.GET, "/network/companies/watchlist", null, List.class).getBody();
        assertThat(watchlist).anySatisfy(item -> assertThat(item).containsEntry("companyKey", "siren:888555444"));

        // Alice publishes a review -> Bob receives a WATCHED_COMPANY_REVIEW notification
        call(alice, HttpMethod.PUT, "/network/reviews/client/" + aliceEsn, Map.of(
            "paymentRating", 4, "processRating", 4, "rateRating", 4,
            "text", "Smooth onboarding and reliable invoice settlement."), Map.class);
        List<Map<String, Object>> notices = call(bob, HttpMethod.GET, "/network/notifications", null, List.class).getBody();
        assertThat(notices).anySatisfy(n -> assertThat(n).containsEntry("type", "WATCHED_COMPANY_REVIEW"));

        // AI consensus brief returns eligible=false with 1 review, and polish cleans risky draft
        Map<String, Object> brief = call(bob, HttpMethod.POST, "/network/companies/siren:888555444/ai-summary", null, Map.class).getBody();
        assertThat(brief).containsEntry("eligible", false).containsEntry("reviewCount", 1);

        Map<String, Object> polished = call(alice, HttpMethod.POST, "/network/reviews/client/" + aliceEsn + "/polish", Map.of(
            "text", "Escroc total, appelez le 06 12 34 56 78 ou bad@example.com"), Map.class).getBody();
        assertThat((List<String>) polished.get("detectedReasons")).contains("EMAIL", "PHONE", "ACCUSATION");
        assertThat((String) polished.get("text")).doesNotContain("bad@example.com").doesNotContain("06 12 34 56 78");

        // Bob unwatches
        assertThat(call(bob, HttpMethod.DELETE, "/network/companies/watchlist/siren:888555444", null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
    }
}
