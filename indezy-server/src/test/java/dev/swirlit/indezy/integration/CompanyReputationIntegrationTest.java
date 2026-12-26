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
}
