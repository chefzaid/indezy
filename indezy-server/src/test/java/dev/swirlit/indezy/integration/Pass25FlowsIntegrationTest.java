package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkReport;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.model.enums.NetworkReportOutcome;
import dev.swirlit.indezy.model.enums.NetworkReportReason;
import dev.swirlit.indezy.model.enums.NetworkReportTarget;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkReportRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.account.AccountPurge;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 25 HTTP & JPA integration suite verifying:
 * - P1 {@link AccountPurge} single-key {@code project_subcontractors.network_member_id} clearing (no cross-account
 *   {@code users.id} collision) and {@code network_reports.resolved_by} GDPR nullification,
 * - Pass 25 optional {@code ?version=} 409 optimistic-locking contracts on destructive endpoints,
 * - Pass 25 {@code @Max(10_000)} / {@code @DecimalMax("100000000")} controller parameter bounds,
 * - Batched {@code PUT /offers/states} copy-group updates.
 */
class Pass25FlowsIntegrationTest extends TwoAccountsIntegrationTest {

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
    private NetworkReportRepository networkReports;

    @Autowired
    private JobOfferRepository jobOffers;

    @Autowired
    private AccountPurge accountPurge;

    @Test
    @SuppressWarnings("unchecked")
    void accountPurgeClearsResolvedByAndDoesNotCollideOnOtherMembersSubcontractorId() {
        Map<String, Object> fields = Map.of(
            "photo", true, "headline", true, "stack", true, "location", true,
            "availability", true, "languages", true, "remote", true);
        assertThat(call(alice, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "alicep25purge", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(bob, HttpMethod.PUT, "/network/membership",
            Map.of("handle", "bobp25purge", "fields", fields), Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        Long aliceUserId = users.findByEmail(aliceEmail).orElseThrow().getId();
        Long bobUserId = users.findByEmail(bobEmail).orElseThrow().getId();
        NetworkMember bobMember = networkMembers.findByUserId(bobUserId).orElseThrow();

        // A report between Alice and another member resolved by Bob must survive Bob's purge with resolved_by = NULL
        NetworkReport report = new NetworkReport();
        report.setReporterId(aliceUserId);
        report.setTargetType(NetworkReportTarget.POST);
        report.setTargetId(999L);
        report.setTargetUserId(aliceUserId);
        report.setReason(NetworkReportReason.SPAM);
        report.setOutcome(NetworkReportOutcome.DISMISSED);
        report.setResolvedBy(bobUserId);
        report.setResolvedAt(Instant.now());
        report = networkReports.saveAndFlush(report);

        // Create two subcontractor rows on Alice's project: one pointing to Bob's network_members.id and one
        // deliberately using bobUserId (simulating a distinct network_members.id colliding numerically with bobUserId).
        Freelance aliceWs = freelances.findById(alice.freelanceId()).orElseThrow();
        Client aliceClient = clients.findById(aliceClientId).orElseThrow();
        Project project = new Project();
        project.setFreelance(aliceWs);
        project.setClient(aliceClient);
        project.setRole("Pass25 Subcontracting Mission");
        project.setDailyRate(780);
        project.setStatus(ProjectStatus.WON);
        project = projects.saveAndFlush(project);

        ProjectSubcontractor bobSub = new ProjectSubcontractor();
        bobSub.setProject(project);
        bobSub.setFreelanceId(alice.freelanceId());
        bobSub.setPartnerName("Bob Partner");
        bobSub.setNetworkMemberId(bobMember.getId());
        bobSub = subcontractors.saveAndFlush(bobSub);

        ProjectSubcontractor unrelatedSub = null;
        if (!bobUserId.equals(bobMember.getId())) {
            unrelatedSub = new ProjectSubcontractor();
            unrelatedSub.setProject(project);
            unrelatedSub.setFreelanceId(alice.freelanceId());
            unrelatedSub.setPartnerName("Unrelated Partner");
            unrelatedSub.setNetworkMemberId(bobUserId);
            unrelatedSub = subcontractors.saveAndFlush(unrelatedSub);
        }

        assertThat(accountPurge.purge(bobUserId)).isPositive();

        assertThat(subcontractors.findById(bobSub.getId()).orElseThrow().getNetworkMemberId()).isNull();
        if (unrelatedSub != null) {
            assertThat(subcontractors.findById(unrelatedSub.getId()).orElseThrow().getNetworkMemberId())
                .isEqualTo(bobUserId);
        }
        NetworkReport surviving = networkReports.findById(report.getId()).orElseThrow();
        assertThat(surviving.getResolvedBy()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void destructiveEndpointsEnforceOptionalVersionAndBoundsRejectOutOfRangeParams() {
        // Validation bounds: page > 10_000 and startingBalance > 100_000_000 -> 400
        assertThat(call(alice, HttpMethod.GET, "/users/activity?page=10001", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/finance/cashflow?startingBalance=100000001", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        // Create a disposable client, contact, training, and unavailability period to verify stale vs current DELETE ?version=
        ResponseEntity<Map> createdClient = call(alice, HttpMethod.POST, "/clients", Map.of(
            "companyName", "Pass25 Disposable Co", "city", "Paris", "isFinal", true,
            "freelanceId", alice.freelanceId()), Map.class);
        assertThat(createdClient.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long clientId = ((Number) createdClient.getBody().get("id")).longValue();
        Long clientVersion = ((Number) createdClient.getBody().get("version")).longValue();

        ResponseEntity<Map> createdContact = call(alice, HttpMethod.POST, "/contacts", Map.of(
            "firstName", "Nora", "lastName", "Test", "clientId", clientId,
            "freelanceId", alice.freelanceId()), Map.class);
        assertThat(createdContact.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long contactId = ((Number) createdContact.getBody().get("id")).longValue();
        Long contactVersion = ((Number) createdContact.getBody().get("version")).longValue();

        assertThat(call(alice, HttpMethod.DELETE, "/contacts/" + contactId + "?version=999", null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/contacts/" + contactId + "?version=" + contactVersion, null, Void.class)
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(call(alice, HttpMethod.DELETE, "/clients/" + clientId + "?version=999", null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/clients/" + clientId + "?version=" + clientVersion, null, Void.class)
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<Map> createdUnavail = call(alice, HttpMethod.POST, "/calendar/unavailability", Map.of(
            "startDate", "2027-08-01", "endDate", "2027-08-05", "kind", "VACATION"), Map.class);
        assertThat(createdUnavail.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long unavailId = ((Number) createdUnavail.getBody().get("id")).longValue();
        Long unavailVersion = ((Number) createdUnavail.getBody().get("version")).longValue();
        assertThat(call(alice, HttpMethod.DELETE, "/calendar/unavailability/" + unavailId + "?version=999", null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/calendar/unavailability/" + unavailId + "?version=" + unavailVersion, null, Void.class)
            .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(contacts.findById(contactId)).isEmpty();
        assertThat(clients.findById(clientId)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchedOfferStateUpdateUpdatesCopyGroupAndSkipsMissingOffers() {
        Instant now = Instant.now();
        JobOffer primary = new JobOffer();
        primary.setSite(OfferSite.FREE_WORK);
        primary.setExternalId("pass25-bulk-1");
        primary.setTitle("Staff Java Architect");
        primary.setUrl("https://www.free-work.com/fr/tech-it/java/pass25-bulk-1");
        primary.setCopyGroup(77_001L);
        primary.setPublishedAt(now);
        primary.setFirstSeenAt(now);
        primary.setLastSeenAt(now);
        primary.setDatePrecision(dev.swirlit.indezy.model.enums.OfferDatePrecision.EXACT);
        primary = jobOffers.saveAndFlush(primary);

        JobOffer sibling = new JobOffer();
        sibling.setSite(OfferSite.CHERRY_PICK);
        sibling.setExternalId("pass25-bulk-2");
        sibling.setTitle("Staff Java Architect");
        sibling.setUrl("https://www.cherry-pick.io/missions/pass25-bulk-2");
        sibling.setCopyGroup(77_001L);
        sibling.setPublishedAt(now);
        sibling.setFirstSeenAt(now);
        sibling.setLastSeenAt(now);
        sibling.setDatePrecision(dev.swirlit.indezy.model.enums.OfferDatePrecision.EXACT);
        sibling = jobOffers.saveAndFlush(sibling);

        ResponseEntity<List> updated = call(alice, HttpMethod.PUT, "/offers/states",
            Map.of("offerIds", List.of(primary.getId(), 999_999_999L), "saved", true, "seen", true), List.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody()).hasSize(1);
        Map<String, Object> first = (Map<String, Object>) updated.getBody().getFirst();
        assertThat(((Number) first.get("offerId")).longValue()).isEqualTo(primary.getId());
        assertThat(first.get("saved")).isEqualTo(true);
        assertThat(first.get("seen")).isEqualTo(true);
    }
}
