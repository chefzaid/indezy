package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.MissionLogEntry;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.MissionLogEntryRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.account.AccountPurge;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 21 HTTP & JPA integration suite verifying the P0 {@link AccountPurge} subcontractor-cleanup
 * ordering fix (when {@code network_members.id != users.id}), Pass 21 {@code @Version} 409 contracts,
 * validation bounds, and the 6 Pass 21 N+1 / {@code @EntityGraph} repository queries.
 */
class Pass21FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private UserRepository users;

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ContactRepository contacts;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ProjectSubcontractorRepository subcontractors;

    @Autowired
    private NetworkMemberRepository networkMembers;

    @Autowired
    private CvProfileRepository cvProfiles;

    @Autowired
    private MissionLogEntryRepository missionLogs;

    @Autowired
    private ContactInteractionRepository contactInteractions;

    @Autowired
    private ActivityReportRepository activityReports;

    @Autowired
    private AccountPurge accountPurge;

    @Test
    @SuppressWarnings("unchecked")
    void accountPurgeClearsSubcontractorMemberIdBeforeDeletingNetworkMember() {
        Map<String, Object> fields = Map.of(
            "photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", true);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep21purge", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "bobp21purge", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        Long bobUserId = users.findByEmail(bobEmail).orElseThrow().getId();
        NetworkMember bobMember = networkMembers.findByUserId(bobUserId).orElseThrow();

        // Create a subcontractor row on Alice's project pointing specifically to Bob's network_members.id
        Freelance aliceWs = freelances.findById(alice.freelanceId()).orElseThrow();
        Client aliceClient = clients.findById(aliceClientId).orElseThrow();
        Project project = new Project();
        project.setFreelance(aliceWs);
        project.setClient(aliceClient);
        project.setRole("Pass21 Subcontracted Mission");
        project.setDailyRate(750);
        project.setStatus(ProjectStatus.WON);
        project = projects.saveAndFlush(project);

        ProjectSubcontractor sub = new ProjectSubcontractor();
        sub.setProject(project);
        sub.setFreelanceId(alice.freelanceId());
        sub.setPartnerName("Bob Partner");
        sub.setNetworkMemberId(bobMember.getId());
        sub = subcontractors.saveAndFlush(sub);

        assertThat(accountPurge.purge(bobUserId)).isPositive();

        // Subcontractor row on Alice's project must survive with network_member_id cleared to NULL
        ProjectSubcontractor reloaded = subcontractors.findById(sub.getId()).orElseThrow();
        assertThat(reloaded.getNetworkMemberId()).isNull();
        assertThat(networkMembers.findByUserId(bobUserId)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass21WorkspaceAndAccountEndpointsEnforceVersionLocks() {
        // 1. AI status exposes userVersion; BYOK mutations & CV profile approve reject stale version 409
        ResponseEntity<Map> aiStatus = call(alice, HttpMethod.GET, "/ai/status", null, Map.class);
        assertThat(aiStatus.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(aiStatus.getBody().get("userVersion")).isNotNull();

        assertThat(call(alice, HttpMethod.PUT, "/ai/key",
            Map.of("apiKey", "sk-ant-testkey1234567890", "version", 999), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/ai/key/models",
            Map.of("models", Map.of(), "version", 999), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/ai/key?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/ai/cv/profile",
            Map.of("headline", "Updated", "positions", List.of(), "version", 999), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 2. Calendar feed-token returns token + version and renew rejects stale 409
        ResponseEntity<Map> feedTok = call(alice, HttpMethod.GET, "/calendar/feed-token", null, Map.class);
        assertThat(feedTok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(feedTok.getBody().get("token")).isNotNull();
        assertThat(feedTok.getBody().get("version")).isNotNull();
        long wsVersion = ((Number) feedTok.getBody().get("version")).longValue();
        ResponseEntity<Map> renewed = call(alice, HttpMethod.POST, "/calendar/feed-token/renew?version=" + wsVersion, null, Map.class);
        assertThat(renewed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) renewed.getBody().get("version")).longValue()).isGreaterThan(wsVersion);
        assertThat(call(alice, HttpMethod.POST, "/calendar/feed-token/renew?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 3. ContactRelation exposes version and rejects stale update with 409
        ResponseEntity<Map> c1 = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Rel", "lastName", "One", "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class);
        ResponseEntity<Map> c2 = call(alice, HttpMethod.POST, "/contacts",
            Map.of("firstName", "Rel", "lastName", "Two", "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class);
        long c1Id = idOf(c1);
        long c2Id = idOf(c2);
        ResponseEntity<Map> linked = call(alice, HttpMethod.PUT, "/contacts/" + c1Id + "/relations",
            Map.of("otherId", c2Id, "note", "Peers"), Map.class);
        assertThat(linked.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(linked.getBody().get("version")).isNotNull();
        assertThat(call(alice, HttpMethod.PUT, "/contacts/" + c1Id + "/relations",
            Map.of("otherId", c2Id, "note", "Updated", "version", 999), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 4. Billing remove endpoints & User 2FA/password reject stale version with 409
        for (String path : List.of("/users/billing/logo", "/users/billing/font",
                "/users/billing/letterhead", "/users/billing/quote-terms-file")) {
            assertThat(call(alice, HttpMethod.DELETE, path + "?version=999", null, Map.class)
                .getStatusCode()).as("DELETE %s", path).isEqualTo(HttpStatus.CONFLICT);
        }
        assertThat(call(alice, HttpMethod.POST, "/users/security/2fa/enable?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/users/security/2fa/verify",
            Map.of("code", "123456", "version", 999), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/users/change-password",
            Map.of("currentPassword", PASSWORD, "newPassword", "NewPassword123!",
                "confirmPassword", "NewPassword123!", "version", 999), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 5. Voice capture commit rejects stale projectVersion when updating an existing project
        ResponseEntity<Map> createdProject = call(alice, HttpMethod.POST, "/projects",
            Map.of("role", "Pass21 Voice", "dailyRate", 600, "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class);
        long projectId = idOf(createdProject);
        assertThat(call(alice, HttpMethod.POST, "/crm/capture-commit?projectVersion=999",
            Map.of("includeClient", false, "companyIsFinal", false, "includeContact", false, "includeProject", true,
                "existingProjectId", projectId, "dailyRate", 700, "logInteraction", false), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass21NetworkRequestsAndReactionEnforceVersionLocks() {
        Map<String, Object> fields = Map.of(
            "photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", true);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep21net", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "bobp21net", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Private follow request rejects stale version with 409
        assertThat(call(alice, HttpMethod.PUT, "/network/membership/private?private=true", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.PUT, "/network/members/alicep21net/follow", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.PUT, "/network/follow-requests/bobp21net?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/network/follow-requests/bobp21net", null, List.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);

        // Private community join request rejects stale version with 409
        ResponseEntity<Map> comm = call(alice, HttpMethod.POST, "/network/communities",
            Map.of("name", "Pass21 Private Club", "privateCommunity", true), Map.class);
        String slug = (String) comm.getBody().get("slug");
        assertThat(call(bob, HttpMethod.PUT, "/network/communities/" + slug + "/membership", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.PUT, "/network/communities/" + slug + "/requests/bobp21net?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/network/communities/" + slug + "/requests/bobp21net?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Message reaction rejects stale message version with 409
        assertThat(call(alice, HttpMethod.PUT, "/network/members/bobp21net/follow", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> conv = call(alice, HttpMethod.POST, "/network/conversations",
            Map.of("handle", "bobp21net"), Map.class);
        assertThat(conv.getStatusCode()).isEqualTo(HttpStatus.OK);
        long convId = ((Number) conv.getBody().get("id")).longValue();
        ResponseEntity<Map> msg = call(alice, HttpMethod.POST, "/network/conversations/" + convId + "/messages",
            Map.of("text", "Hello Pass 21"), Map.class);
        long msgId = idOf(msg);
        assertThat(call(bob, HttpMethod.PUT, "/network/messages/" + msgId + "/reaction?reaction=LIKE&version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(bob, HttpMethod.DELETE, "/network/messages/" + msgId + "/reaction?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void pass21ValidationBoundsAndBatchedEntityGraphQueries() {
        // 1. AuthController SSO header size bounds -> 400
        HttpHeaders bigTokenHeaders = new HttpHeaders();
        bigTokenHeaders.set("X-Auth-Request-Access-Token", "x".repeat(8193));
        assertThat(exchange("/auth/sso", HttpMethod.GET, new HttpEntity<>(null, bigTokenHeaders), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        HttpHeaders bigRequestedWith = new HttpHeaders();
        bigRequestedWith.set("X-Requested-With", "r".repeat(101));
        assertThat(exchange("/auth/sso/restore", HttpMethod.POST, new HttpEntity<>(null, bigRequestedWith), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 2. Integer / decimal / pagination bounds -> 400
        assertThat(call(alice, HttpMethod.GET, "/simulators/parameters/1999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/simulators/parameters/2200", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/quotes/1/extend?validityDays=0", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/quotes/1/extend?validityDays=400", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/quotes?page=-1", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/quotes?size=201", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/companies?maxPaymentDays=-1", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/companies?minRating=6.0", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.PUT, "/network/posts/1/vote?choice=-1", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.PUT, "/network/posts/1/vote?choice=11", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 3. Pass 21 N+1 / @EntityGraph queries work end-to-end against Hibernate/H2
        Freelance ws = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = clients.findById(aliceClientId).orElseThrow();
        Contact contact = new Contact();
        contact.setFreelance(ws);
        contact.setClient(client);
        contact.setFirstName("Query");
        contact.setLastName("Check");
        contact = contacts.saveAndFlush(contact);

        Contact fetched = contacts.findWithClientById(contact.getId()).orElseThrow();
        assertThat(fetched.getClient().getCompanyName()).isEqualTo(client.getCompanyName());

        CvProfile profile = new CvProfile();
        profile.setFreelanceId(alice.freelanceId());
        profile.setName("Backend Profile");
        profile = cvProfiles.saveAndFlush(profile);
        assertThat(cvProfiles.findIdsByFreelanceIdAndIdIn(alice.freelanceId(), List.of(profile.getId(), 999999L)))
            .containsExactly(profile.getId());

        Project p = new Project();
        p.setFreelance(ws);
        p.setClient(client);
        p.setRole("Validator Check");
        p.setDailyRate(650);
        p.setActivityValidator(contact);
        p = projects.saveAndFlush(p);
        assertThat(projects.findByActivityValidatorIdOrSecondaryActivityValidatorId(contact.getId(), contact.getId()))
            .extracting(Project::getId).contains(p.getId());

        MissionLogEntry entry = new MissionLogEntry();
        entry.setProject(p);
        entry.setFreelance(ws);
        entry.setWeekStart(LocalDate.of(2026, 6, 1));
        entry.setSummary("Delivered API");
        entry.setIncludeInCra(true);
        missionLogs.saveAndFlush(entry);
        assertThat(missionLogs.findForCraMonth(p.getId(), LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30)))
            .hasSize(1);

        assertThat(contactInteractions.findByEmailToken("missing-tok")).isEmpty();
        assertThat(contactInteractions.findByObjectionToken("missing-tok")).isEmpty();
        assertThat(contactInteractions.findByReplyToken("missing-tok")).isEmpty();
        assertThat(activityReports.findByValidationTokenHash("missing-hash")).isEmpty();
    }
}
