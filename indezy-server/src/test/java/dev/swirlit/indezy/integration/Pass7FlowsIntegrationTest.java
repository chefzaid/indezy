package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.ai.KeptCvAiService;
import dev.swirlit.indezy.ai.KeptCvController;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.NetworkCommunityDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.dto.SavedOfferSearchDto;
import dev.swirlit.indezy.dto.SavedOfferSearchRequest;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierStyle;
import dev.swirlit.indezy.model.enums.SavedSearchEmails;
import dev.swirlit.indezy.pdf.DocxParagraphs;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 7 HTTP integration tests covering previously zero-HTTP-coverage controllers and endpoints:
 * KeptCvController (.docx rewriting + workspace isolation), AdminController security interventions
 * (force sign-out revoking live JWTs, reset 2FA, non-admin 403), unsubscribe-all across all 5 controllers,
 * community bans & admin sanctions, scheduled campaign cancellation, push test & test-digest,
 * closest-to-project CV profile, and autopilot packs/by-offer.
 */
@TestPropertySource(properties = "indezy.admin.emails=" + AdminIntegrationTest.CHIEF)
class Pass7FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    private static final NetworkDtos.Fields ALL_FIELDS = new NetworkDtos.Fields(true, true, true, true, true, true, false);

    @Autowired
    private UserRepository users;
    @Autowired
    private NetworkMemberRepository networkMembers;
    @Autowired
    private SavedOfferSearchRepository savedSearches;

    private Long userIdOf(String email) {
        return users.findByEmail(email).orElseThrow().getId();
    }

    private Account adminAccount() {
        LoginRequest req = new LoginRequest();
        req.setEmail(AdminIntegrationTest.CHIEF);
        req.setPassword(PASSWORD);
        ResponseEntity<Map> login = post("/auth/login", req);
        if (login.getStatusCode() != HttpStatus.OK) {
            registerAs(AdminIntegrationTest.CHIEF);
            login = post("/auth/login", req);
        }
        Map<?, ?> user = (Map<?, ?>) login.getBody().get("user");
        return new Account((String) login.getBody().get("token"), ((Number) user.get("id")).longValue());
    }

    private byte[] minimalDocx(String paragraphText) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                "</Types>").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
                "<w:p><w:r><w:t>" + paragraphText + "</w:t></w:r></w:p></w:body></w:document>")
                .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    private HttpEntity<MultiValueMap<String, Object>> multipartDocx(Account account, byte[] docxBytes) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(docxBytes) {
            @Override
            public String getFilename() {
                return "mon-cv.docx";
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(account.token());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return new HttpEntity<>(body, headers);
    }

    @Test
    void keptCvDocxRewritesParagraphsAndEnforcesProjectWorkspaceIsolation() throws Exception {
        String original = "Architecte Java Spring Boot senior.";
        byte[] docx = minimalDocx(original);
        ResponseEntity<Map> uploaded = exchange("/users/cv", HttpMethod.POST, multipartDocx(alice, docx), Map.class);
        assertThat(uploaded.getStatusCode().is2xxSuccessful()).isTrue();

        // Rewrite paragraph 0 in place without requiring external AI
        KeptCvController.KeptRequest keptReq = new KeptCvController.KeptRequest(
            List.of(new KeptCvAiService.Kept(0, original, "Staff Engineer Java 25 et Kubernetes.")));
        ResponseEntity<byte[]> rewritten = call(alice, HttpMethod.POST, "/ai/kept-cv/docx", keptReq, byte[].class);
        assertThat(rewritten.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rewritten.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(DocxParagraphs.read(rewritten.getBody()).getFirst()).contains("Staff Engineer Java 25");

        // Cross-workspace isolation: Alice cannot review Bob's opportunity via KeptCvController
        long bobClientId = idOf(call(bob, HttpMethod.POST, "/clients",
            Map.of("companyName", "Bob Corp", "city", "Lyon", "isFinal", true, "freelanceId", bob.freelanceId()), Map.class));
        long bobProjectId = idOf(call(bob, HttpMethod.POST, "/projects",
            Map.of("role", "Bob Secret Mission", "dailyRate", 600, "status", "CONTACT",
                "clientId", bobClientId, "freelanceId", bob.freelanceId()), Map.class));
        ResponseEntity<String> crossTenant = call(alice, HttpMethod.POST,
            "/ai/kept-cv/projects/" + bobProjectId + "/review", null, String.class);
        assertThat(crossTenant.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // AI-backed endpoints without configured Anthropic key reject cleanly (409) instead of 500
        ResponseEntity<String> postingReview = call(alice, HttpMethod.POST, "/ai/kept-cv/posting/review",
            Map.of("text", "Recherche Architecte Java Spring Boot pour mission 12 mois à Paris."), String.class);
        assertThat(postingReview.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<String> positioningReview = call(alice, HttpMethod.POST, "/ai/kept-cv/positioning/review",
            Map.of("positioning", "Staff Java Architect"), String.class);
        assertThat(positioningReview.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<String> translate = call(alice, HttpMethod.POST, "/ai/kept-cv/translate?language=EN", null, String.class);
        assertThat(translate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void adminSecurityInterventionsEnforceAdminRoleAndRevokeSessionsAndTwoFactor() {
        Account admin = adminAccount();
        Long bobUserId = userIdOf(bobEmail);

        // Non-admin is refused with 403 on all security intervention & sanction routes
        assertThat(call(alice, HttpMethod.POST, "/admin/accounts/" + bobUserId + "/sign-out", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(alice, HttpMethod.POST, "/admin/accounts/" + bobUserId + "/reset-2fa", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(alice, HttpMethod.POST, "/admin/accounts/" + bobUserId + "/resend-verification", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(alice, HttpMethod.GET, "/admin/network/sanctioned", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);

        // Seed 2FA state on Bob and verify admin resets it
        User bobEntity = users.findById(bobUserId).orElseThrow();
        bobEntity.setTwoFactorEnabled(true);
        bobEntity.setTwoFactorSecret("JBSWY3DPEHPK3PXP");
        bobEntity.setTwoFactorRecoveryCodes("hash1");
        users.saveAndFlush(bobEntity);

        ResponseEntity<Map> reset2fa = call(admin, HttpMethod.POST, "/admin/accounts/" + bobUserId + "/reset-2fa", null, Map.class);
        assertThat(reset2fa.getStatusCode()).isEqualTo(HttpStatus.OK);
        User afterReset = users.findById(bobUserId).orElseThrow();
        assertThat(afterReset.getTwoFactorEnabled()).isFalse();
        assertThat(afterReset.getTwoFactorSecret()).isNull();

        // Verify Bob's session works before force sign-out, then returns 401 after admin force sign-out
        assertThat(call(bob, HttpMethod.GET, "/users/profile", null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> signedOut = call(admin, HttpMethod.POST, "/admin/accounts/" + bobUserId + "/sign-out", null, Map.class);
        assertThat(signedOut.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.GET, "/users/profile", null, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Status filter query on /admin/accounts
        ResponseEntity<Map> activeAccounts = call(admin, HttpMethod.GET, "/admin/accounts?status=ACTIVE", null, Map.class);
        assertThat(activeAccounts.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(activeAccounts.getBody()).containsKey("accounts");
    }

    @Test
    void communityBansAndAdminSanctionsLifecycleWorkEndToEnd() {
        Account admin = adminAccount();
        Long bobUserId = userIdOf(bobEmail);
        String aliceHandle = "al" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String bobHandle = "bo" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership", new NetworkDtos.Join(aliceHandle, ALL_FIELDS, null), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.PUT, "/network/membership", new NetworkDtos.Join(bobHandle, ALL_FIELDS, null), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        // Alice creates a community, Bob joins, Alice bans Bob, lists banned, and unbans Bob
        ResponseEntity<NetworkCommunityDtos.Community> created = call(alice, HttpMethod.POST, "/network/communities",
            new NetworkCommunityDtos.NewCommunity("Pass7 Community " + aliceHandle, "Desc", false), NetworkCommunityDtos.Community.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String slug = created.getBody().slug();

        assertThat(call(bob, HttpMethod.PUT, "/network/communities/" + slug + "/membership", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.DELETE, "/network/communities/" + slug + "/members/" + bobHandle, null, Void.class)
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<List> banned = call(alice, HttpMethod.GET, "/network/communities/" + slug + "/banned", null, List.class);
        assertThat(banned.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(banned.getBody()).hasSize(1);

        ResponseEntity<List> afterUnban = call(alice, HttpMethod.DELETE,
            "/network/communities/" + slug + "/banned/" + bobHandle, null, List.class);
        assertThat(afterUnban.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(afterUnban.getBody()).isEmpty();

        // Admin sanctions list + lift sanction
        NetworkMember bobMember = networkMembers.findByUserId(bobUserId).orElseThrow();
        bobMember.setSuspendedUntil(Instant.now().plusSeconds(3600));
        networkMembers.saveAndFlush(bobMember);

        ResponseEntity<List> sanctioned = call(admin, HttpMethod.GET, "/admin/network/sanctioned", null, List.class);
        assertThat(sanctioned.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sanctioned.getBody()).isNotEmpty();

        ResponseEntity<List> lifted = call(admin, HttpMethod.DELETE, "/admin/network/sanctioned/" + bobUserId, null, List.class);
        assertThat(lifted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(networkMembers.findByUserId(bobUserId).orElseThrow().getSuspendedUntil()).isNull();
    }

    @Test
    void unsubscribeAllWorksAcrossAuthenticatedAndAllFourPublicControllers() {
        Long aliceUserId = userIdOf(aliceEmail);
        String aliceHandle = "un" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership", new NetworkDtos.Join(aliceHandle, ALL_FIELDS, null), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        // Create a saved search with email token + seed user digest/network email tokens
        OfferSearchRequest filters = new OfferSearchRequest();
        filters.setQ("java");
        ResponseEntity<SavedOfferSearchDto> saved = call(alice, HttpMethod.POST, "/offers/searches",
            new SavedOfferSearchRequest("Java Watch", filters), SavedOfferSearchDto.class);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        String digestToken = "dig-" + UUID.randomUUID();
        String savedToken = "sav-" + UUID.randomUUID();
        String msgToken = "msg-" + UUID.randomUUID();

        User user = users.findById(aliceUserId).orElseThrow();
        user.setWeeklyReports(true);
        user.setWeeklyDigestToken(digestToken);
        user.setMessageEmails(true);
        user.setMessageEmailToken(msgToken);
        users.saveAndFlush(user);

        SavedOfferSearch ss = savedSearches.findById(saved.getBody().getId()).orElseThrow();
        ss.setEmailFrequency(SavedSearchEmails.DAILY);
        ss.setEmailToken(savedToken);
        savedSearches.saveAndFlush(ss);

        NetworkMember member = networkMembers.findByUserId(aliceUserId).orElseThrow();
        member.setNotificationsEmailed("MENTION,COMMENT");
        networkMembers.saveAndFlush(member);

        // 1. Public weekly-digest unsubscribe-all
        HttpHeaders digHeaders = new HttpHeaders();
        digHeaders.set("X-Email-Token", digestToken);
        assertThat(exchange("/public/weekly-digest/unsubscribe-all", HttpMethod.POST, new HttpEntity<>(digHeaders), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(users.findById(aliceUserId).orElseThrow().getWeeklyReports()).isFalse();

        // 2. Public saved-search unsubscribe-all
        HttpHeaders savHeaders = new HttpHeaders();
        savHeaders.set("X-Email-Token", savedToken);
        assertThat(exchange("/public/saved-search-emails/unsubscribe-all", HttpMethod.POST, new HttpEntity<>(savHeaders), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(savedSearches.findById(ss.getId()).orElseThrow().getEmailFrequency()).isEqualTo(SavedSearchEmails.OFF);

        // 3. Public network-notifications unsubscribe-all
        HttpHeaders msgHeaders = new HttpHeaders();
        msgHeaders.set("X-Email-Token", msgToken);
        assertThat(exchange("/public/network-notifications/unsubscribe-all", HttpMethod.POST, new HttpEntity<>(msgHeaders), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        // 4. Public network-messages unsubscribe-all
        assertThat(exchange("/public/network-messages/unsubscribe-all", HttpMethod.POST, new HttpEntity<>(msgHeaders), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(users.findById(aliceUserId).orElseThrow().getMessageEmails()).isFalse();

        // 5. Authenticated /users/notifications/unsubscribe-all
        ResponseEntity<Map> authUnsub = call(alice, HttpMethod.POST, "/users/notifications/unsubscribe-all", null, Map.class);
        assertThat(authUnsub.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void coversClosestCvProfileToProjectAutopilotPackByOfferCampaignCancelPushAndTestDigest() {
        // 1. Project + closest CV profile matching tech stack
        long projectId = idOf(call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Lead Java Kafka", "techStack", "Java, Kafka, Spring Boot", "dailyRate", 700,
                "status", "CONTACT", "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class));

        // Without CV profiles -> 204 No Content
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/closest-to-project/" + projectId, null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        CvProfileDtos.Details profile1 = new CvProfileDtos.Details("Java Architect", DocumentLanguage.FR, "Architecte Java",
            "Expert Java Kafka", List.of("Java", "Kafka"), List.of(), List.of(), DossierStyle.CLASSIC, "#4f46e5",
            false, null, null, null, true, true, true, true);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles", profile1, CvProfileDtos.Profile.class).getStatusCode())
            .isEqualTo(HttpStatus.CREATED);

        ResponseEntity<CvProfileDtos.Profile> closest = call(alice, HttpMethod.GET,
            "/users/cv-profiles/closest-to-project/" + projectId, null, CvProfileDtos.Profile.class);
        assertThat(closest.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(closest.getBody().name()).isEqualTo("Java Architect");

        // Cross-workspace isolation on closest-to-project
        assertThat(call(bob, HttpMethod.GET, "/users/cv-profiles/closest-to-project/" + projectId, null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 2. Autopilot pack by offer (no pack -> 204)
        assertThat(call(alice, HttpMethod.GET, "/ai/autopilot/packs/by-offer/999999", null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // 3. Cancel scheduled campaign emails
        ResponseEntity<String> cancelCampaign = call(alice, HttpMethod.DELETE,
            "/contacts/emails/scheduled/campaign/999999", null, String.class);
        assertThat(cancelCampaign.getStatusCode().is2xxSuccessful()).isTrue();

        // 4. Push test & Test digest endpoints (without VAPID/Resend configured -> clean 409/204, never 500)
        ResponseEntity<String> pushTest = call(alice, HttpMethod.POST, "/push/test", null, String.class);
        assertThat(pushTest.getStatusCode().value()).isIn(204, 409);

        ResponseEntity<String> testDigest = call(alice, HttpMethod.POST, "/users/notifications/test-digest", null, String.class);
        assertThat(testDigest.getStatusCode().value()).isIn(204, 409);
    }
}
