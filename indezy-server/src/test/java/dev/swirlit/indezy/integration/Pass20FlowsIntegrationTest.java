package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.ContactPersonalDataDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkNotification;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.ContactPrivacyService;
import dev.swirlit.indezy.service.NetworkDataExport;
import dev.swirlit.indezy.service.UserDataExportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 20 HTTP & JPA integration suite verifying Pass 20 {@code @Version} 409 contracts,
 * {@code @Validated} & {@code @RequestHeader @Size(max = 200)} bounds, GDPR exports
 * ({@code networkNotifications} entity IDs, {@code communitiesCreated}, {@code validatorAssignments}),
 * and batched {@link ContactRepository#findByLowerEmailIn}.
 */
class Pass20FlowsIntegrationTest extends TwoAccountsIntegrationTest {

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
    private NetworkCommunityRepository communities;

    @Autowired
    private NetworkNotificationRepository notifications;

    @Autowired
    private NetworkDataExport networkDataExport;

    @Autowired
    private UserDataExportService userDataExportService;

    @Autowired
    private ContactPrivacyService contactPrivacyService;

    @Test
    @SuppressWarnings("unchecked")
    void pass20WorkspaceAndTokenEndpointsEnforceVersionLocks() {
        // 1. ExternalBenchmarks snapshot exposes version and rejects stale version with 409
        ResponseEntity<Map> createdClient = call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Pass20 Bench Co", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class);
        assertThat(createdClient.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long clientId = idOf(createdClient);

        ResponseEntity<Map> savedSnap = call(alice, HttpMethod.PUT, "/clients/" + clientId + "/external-benchmarks/snapshot",
            Map.of("source", "GLASSDOOR", "overallRating", new BigDecimal("4.1")), Map.class);
        assertThat(savedSnap.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Map<String, Object>) savedSnap.getBody().get("snapshot")).get("version")).isNotNull();

        ResponseEntity<Map> staleSnap = call(alice, HttpMethod.PUT, "/clients/" + clientId + "/external-benchmarks/snapshot",
            Map.of("source", "GLASSDOOR", "overallRating", new BigDecimal("4.2"), "version", 999), Map.class);
        assertThat(staleSnap.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 2. ApiToken list exposes version and revoke rejects stale version with 409
        ResponseEntity<Map> createdToken = call(alice, HttpMethod.POST, "/users/api-tokens",
            Map.of("name", "Pass20 Token"), Map.class);
        assertThat(createdToken.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long tokenId = ((Number) ((Map<String, Object>) createdToken.getBody().get("token")).get("id")).longValue();
        assertThat(call(alice, HttpMethod.DELETE, "/users/api-tokens/" + tokenId + "?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 3. Calendar renewFeedToken, InboxWatcher disable, RecurringExpense rotate, Push setEvents reject stale 409
        assertThat(call(alice, HttpMethod.POST, "/calendar/feed-token/renew?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/ai/inbox-watcher/address?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/expenses/forwarding-address/rotate?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/push/events?version=999", Map.of("INTERVIEWS", true), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pass20NetworkEndpointsEnforceVersionLocks() {
        Map<String, Object> fields = Map.of(
            "photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", true);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep20", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "bobp20", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Leave & verify reject stale member version
        assertThat(call(alice, HttpMethod.DELETE, "/network/membership?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/network/membership/verification?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Message delete rejects stale version
        call(bob, HttpMethod.PUT, "/network/members/alicep20/follow", null, Map.class);
        ResponseEntity<Map> conv = call(alice, HttpMethod.POST, "/network/conversations",
            Map.of("handle", "bobp20"), Map.class);
        long convId = ((Number) conv.getBody().get("id")).longValue();
        ResponseEntity<Map> msg = call(alice, HttpMethod.POST, "/network/conversations/" + convId + "/messages",
            Map.of("text", "Hello Pass 20"), Map.class);
        long msgId = idOf(msg);
        assertThat(call(alice, HttpMethod.DELETE, "/network/messages/" + msgId + "?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Group addMembers / removeMember reject stale version
        ResponseEntity<Map> group = call(alice, HttpMethod.POST, "/network/groups",
            Map.of("title", "Pass 20 Group", "handles", List.of("bobp20")), Map.class);
        assertThat(group.getStatusCode()).isEqualTo(HttpStatus.OK);
        long groupId = ((Number) group.getBody().get("id")).longValue();
        assertThat(call(alice, HttpMethod.DELETE, "/network/groups/" + groupId + "/members/bobp20?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Community removeMember rejects stale version
        ResponseEntity<Map> comm = call(alice, HttpMethod.POST, "/network/communities",
            Map.of("name", "Pass20 Comm " + System.nanoTime() % 100000), Map.class);
        assertThat(comm.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String slug = String.valueOf(comm.getBody().get("slug"));
        assertThat(call(bob, HttpMethod.PUT, "/network/communities/" + slug + "/membership", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(alice, HttpMethod.DELETE, "/network/communities/" + slug + "/members/bobp20?version=999", null, Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void pass20ValidationBoundsRejectOversizedKanbanListAndOversizedPublicTokenHeaders() {
        // @Validated + @Size(max = KANBAN_REORDER_MAX) on ProjectController.reorderKanbanColumn
        List<Long> tooMany = java.util.stream.LongStream.rangeClosed(1, dev.swirlit.indezy.service.ProjectService.KANBAN_REORDER_MAX + 1L)
            .boxed().toList();
        assertThat(call(alice, HttpMethod.PUT, "/projects/kanban/" + alice.freelanceId() + "/reorder",
            tooMany, Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Oversized (> 200 chars) @RequestHeader capability tokens return 400
        String tooLong = "x".repeat(205);
        assertHeaderRejected("/public/activity-reports", "X-Report-Token", tooLong);
        assertHeaderRejected("/public/compliance-packs", "X-Pack-Token", tooLong);
        assertHeaderRejected("/public/cv-shares", "X-Cv-Token", tooLong);
        assertHeaderRejected("/public/testimonials", "X-Testimonial-Token", tooLong);
        assertHeaderRejected("/public/network-invitations", "X-Invitation-Token", tooLong);
        assertHeaderRejected("/public/saved-search-emails", "X-Email-Token", tooLong);
    }

    @Test
    void pass20GdprExportsAndBatchedContactEmailLookupWorkEndToEnd() {
        Long aliceUserId = users.findByEmail(aliceEmail).orElseThrow().getId();
        Freelance freelance = freelances.findById(alice.freelanceId()).orElseThrow();

        // 1. Created community exported in NetworkDataExport.communitiesCreated
        NetworkCommunity comm = new NetworkCommunity();
        comm.setSlug("p20-created-" + System.nanoTime());
        comm.setName("Pass 20 Created");
        comm.setPrivateCommunity(true);
        comm.setCreatorId(aliceUserId);
        NetworkCommunity savedComm = communities.saveAndFlush(comm);
        NetworkDataExport.Export netExport = networkDataExport.export(aliceUserId);
        assertThat(netExport.communitiesCreated())
            .anyMatch(c -> savedComm.getId().equals(c.id()) && c.privateCommunity());

        // 2. NetworkNotification communityId/meetupId/ideaId exported in UserDataExportService
        NetworkNotification notif = new NetworkNotification();
        notif.setRecipientId(aliceUserId);
        notif.setActorId(aliceUserId);
        notif.setType(NetworkNotificationType.FOLLOW);
        notif.setCommunityId(savedComm.getId());
        notif.setMeetupId(77L);
        notif.setIdeaId(88L);
        notifications.saveAndFlush(notif);
        String exportJson = new String(userDataExportService.exportUserData(aliceUserId, alice.freelanceId()),
            java.nio.charset.StandardCharsets.UTF_8);
        assertThat(exportJson)
            .contains("\"communityId\" : " + savedComm.getId())
            .contains("\"meetupId\" : 77")
            .contains("\"ideaId\" : 88");

        // 3. Contact CRA validatorAssignments exported in ContactPrivacyService + batched findByLowerEmailIn
        Client cl = new Client();
        cl.setFreelance(freelance);
        cl.setCompanyName("Validator Client");
        cl.setCity("Lyon");
        cl.setIsFinal(true);
        Client savedClient = clients.saveAndFlush(cl);

        Contact validator = new Contact();
        validator.setFreelance(freelance);
        validator.setClient(savedClient);
        validator.setFirstName("Claire");
        validator.setLastName("Val");
        validator.setEmail("Claire.Val@Example.ORG");
        Contact savedContact = contacts.saveAndFlush(validator);

        Project project = new Project();
        project.setFreelance(freelance);
        project.setClient(savedClient);
        project.setRole("CRA Mission");
        project.setStatus(ProjectStatus.WON);
        project.setDailyRate(700);
        project.setActivityValidator(savedContact);
        Project savedProject = projects.saveAndFlush(project);

        ContactPersonalDataDto personal = contactPrivacyService.personalData(savedContact.getId(), aliceUserId);
        assertThat(personal.validatorAssignments())
            .anyMatch(a -> savedProject.getId().equals(a.projectId()) && "CRA Mission".equals(a.role()) && !a.secondary());

        List<Contact> matched = contacts.findByLowerEmailIn(List.of("claire.val@example.org", "missing@example.org"));
        assertThat(matched).extracting(Contact::getId).contains(savedContact.getId());
    }

    private void assertHeaderRejected(String path, String headerName, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(headerName, token);
        ResponseEntity<Map> res = exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(res.getStatusCode()).as("GET %s with oversized %s", path, headerName).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
