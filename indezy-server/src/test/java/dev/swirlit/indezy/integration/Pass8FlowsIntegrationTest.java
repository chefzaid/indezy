package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMeetupDtos;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 8 HTTP integration tests covering previously uncovered endpoints and cross-tenant guards:
 * InterviewStep status/reorder/ICS, Simulator simulate & multi-year project, Source merge & bulk-delete,
 * workspace-wide Contact CSV import, scheduled email retry 404/ownership, RecurringExpense forwarding-address
 * rotate & forwarded dismiss, CV profile revision restore, CompanyReputation lookup, YearlyReview PDF,
 * Project match score, Network post preview dismiss / poll close / saved documents / for-you dismissals /
 * invitation resend / meetup comment delete, Public email-token status endpoints, Offer suggestion dismissals,
 * and Skill aliases.
 */
class Pass8FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    private static final NetworkDtos.Fields ALL_FIELDS = new NetworkDtos.Fields(true, true, true, true, true, true, false);

    @Autowired
    private UserRepository users;

    private long createClient(Account account, String name) {
        Map<String, Object> body = Map.of(
            "companyName", name,
            "freelanceId", account.freelanceId(),
            "city", "Paris",
            "isFinal", true
        );
        return idOf(call(account, HttpMethod.POST, "/clients", body, Map.class));
    }

    private long createProject(Account account, long clientId, String role) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("role", role);
        body.put("dailyRate", 650);
        body.put("freelanceId", account.freelanceId());
        body.put("clientId", clientId);
        body.put("techStack", "Java, Spring Boot");
        return idOf(call(account, HttpMethod.POST, "/projects", body, Map.class));
    }

    private long createStep(Account account, long projectId, String title, String isoDate) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("date", isoDate);
        body.put("status", "PLANNED");
        body.put("projectId", projectId);
        return idOf(call(account, HttpMethod.POST, "/interview-steps", body, Map.class));
    }

    private void joinNetwork(Account account, String prefix) {
        String handle = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ResponseEntity<Map> resp = call(account, HttpMethod.PUT, "/network/membership",
            new NetworkDtos.Join(handle, ALL_FIELDS, null), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void interviewStepsStatusReorderIcsAndTenantIsolation() {
        long clientId = createClient(alice, "Acme Steps");
        long projectId = createProject(alice, clientId, "Lead Java");
        long step1 = createStep(alice, projectId, "Call RH", "2026-10-10T10:00:00");
        long step2 = createStep(alice, projectId, "Entretien Tech", "2026-10-12T14:00:00");

        // Status patch + Bob forbidden
        ResponseEntity<Map> patched = call(alice, HttpMethod.PATCH,
            "/interview-steps/" + step1 + "/status?status=VALIDATED", null, Map.class);
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody().get("status")).isEqualTo("VALIDATED");

        ResponseEntity<Map> foreignPatch = call(bob, HttpMethod.PATCH,
            "/interview-steps/" + step1 + "/status?status=FAILED", null, Map.class);
        assertThat(foreignPatch.getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // Reorder steps + Bob forbidden
        ResponseEntity<List> reordered = call(alice, HttpMethod.PATCH,
            "/interview-steps/by-project/" + projectId + "/reorder",
            Map.of("stepIds", List.of(step2, step1)), List.class);
        assertThat(reordered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reordered.getBody()).hasSize(2);

        ResponseEntity<Map> foreignReorder = call(bob, HttpMethod.PATCH,
            "/interview-steps/by-project/" + projectId + "/reorder",
            Map.of("stepIds", List.of(step1, step2)), Map.class);
        assertThat(foreignReorder.getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // Download .ics + Bob forbidden
        ResponseEntity<String> ics = call(alice, HttpMethod.GET,
            "/interview-steps/" + step1 + "/ics", null, String.class);
        assertThat(ics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ics.getBody()).contains("BEGIN:VCALENDAR", "BEGIN:VEVENT", "Call RH");

        ResponseEntity<String> foreignIcs = call(bob, HttpMethod.GET,
            "/interview-steps/" + step1 + "/ics", null, String.class);
        assertThat(foreignIcs.getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    @Test
    void simulatorSingleAndMultiYearProject() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("dailyRate", 650);
        input.put("billedDays", 200);
        input.put("legalStatus", "SASU");
        input.put("taxYear", 2026);
        input.put("householdParts", 1.0);
        input.put("salarySharePct", 50);

        ResponseEntity<Map> single = call(alice, HttpMethod.POST, "/simulators/simulate", input, Map.class);
        assertThat(single.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(single.getBody().get("annualRevenueHt")).isNotNull();
        assertThat(((Number) single.getBody().get("netImmediateCashAnnual")).doubleValue()).isPositive();

        Map<String, Object> step = Map.of("yearOffset", 1, "dailyRate", 700, "billedDays", 210);
        ResponseEntity<Map> projected = call(alice, HttpMethod.POST, "/simulators/project",
            Map.of("baseInput", input, "steps", List.of(step)), Map.class);
        assertThat(projected.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) projected.getBody().get("years")).isNotEmpty();
    }

    @Test
    void sourcesMergeBulkDeleteAndIsolation() {
        long id1 = idOf(call(alice, HttpMethod.POST, "/sources",
            Map.of("name", "Malt Direct", "type", "JOB_BOARD", "freelanceId", alice.freelanceId()), Map.class));
        long id2 = idOf(call(alice, HttpMethod.POST, "/sources",
            Map.of("name", "Malt Dup", "type", "JOB_BOARD", "freelanceId", alice.freelanceId()), Map.class));
        long id3 = idOf(call(alice, HttpMethod.POST, "/sources",
            Map.of("name", "Temp Board", "type", "JOB_BOARD", "freelanceId", alice.freelanceId()), Map.class));

        // Bob cannot merge Alice's sources
        ResponseEntity<Map> foreignMerge = call(bob, HttpMethod.POST,
            "/sources/" + id2 + "/merge", Map.of("targetId", id1), Map.class);
        assertThat(foreignMerge.getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // Alice merges s2 into s1
        ResponseEntity<Map> merged = call(alice, HttpMethod.POST,
            "/sources/" + id2 + "/merge", Map.of("targetId", id1), Map.class);
        assertThat(merged.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) merged.getBody().get("id")).longValue()).isEqualTo(id1);

        // Bob cannot bulk-delete Alice's sources
        ResponseEntity<Map> foreignBulk = call(bob, HttpMethod.POST,
            "/sources/bulk-delete", Map.of("ids", List.of(id3)), Map.class);
        assertThat(foreignBulk.getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        // Alice bulk-deletes s3
        ResponseEntity<Void> deleted = call(alice, HttpMethod.POST,
            "/sources/bulk-delete", Map.of("ids", List.of(id3)), Void.class);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void contactsWorkspaceImportScheduledRetryExpensesForwardingAndYearlyReviewPdf() {
        String csv = "First Name,Last Name,Email,Company\nClaire,Moreau,claire.moreau@acme.fr,Acme Import\n";
        ResponseEntity<Map> imported = call(alice, HttpMethod.POST,
            "/contacts/import/by-freelance/" + alice.freelanceId(),
            Map.of("content", csv, "defaultCity", "Lyon"), Map.class);
        assertThat(imported.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) imported.getBody().get("imported")).intValue()).isEqualTo(1);

        // Bob cannot import into Alice's workspace
        ResponseEntity<Map> foreignImport = call(bob, HttpMethod.POST,
            "/contacts/import/by-freelance/" + alice.freelanceId(),
            Map.of("content", csv), Map.class);
        assertThat(foreignImport.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Retrying a non-existent scheduled email returns 404
        ResponseEntity<Map> retryMissing = call(alice, HttpMethod.POST,
            "/contacts/emails/scheduled/999999/retry", Map.of(), Map.class);
        assertThat(retryMissing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Rotate email-to-expense forwarding address & dismiss non-existent forwarded receipt
        ResponseEntity<Map> firstAddr = call(alice, HttpMethod.GET,
            "/expenses/forwarding-address", null, Map.class);
        assertThat(firstAddr.getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> rotated = call(alice, HttpMethod.POST,
            "/expenses/forwarding-address/rotate", Map.of(), Map.class);
        assertThat(rotated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rotated.getBody().get("address")).isNotEqualTo(firstAddr.getBody().get("address"));

        ResponseEntity<Map> dismissMissing = call(alice, HttpMethod.POST,
            "/expenses/forwarded/999999/dismiss", Map.of(), Map.class);
        assertThat(dismissMissing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // YearlyReview PDF + Bob forbidden
        ResponseEntity<byte[]> pdf = call(alice, HttpMethod.GET,
            "/projects/review/" + alice.freelanceId() + "/pdf?year=2026&language=FR", null, byte[].class);
        assertThat(pdf.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pdf.getBody()).isNotEmpty();
        assertThat(new String(pdf.getBody(), 0, 4)).isEqualTo("%PDF");

        ResponseEntity<byte[]> foreignPdf = call(bob, HttpMethod.GET,
            "/projects/review/" + alice.freelanceId() + "/pdf?year=2026&language=EN", null, byte[].class);
        assertThat(foreignPdf.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Project match score + Bob forbidden
        long clientId = createClient(alice, "Match Corp");
        long projectId = createProject(alice, clientId, "Backend Java");
        ResponseEntity<Map> match = call(alice, HttpMethod.GET,
            "/projects/" + projectId + "/match", null, Map.class);
        assertThat(match.getStatusCode()).isIn(HttpStatus.OK, HttpStatus.NO_CONTENT);
        ResponseEntity<Map> foreignMatch = call(bob, HttpMethod.GET,
            "/projects/" + projectId + "/match", null, Map.class);
        assertThat(foreignMatch.getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    @Test
    void cvProfileRestoreCompanyLookupOffersDismissalsAndSkillAliases() {
        // Create CV profile, update to generate history revision, then restore
        Map<String, Object> createReq = new LinkedHashMap<>();
        createReq.put("name", "Backend Senior");
        createReq.put("language", "FR");
        createReq.put("headline", "Initial Headline");
        long profileId = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", createReq, Map.class));

        Map<String, Object> updateReq = new LinkedHashMap<>(createReq);
        updateReq.put("headline", "Updated Headline");
        ResponseEntity<Map> updated = call(alice, HttpMethod.PUT,
            "/users/cv-profiles/" + profileId, updateReq, Map.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().get("headline")).isEqualTo("Updated Headline");

        ResponseEntity<List> history = call(alice, HttpMethod.GET,
            "/users/cv-profiles/" + profileId + "/history", null, List.class);
        assertThat(history.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(history.getBody()).isNotEmpty();
        long revId = ((Number) ((Map<?, ?>) history.getBody().get(0)).get("id")).longValue();

        ResponseEntity<Map> restored = call(alice, HttpMethod.POST,
            "/users/cv-profiles/" + profileId + "/history/" + revId + "/restore", Map.of(), Map.class);
        assertThat(restored.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restored.getBody().get("headline")).isEqualTo("Initial Headline");

        // CompanyReputation lookup (requires network membership)
        joinNetwork(alice, "alook");
        ResponseEntity<Map> lookup = call(alice, HttpMethod.GET,
            "/network/companies/lookup?name=Acme", null, Map.class);
        assertThat(lookup.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Offer suggestion dismissals (publishers + hidden words) & skill aliases
        ResponseEntity<Void> dismissPub = call(alice, HttpMethod.POST,
            "/offers/blocked-publishers/suggestions/dismiss", Map.of("name", "NoisyESN"), Void.class);
        assertThat(dismissPub.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<Void> dismissWord = call(alice, HttpMethod.POST,
            "/offers/hidden-words/suggestions/dismiss", Map.of("word", "cobol"), Void.class);
        assertThat(dismissWord.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<Map> aliases = call(alice, HttpMethod.GET, "/skills/aliases", null, Map.class);
        assertThat(aliases.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(aliases.getBody()).isNotEmpty();
    }

    @Test
    void networkPostPreviewPollCloseSavedDocsDismissalsEventCommentDeleteAndPublicStatuses() {
        joinNetwork(alice, "ap8");
        joinNetwork(bob, "bp8");

        // Create poll post, dismiss preview, close poll early, fetch saved documents, clear for-you dismissals
        NetworkDtos.NewPost pollReq = new NetworkDtos.NewPost(
            "Quel framework preferez-vous cette annee ?", NetworkPostKind.POLL, null,
            new NetworkDtos.NewPoll(List.of("Option A", "Option B"), 7), null);
        long postId = idOf(call(alice, HttpMethod.POST, "/network/posts", pollReq, Map.class));

        ResponseEntity<Map> noPreview = call(alice, HttpMethod.DELETE,
            "/network/posts/" + postId + "/preview", null, Map.class);
        assertThat(noPreview.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> closedPoll = call(alice, HttpMethod.POST,
            "/network/posts/" + postId + "/poll/close", Map.of(), Map.class);
        assertThat(closedPoll.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> savedDocs = call(alice, HttpMethod.GET,
            "/network/bookmarks/documents", null, Map.class);
        assertThat(savedDocs.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(savedDocs.getBody()).containsKey("documents");

        ResponseEntity<Void> clearedDismissals = call(alice, HttpMethod.DELETE,
            "/network/feed/for-you/dismissals", null, Void.class);
        assertThat(clearedDismissals.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // Network invitation resend (non-existent returns 404)
        ResponseEntity<Map> resendMissing = call(alice, HttpMethod.POST,
            "/network/invitations/999999/resend", Map.of(), Map.class);
        assertThat(resendMissing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Network meetup event + comment + comment delete
        NetworkMeetupDtos.NewMeetup eventReq = new NetworkMeetupDtos.NewMeetup(
            "Meetup Java Paris", "Discussion architecture", LocalDateTime.now().plusDays(10),
            LocalDateTime.now().plusDays(10).plusHours(2), true, null, "https://meet.example.com/java",
            List.of("java"), null);
        long eventId = idOf(call(alice, HttpMethod.POST, "/network/events", eventReq, Map.class));

        long commentId = idOf(call(bob, HttpMethod.POST, "/network/events/" + eventId + "/comments",
            new NetworkMeetupDtos.NewComment("Super initiative !"), Map.class));

        ResponseEntity<Void> deletedComment = call(bob, HttpMethod.DELETE,
            "/network/events/" + eventId + "/comments/" + commentId, null, Void.class);
        assertThat(deletedComment.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // Public unsubscribe status endpoints (valid token via X-Email-Token)
        User u = users.findByEmail(aliceEmail).orElseThrow();
        String msgTok = "msg-tok-" + UUID.randomUUID();
        String digestTok = "dig-tok-" + UUID.randomUUID();
        u.setMessageEmailToken(msgTok);
        u.setWeeklyDigestToken(digestTok);
        users.saveAndFlush(u);

        for (String[] pair : new String[][] {
            {"/public/network-messages/status", msgTok},
            {"/public/network-notifications/status", msgTok},
            {"/public/weekly-digest/status", digestTok}
        }) {
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Email-Token", pair[1]);
            ResponseEntity<Map> statusResp = exchange(pair[0], HttpMethod.GET, new HttpEntity<>(headers), Map.class);
            assertThat(statusResp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(statusResp.getBody()).containsKey("subscribed");
        }
    }
}
