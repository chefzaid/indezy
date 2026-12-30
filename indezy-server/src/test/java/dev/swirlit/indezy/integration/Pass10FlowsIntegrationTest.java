package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Pass 10 HTTP integration suite verifying optimistic-locking {@code 409 Conflict} and flushed
 * {@code @Version} advancement across {@code NetworkPost}, {@code NetworkMessage},
 * {@code NetworkConversation}, {@code NetworkReview}, and {@code SupportService}.
 */
@TestPropertySource(properties = {
    "indezy.admin.emails=" + Pass10FlowsIntegrationTest.ADMIN_EMAIL,
    "indezy.mail.resend-api-key=re_test_pass10",
    "indezy.mail.from=noreply@indezy.test"
})
class Pass10FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    static final String ADMIN_EMAIL = "pass10.admin@example.com";
    private static final NetworkDtos.Fields ALL_FIELDS = new NetworkDtos.Fields(true, true, true, true, true, true, false);

    @MockitoBean
    private ResendMailer mailer;

    @Autowired
    private UserRepository users;

    @BeforeEach
    void configureMailer() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenReturn("resend-id-pass10");
    }

    private String joinNetwork(Account account, String prefix) {
        String handle = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ResponseEntity<Map> resp = call(account, HttpMethod.PUT, "/network/membership",
            new NetworkDtos.Join(handle, ALL_FIELDS, null), Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return handle;
    }

    private static long versionOf(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Object v = response.getBody().get("version");
        assertThat(v).isInstanceOf(Number.class);
        return ((Number) v).longValue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void networkPostMessageConversationAndReviewEnforceOptimisticLockingAndFlushVersion() {
        String aliceHandle = joinNetwork(alice, "p10a");
        String bobHandle = joinNetwork(bob, "p10b");

        // 1) NetworkPost: edit + repostsOff advance @Version; stale version returns 409 Conflict
        ResponseEntity<Map> createdPost = call(alice, HttpMethod.POST, "/network/posts",
            Map.of("text", "Pass 10 initial post for optimistic locking verification"), Map.class);
        assertThat(createdPost.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long postId = idOf(createdPost);
        long postV0 = versionOf(createdPost);

        ResponseEntity<Map> repostsOff = call(alice, HttpMethod.PUT,
            "/network/posts/" + postId + "/reposts-off?off=true", null, Map.class);
        assertThat(repostsOff.getStatusCode()).isEqualTo(HttpStatus.OK);
        long postV1 = versionOf(repostsOff);
        assertThat(postV1).isGreaterThan(postV0);

        ResponseEntity<Map> stalePostEdit = call(alice, HttpMethod.PUT, "/network/posts/" + postId,
            Map.of("text", "Stale edit must fail", "version", postV0), Map.class);
        assertThat(stalePostEdit.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> freshPostEdit = call(alice, HttpMethod.PUT, "/network/posts/" + postId,
            Map.of("text", "Fresh edit with current version succeeds", "version", postV1), Map.class);
        assertThat(freshPostEdit.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(versionOf(freshPostEdit)).isGreaterThan(postV1);

        // 2) NetworkConversation (group rename) & NetworkMessage (edit): stale version -> 409, fresh -> 200
        assertThat(call(bob, HttpMethod.PUT, "/network/members/" + aliceHandle + "/follow", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> group = call(alice, HttpMethod.POST, "/network/groups",
            Map.of("title", "Pass 10 Squad", "handles", List.of(bobHandle)), Map.class);
        assertThat(group.getStatusCode()).isEqualTo(HttpStatus.OK);
        long groupId = ((Number) group.getBody().get("id")).longValue();
        long groupV0 = versionOf(group);

        ResponseEntity<Map> renamed1 = call(alice, HttpMethod.PUT, "/network/groups/" + groupId + "/title",
            Map.of("title", "Pass 10 Squad v2", "version", groupV0), Map.class);
        assertThat(renamed1.getStatusCode()).isEqualTo(HttpStatus.OK);
        long groupV1 = versionOf(renamed1);
        assertThat(groupV1).isGreaterThan(groupV0);

        ResponseEntity<Map> staleRename = call(alice, HttpMethod.PUT, "/network/groups/" + groupId + "/title",
            Map.of("title", "Stale rename", "version", groupV0), Map.class);
        assertThat(staleRename.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> sentMsg = call(alice, HttpMethod.POST, "/network/conversations/" + groupId + "/messages",
            Map.of("text", "Original message body"), Map.class);
        assertThat(sentMsg.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long msgId = idOf(sentMsg);
        long msgV0 = versionOf(sentMsg);

        ResponseEntity<Map> editedMsg1 = call(alice, HttpMethod.PUT, "/network/messages/" + msgId,
            Map.of("text", "Edited message v2", "version", msgV0), Map.class);
        assertThat(editedMsg1.getStatusCode()).isEqualTo(HttpStatus.OK);
        long msgV1 = versionOf(editedMsg1);
        assertThat(msgV1).isGreaterThan(msgV0);

        ResponseEntity<Map> staleMsgEdit = call(alice, HttpMethod.PUT, "/network/messages/" + msgId,
            Map.of("text", "Stale message edit", "version", msgV0), Map.class);
        assertThat(staleMsgEdit.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map> deletedMsg = call(alice, HttpMethod.DELETE, "/network/messages/" + msgId, null, Map.class);
        assertThat(deletedMsg.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(versionOf(deletedMsg)).isGreaterThan(msgV1);

        // 3) NetworkReview.write: stale version returns 409, fresh version updates cleanly
        long clientId = idOf(call(alice, HttpMethod.POST, "/clients", Map.of(
            "companyName", "Review Version Corp",
            "freelanceId", alice.freelanceId(),
            "address", "5 Rue Royale",
            "city", "Paris",
            "isFinal", true
        ), Map.class));
        Map<String, Object> wonProject = new LinkedHashMap<>();
        wonProject.put("role", "Staff Engineer");
        wonProject.put("dailyRate", 750);
        wonProject.put("status", "WON");
        wonProject.put("freelanceId", alice.freelanceId());
        wonProject.put("clientId", clientId);
        assertThat(call(alice, HttpMethod.POST, "/projects", wonProject, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map> firstReview = call(alice, HttpMethod.PUT, "/network/reviews/client/" + clientId, Map.of(
            "track", "MISSION",
            "paymentRating", 5,
            "processRating", 4,
            "rateRating", 4,
            "text", "Clear scope, on-time payments, and collaborative engineering team."
        ), Map.class);
        assertThat(firstReview.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> mine0 = (Map<String, Object>) firstReview.getBody().get("mine");
        assertThat(mine0).isNotNull();
        long reviewV0 = ((Number) mine0.get("version")).longValue();

        ResponseEntity<Map> updatedReview = call(alice, HttpMethod.PUT, "/network/reviews/client/" + clientId, Map.of(
            "track", "MISSION",
            "paymentRating", 5,
            "processRating", 5,
            "rateRating", 5,
            "text", "Updated review: smooth renewal and excellent autonomy throughout.",
            "version", reviewV0
        ), Map.class);
        assertThat(updatedReview.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> mine1 = (Map<String, Object>) updatedReview.getBody().get("mine");
        long reviewV1 = ((Number) mine1.get("version")).longValue();
        assertThat(reviewV1).isGreaterThan(reviewV0);

        ResponseEntity<Map> staleReview = call(alice, HttpMethod.PUT, "/network/reviews/client/" + clientId, Map.of(
            "track", "MISSION",
            "paymentRating", 2,
            "processRating", 2,
            "rateRating", 2,
            "text", "Stale review overwrite that must be rejected with conflict.",
            "version", reviewV0
        ), Map.class);
        assertThat(staleReview.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void supportRequestLifecycleEnforcesOptimisticLockingAcrossReplyAnswerCloseReopenAndResolve() {
        Account admin = registerAs(ADMIN_EMAIL);
        User adminUser = users.findByEmail(ADMIN_EMAIL).orElseThrow();
        assertThat(adminUser.getEmail()).isEqualTo(ADMIN_EMAIL);

        ResponseEntity<Map> created = call(alice, HttpMethod.POST, "/support/requests", Map.of(
            "kind", "PROBLEM",
            "subject", "Pass 10 Support Locking",
            "description", "Verifying optimistic locking on every support request mutation."
        ), Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long reqId = idOf(created);
        long v0 = versionOf(created);

        // Admin answer advances version; stale version returns 409
        ResponseEntity<Map> answered = call(admin, HttpMethod.PUT, "/admin/support/requests/" + reqId,
            Map.of("answer", "Investigating this now.", "close", false, "version", v0), Map.class);
        assertThat(answered.getStatusCode()).isEqualTo(HttpStatus.OK);
        long v1 = versionOf(answered);
        assertThat(v1).isGreaterThan(v0);

        assertThat(call(admin, HttpMethod.PUT, "/admin/support/requests/" + reqId,
            Map.of("answer", "Stale admin answer", "close", false, "version", v0), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Member reply with stale version -> 409; fresh version -> 200
        assertThat(call(alice, HttpMethod.POST, "/support/requests/" + reqId + "/reply",
            Map.of("body", "Stale member reply", "version", v0), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> replied = call(alice, HttpMethod.POST, "/support/requests/" + reqId + "/reply",
            Map.of("body", "Thanks for the fast update!", "version", v1), Map.class);
        assertThat(replied.getStatusCode()).isEqualTo(HttpStatus.OK);
        long v2 = versionOf(replied);
        assertThat(v2).isGreaterThan(v1);

        // Admin close with stale version -> 409; fresh -> 200
        assertThat(call(admin, HttpMethod.POST, "/admin/support/requests/" + reqId + "/close?version=" + v0, null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> closed = call(admin, HttpMethod.POST, "/admin/support/requests/" + reqId + "/close?version=" + v2,
            null, Map.class);
        assertThat(closed.getStatusCode()).isEqualTo(HttpStatus.OK);
        long v3 = versionOf(closed);
        assertThat(v3).isGreaterThan(v2);

        // Admin reopen with stale version -> 409; fresh -> 200
        assertThat(call(admin, HttpMethod.POST, "/admin/support/requests/" + reqId + "/reopen?version=" + v2, null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> reopened = call(admin, HttpMethod.POST, "/admin/support/requests/" + reqId + "/reopen?version=" + v3,
            null, Map.class);
        assertThat(reopened.getStatusCode()).isEqualTo(HttpStatus.OK);
        long v4 = versionOf(reopened);
        assertThat(v4).isGreaterThan(v3);

        // Member resolve with stale version -> 409; fresh -> 200
        assertThat(call(alice, HttpMethod.POST, "/support/requests/" + reqId + "/resolve?version=" + v3, null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<Map> resolved = call(alice, HttpMethod.POST, "/support/requests/" + reqId + "/resolve?version=" + v4,
            null, Map.class);
        assertThat(resolved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(versionOf(resolved)).isGreaterThan(v4);
    }
}
