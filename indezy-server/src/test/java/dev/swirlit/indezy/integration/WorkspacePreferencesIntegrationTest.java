package dev.swirlit.indezy.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
/** Workspace preferences (target rate, inactivity and follow-up periods) stay with the account that sets them. */
class WorkspacePreferencesIntegrationTest extends TwoAccountsIntegrationTest {

    /** A switch saved on its own (the autopilot, sharing the rates) leaves the theme and the language as they were. */
    @Test
    void preferences_ShouldKeepTheThemeAndLanguageWhenOneSwitchIsSaved() {
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("theme", "dark", "language", "en"), Map.class);

        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("autopilot", true), Map.class);
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("shareRates", false), Map.class);

        assertThat(call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody())
            .containsEntry("theme", "dark").containsEntry("language", "en").containsEntry("autopilot", true)
            .containsEntry("shareRates", false);
    }

    /** A theme or a language the app does not have is refused naming it, rather than kept (or refused by its column). */
    @Test
    void preferences_ShouldRefuseAThemeOrALanguageTheAppDoesNotHave() {
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("theme", "auto", "language", "fr"), Map.class);
        for (Map<String, Object> unknown : List.<Map<String, Object>>of(Map.of("theme", "neon"), Map.of("theme", "d".repeat(300)),
                Map.of("language", "de"), Map.of("language", "e".repeat(300)))) {
            ResponseEntity<Map> refused = call(alice, HttpMethod.PUT, "/users/preferences", unknown, Map.class);
            assertThat(refused.getStatusCode()).as(unknown.toString()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(String.valueOf(refused.getBody().get("validationErrors"))).contains(unknown.keySet().iterator().next() + "=");
        }
        assertThat(call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody())
            .containsEntry("theme", "auto").containsEntry("language", "fr");
    }

    @Test
    void billedDaysTarget_ShouldReachOnlyItsOwnersDashboard() {
        Map profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody();
        profile.put("billedDaysTarget", 400);
        assertThat(call(alice, HttpMethod.PUT, "/users/profile", profile, String.class).getStatusCode().value()).isEqualTo(400);
        profile.put("billedDaysTarget", 200);
        assertThat(call(alice, HttpMethod.PUT, "/users/profile", profile, Map.class).getBody())
            .containsEntry("billedDaysTarget", 200);

        Map aliceDays = (Map) call(alice, HttpMethod.GET, "/projects/stats/dashboard/" + alice.freelanceId(), null, Map.class)
            .getBody().get("billedDays");
        assertThat(aliceDays).containsEntry("target", 200).containsEntry("billed", 0.0)
            .containsEntry("year", LocalDate.now(java.time.ZoneId.systemDefault()).getYear());
        Map bobDays = (Map) call(bob, HttpMethod.GET, "/projects/stats/dashboard/" + bob.freelanceId(), null, Map.class)
            .getBody().get("billedDays");
        assertThat(bobDays.get("target")).isNull();
    }

    @Test
    void targetRate_ShouldDefaultNewSeasonsWithoutChangingExistingOnesOrOtherAccounts() {
        Map profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody();
        profile.put("targetDailyRate", 650);
        assertThat(call(alice, HttpMethod.PUT, "/users/profile", profile, Map.class).getBody())
            .containsEntry("targetDailyRate", 650);
        assertThat(call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody())
            .containsEntry("targetDailyRate", 650);
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("theme", "dark"), Map.class);
        assertThat(call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody())
            .containsEntry("targetDailyRate", 650);
        assertThat(call(bob, HttpMethod.GET, "/users/profile", null, Map.class).getBody().get("targetDailyRate"))
            .isNull();
        assertThat(call(alice, HttpMethod.GET, "/projects/stats/dashboard/" + alice.freelanceId(), null, Map.class).getBody())
            .containsEntry("targetDailyRate", 650).containsEntry("averageObtainedDailyRate", null);
        assertThat(call(bob, HttpMethod.GET, "/projects/stats/dashboard/" + bob.freelanceId(), null, Map.class).getBody()
            .get("targetDailyRate")).isNull();

        Map season = call(alice, HttpMethod.POST, "/seasons",
            Map.of("name", "Default target", "startDate", LocalDate.now().toString(), "freelanceId", alice.freelanceId()),
            Map.class).getBody();
        assertThat(season).containsEntry("targetDailyRate", 650);
        Map override = call(alice, HttpMethod.POST, "/seasons",
            Map.of("name", "Custom target", "startDate", LocalDate.now().toString(), "freelanceId", alice.freelanceId(),
                "targetDailyRate", 700), Map.class).getBody();
        assertThat(override).containsEntry("targetDailyRate", 700);

        profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody();
        profile.put("targetDailyRate", null);
        assertThat(call(alice, HttpMethod.PUT, "/users/profile", profile, Map.class).getBody().get("targetDailyRate"))
            .isNull();
        assertThat(call(alice, HttpMethod.GET, "/seasons/by-freelance/" + alice.freelanceId(), null, List.class).getBody())
            .anySatisfy(listed -> {
                assertThat(((Map<?, ?>) listed).get("id")).isEqualTo(season.get("id"));
                assertThat(((Map<?, ?>) listed).get("targetDailyRate")).isEqualTo(650);
            });
        Map noTarget = call(alice, HttpMethod.POST, "/seasons",
            Map.of("name", "No target", "startDate", LocalDate.now().toString(), "freelanceId", alice.freelanceId()),
            Map.class).getBody();
        assertThat(noTarget.get("targetDailyRate")).isNull();
    }

    @Test
    void targetRate_ShouldRejectNonPositiveFractionalAndOversizedValues() {
        Map profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class).getBody();
        for (Number rate : List.of(0, -1, 650.5, 2147483648L)) {
            profile.put("targetDailyRate", rate);
            assertThat(call(alice, HttpMethod.PUT, "/users/profile", profile, String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(call(alice, HttpMethod.POST, "/seasons",
                Map.of("name", "Invalid target", "startDate", LocalDate.now().toString(),
                    "freelanceId", alice.freelanceId(), "targetDailyRate", rate), String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void inactivityPreference_ShouldPersistAndApplyToOnlyItsOwnWorkspace() {
        assertThat(call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody())
            .containsEntry("inactivityDays", 14);
        assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("inactivityDays", 30), Map.class).getBody())
            .containsEntry("inactivityDays", 30);
        assertThat(call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody())
            .containsEntry("inactivityDays", 30);
        assertThat(call(bob, HttpMethod.GET, "/users/preferences", null, Map.class).getBody())
            .containsEntry("inactivityDays", 14);
        assertThat(call(alice, HttpMethod.GET, "/projects/kanban/" + alice.freelanceId(), null, Map.class).getBody())
            .containsEntry("inactivityDays", 30);
        assertThat(call(bob, HttpMethod.GET, "/projects/kanban/" + bob.freelanceId(), null, Map.class).getBody())
            .containsEntry("inactivityDays", 14);

        ResponseEntity<Map> project = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Developer", "dailyRate", 600, "clientId", aliceClientId, "freelanceId", alice.freelanceId()),
            Map.class);
        assertThat(project.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long projectId = ((Number) project.getBody().get("id")).longValue();
        jdbcTemplate.update("UPDATE projects SET updated_at = ? WHERE id = ?", LocalDateTime.now().minusDays(10), projectId);
        String statsPath = "/projects/stats/dashboard/" + alice.freelanceId();
        assertThat((List<?>) call(alice, HttpMethod.GET, statsPath, null, Map.class).getBody().get("staleOpportunities"))
            .isEmpty();

        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("inactivityDays", 7), Map.class);
        assertThat((List<?>) call(alice, HttpMethod.GET, statsPath, null, Map.class).getBody().get("staleOpportunities"))
            .hasSize(1);
        assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("theme", "dark"), Map.class).getBody())
            .containsEntry("inactivityDays", 7);
        assertThat(call(alice, HttpMethod.GET, "/projects/kanban/" + alice.freelanceId(), null, Map.class).getBody())
            .containsEntry("inactivityDays", 7);
    }

    @Test
    void inactivityPreference_ShouldRejectInvalidValuesAndDefaultLegacyAccounts() {
        for (Number days : List.of(-1, 0, 366, 7.5)) {
            assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("inactivityDays", days), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        jdbcTemplate.update("UPDATE users SET inactivity_days = NULL WHERE email = (SELECT email FROM freelances WHERE id = ?)",
            alice.freelanceId());
        assertThat(call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody())
            .containsEntry("inactivityDays", 14);
        assertThat(call(alice, HttpMethod.GET, "/projects/kanban/" + alice.freelanceId(), null, Map.class).getBody())
            .containsEntry("inactivityDays", 14);
    }

    @Test
    void followUpPreference_ShouldPersistRejectInvalidValuesAndDefaultLegacyAccounts() {
        assertThat(call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody()).containsEntry("followUpDays", 5);
        assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("followUpDays", 10), Map.class).getBody())
            .containsEntry("followUpDays", 10);
        for (Number days : List.of(0, 61, 2.5)) {
            assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("followUpDays", days), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(call(bob, HttpMethod.GET, "/users/preferences", null, Map.class).getBody()).containsEntry("followUpDays", 5);
        jdbcTemplate.update("UPDATE users SET follow_up_days = NULL WHERE email = (SELECT email FROM freelances WHERE id = ?)",
            alice.freelanceId());
        assertThat(call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody()).containsEntry("followUpDays", 5);
    }

    @Test
    @SuppressWarnings("unchecked")
    void dashboardLayout_ShouldKeepEachAccountsOrderAndHiddenBlocks() {
        List<Map<String, Object>> usual = (List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/preferences", null, Map.class)
            .getBody().get("dashboardWidgets");
        assertThat(usual).extracting(widget -> widget.get("id")).containsExactly("STATS", "CHARTS", "REMINDERS", "OFFERS", "ANALYTICS", "RECENT");

        List<Map<String, Object>> arranged = List.of(Map.of("id", "OFFERS", "visible", true), Map.of("id", "STATS", "visible", false));
        Map<String, Object> saved = call(alice, HttpMethod.PUT, "/users/preferences", Map.of("dashboardWidgets", arranged), Map.class).getBody();
        assertThat((List<Map<String, Object>>) saved.get("dashboardWidgets")).startsWith(Map.of("id", "OFFERS", "visible", true),
            Map.of("id", "STATS", "visible", false)).hasSize(6);
        // Saving another preference leaves the layout as it is; Bob keeps the usual one.
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("followUpDays", 7), Map.class);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/preferences", null, Map.class).getBody()
            .get("dashboardWidgets")).first().isEqualTo(Map.of("id", "OFFERS", "visible", true));
        assertThat((List<Map<String, Object>>) call(bob, HttpMethod.GET, "/users/preferences", null, Map.class).getBody()
            .get("dashboardWidgets")).first().isEqualTo(Map.of("id", "STATS", "visible", true));

        assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("dashboardWidgets", List.of(Map.of("id", "NOPE", "visible", true))),
            String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.PUT, "/users/preferences", Map.of("dashboardWidgets", List.of(Map.of("id", "STATS", "visible", true),
            Map.of("id", "STATS", "visible", false))), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
