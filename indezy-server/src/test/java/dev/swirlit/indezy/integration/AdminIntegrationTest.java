package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.repository.FeatureFlagStateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;

/** The admin console, for the administrators the configuration names only. */
@TestPropertySource(properties = "indezy.admin.emails=" + AdminIntegrationTest.CHIEF)
@MockitoSpyBean(types = FeatureFlagStateRepository.class)
class AdminIntegrationTest extends TwoAccountsIntegrationTest {

    static final String CHIEF = "chief.admin@example.com";

    @Autowired
    private FeatureFlagStateRepository flagStates;

    /** A feature turned off and on again at once the first time it changes: the second change lands on the row the first created. */
    @Test
    @SuppressWarnings("unchecked")
    void changesAFeatureTwiceAtTheSameMomentOnce() {
        Account chief = chief();
        call(chief, HttpMethod.PUT, "/admin/features/YEARLY_REVIEW", Map.of("enabled", false), List.class);
        racedOnce(flagStates).findByFlag(FeatureFlag.YEARLY_REVIEW);

        ResponseEntity<List> again = call(chief, HttpMethod.PUT, "/admin/features/YEARLY_REVIEW", Map.of("enabled", true), List.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<Map<String, Object>>) again.getBody()).anySatisfy(entry ->
            assertThat(entry).containsEntry("flag", "YEARLY_REVIEW").containsEntry("enabled", true));
        assertThat(flagStates.findAll()).filteredOn(state -> state.getFlag() == FeatureFlag.YEARLY_REVIEW).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void letsAnAdministratorWatchUsageDisableAccountsAndTurnFeaturesOff() {
        assertThat(call(bob, HttpMethod.GET, "/admin/overview", null, String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(bob, HttpMethod.PUT, "/admin/features/DATA_IMPORT", Map.of("enabled", false), String.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(bob, HttpMethod.GET, "/users/capabilities", null, Map.class).getBody()).containsEntry("admin", false)
            .containsEntry("features", Map.of("OFFER_FEED", true, "PUBLIC_PROFILES", true, "DATA_IMPORT", true, "YEARLY_REVIEW", true,
                "SOCIAL_NETWORK", true, "AI", true, "WEBHOOKS", true, "BOOKINGS", true));

        Account chief = chief();
        assertThat(call(chief, HttpMethod.GET, "/users/capabilities", null, Map.class).getBody()).containsEntry("admin", true);
        Map<String, Object> overview = call(chief, HttpMethod.GET, "/admin/overview", null, Map.class).getBody();
        assertThat(((Number) overview.get("accounts")).longValue()).isGreaterThanOrEqualTo(3);
        assertThat((Map<String, Object>) overview.get("featureWorkspaces")).containsKey("opportunities").doesNotContainKey("accounts");

        Map<String, Object> found = call(chief, HttpMethod.GET, "/admin/accounts?query=BOB", null, Map.class).getBody();
        List<Map<String, Object>> accounts = (List<Map<String, Object>>) found.get("accounts");
        assertThat(accounts).isNotEmpty().allSatisfy(account -> assertThat(account.get("email").toString()).startsWith("bob."));
        long bobId = ((Number) accounts.stream().filter(account -> bobEmail.equals(account.get("email"))).findFirst()
            .orElseThrow().get("id")).longValue();
        // Typed as it is: an underscore is no wildcard, so "bob_" finds no "bob." address.
        assertThat((List<?>) call(chief, HttpMethod.GET, "/admin/accounts?query=bob_", null, Map.class).getBody().get("accounts")).isEmpty();

        // Disabled, Bob's sessions and API tokens end, his public profile and booking link hide, and he cannot sign in again; enabled, he signs in again.
        String apiToken = (String) call(bob, HttpMethod.POST, "/users/api-tokens",
            Map.of("name", "CLI", "scopes", List.of("PROFILE")), Map.class).getBody().get("secret");
        String slug = "bob-" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        call(bob, HttpMethod.PUT, "/users/public-profile", Map.of("enabled", true, "slug", slug), Map.class);
        String bookingSlug = (String) call(bob, HttpMethod.PUT, "/users/booking-page", Map.of("enabled", true, "title", "Call",
            "durationMinutes", 30, "bufferMinutes", 15, "minNoticeHours", 24, "maxDaysAhead", 14,
            "windows", List.of(Map.of("dayOfWeek", "MONDAY", "start", "09:00", "end", "12:00"))), Map.class).getBody().get("slug");
        assertThat(exchange("/public/profiles/" + slug, HttpMethod.GET, null, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exchange("/public/booking/" + bookingSlug, HttpMethod.GET, null, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(call(chief, HttpMethod.POST, "/admin/accounts/" + bobId + "/disable", null, Map.class).getBody().get("disabledAt"))
            .isNotNull();
        assertThat(call(bob, HttpMethod.GET, "/users/profile", null, String.class).getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
        assertThat(call(new Account(apiToken, bob.freelanceId()), HttpMethod.GET, "/users/profile", null, String.class).getStatusCode())
            .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
        assertThat(exchange("/public/profiles/" + slug, HttpMethod.GET, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange("/public/booking/" + bookingSlug, HttpMethod.GET, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(login(bobEmail).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        call(chief, HttpMethod.POST, "/admin/accounts/" + bobId + "/enable", null, Map.class);
        assertThat(call(bob, HttpMethod.GET, "/users/profile", null, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(new Account(apiToken, bob.freelanceId()), HttpMethod.GET, "/users/profile", null, String.class).getStatusCode())
            .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
        ResponseEntity<Map> again = login(bobEmail);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        bob = new Account((String) again.getBody().get("token"), bob.freelanceId());
        assertThat(call(bob, HttpMethod.GET, "/users/profile", null, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.GET, "/users/activity", null, String.class).getBody())
            .contains("ACCOUNT_DISABLED", "ACCOUNT_ENABLED");

        long chiefId = ((Number) ((List<Map<String, Object>>) call(chief, HttpMethod.GET, "/admin/accounts?query=chief.admin", null,
            Map.class).getBody().get("accounts")).get(0).get("id")).longValue();
        assertThat(call(chief, HttpMethod.POST, "/admin/accounts/" + chiefId + "/disable", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        // A feature turned off answers 403 until it is on again.
        List<Map<String, Object>> features = call(chief, HttpMethod.PUT, "/admin/features/PUBLIC_PROFILES", Map.of("enabled", false),
            List.class).getBody();
        assertThat(features).anySatisfy(entry ->
            assertThat(entry).containsEntry("flag", "PUBLIC_PROFILES").containsEntry("enabled", false));
        try {
            ResponseEntity<Map> refused = call(bob, HttpMethod.GET, "/users/public-profile", null, Map.class);
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(refused.getBody()).containsEntry("message", "This feature is turned off");
            assertThat(exchange("/public/profiles/anyone", HttpMethod.GET, null, String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(call(bob, HttpMethod.GET, "/users/capabilities", null, Map.class).getBody().get("features").toString())
                .contains("PUBLIC_PROFILES=false");
            assertThat(call(bob, HttpMethod.GET, "/users/profile", null, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        } finally {
            call(chief, HttpMethod.PUT, "/admin/features/PUBLIC_PROFILES", Map.of("enabled", true), List.class);
        }
        assertThat(call(bob, HttpMethod.GET, "/users/public-profile", null, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** The configured administrator, registered once for the whole database. */
    @Test
    @SuppressWarnings("unchecked")
    void showsTheAdministratorsHowTheHelpArticlesHelped() {
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        for (boolean helpful : new boolean[] {true, true, false}) {
            exchange("/public/help/invoices-quotes/feedback", HttpMethod.POST, new org.springframework.http.HttpEntity<>(Map.of("helpful", helpful),
                headers), String.class);
        }
        assertThat(call(bob, HttpMethod.GET, "/admin/help-feedback", null, String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        List<Map<String, Object>> totals = call(chief(), HttpMethod.GET, "/admin/help-feedback", null, List.class).getBody();
        assertThat(totals).contains(Map.of("slug", "invoices-quotes", "helpful", 2, "unhelpful", 1));
    }

    private Account chief() {
        ResponseEntity<Map> signedIn = login(CHIEF);
        if (signedIn.getStatusCode() != HttpStatus.OK) {
            registerAs(CHIEF);
            signedIn = login(CHIEF);
        }
        Map<?, ?> user = (Map<?, ?>) signedIn.getBody().get("user");
        return new Account((String) signedIn.getBody().get("token"), ((Number) user.get("id")).longValue());
    }

    private ResponseEntity<Map> login(String email) {
        LoginRequest request = new LoginRequest();
        request.setEmail(email);
        request.setPassword(PASSWORD);
        return post("/auth/login", request);
    }
}
