package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.PublicProfileDto;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectMilestone;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.MilestoneStatus;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.SkillLevel;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectMilestoneRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.ProspectionSequenceService;
import dev.swirlit.indezy.service.PublicProfileService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pass 22 HTTP & JPA integration suite verifying:
 * - mid-transaction credit-note issuance releasing linked milestones without detaching the {@code Invoice},
 * - live {@code FeatureFlagState.@Version} 409 optimistic locking on {@code PUT /admin/features/{flag}},
 * - Pass 22 {@code @Version} 409 contracts on {@code DELETE /users/sessions/{id}} and {@code POST /users/onboarding-complete},
 * - class-level {@code @Validated} parameter bounds across controllers,
 * - {@link PublicProfileService#view(String)} with {@code @EntityGraph} without Hibernate bag-fetch errors,
 * - batched {@link ProspectionSequenceService#stopForContacts(java.util.Collection, CampaignRecipientStatus)}.
 */
@TestPropertySource(properties = "indezy.admin.emails=" + Pass22FlowsIntegrationTest.ADMIN_EMAIL)
class Pass22FlowsIntegrationTest extends TwoAccountsIntegrationTest {

    static final String ADMIN_EMAIL = "pass22.admin@example.com";

    @Autowired
    private UserRepository users;

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ProjectMilestoneRepository milestones;

    @Autowired
    private ContactRepository contacts;

    @Autowired
    private CampaignRecipientRepository recipients;

    @Autowired
    private ScheduledContactEmailRepository scheduledEmails;

    @Autowired
    private PublicProfileService publicProfiles;

    @Autowired
    private ProspectionSequenceService sequences;

    @Test
    @SuppressWarnings("unchecked")
    void creditNoteIssuanceReleasesLinkedMilestoneWithoutDetachingInvoice() {
        Freelance workspace = freelances.findByEmail(aliceEmail).orElseThrow();
        BillingIdentity billing = new BillingIdentity();
        billing.setLegalName("Alice Consulting SAS");
        billing.setLegalForm(LegalForm.SASU);
        billing.setSiret("12345678901234");
        billing.setAddress("10 rue de la Paix, 75002 Paris");
        billing.setVatExempt(true);
        billing.setIban("FR7630006000011234567890189");
        billing.setBic("AGRIFRPP");
        billing.setInvoicePrefix("FA-");
        billing.setPaymentTermDays(30);
        workspace.setBilling(billing);
        freelances.saveAndFlush(workspace);

        Client client = new Client();
        client.setCompanyName("Acme Corp");
        client.setCity("Paris");
        client.setIsFinal(true);
        client.setAddress("20 avenue Victor Hugo, 75016 Paris");
        client.setFreelance(workspace);
        client = clients.saveAndFlush(client);

        Project project = new Project();
        project.setRole("Architecte Forfait");
        project.setDailyRate(600);
        project.setFreelance(workspace);
        project.setClient(client);
        project.setStatus(ProjectStatus.WON);
        project = projects.saveAndFlush(project);

        ProjectMilestone milestone = new ProjectMilestone();
        milestone.setProject(project);
        milestone.setFreelanceId(workspace.getId());
        milestone.setTitle("Livraison lot 1");
        milestone.setAmountHt(new BigDecimal("2500.00"));
        milestone.setStatus(MilestoneStatus.READY);
        milestone.setSortOrder(0);
        milestone = milestones.saveAndFlush(milestone);

        // 1. Create draft invoice from milestone and issue it
        ResponseEntity<Map> draftRes = call(alice, HttpMethod.POST,
            "/projects/" + project.getId() + "/milestones/" + milestone.getId() + "/invoice", null, Map.class);
        assertThat(draftRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map<String, Object> draftedInvoice = (Map<String, Object>) draftRes.getBody().get("invoice");
        long invoiceId = ((Number) draftedInvoice.get("id")).longValue();

        ResponseEntity<Map> issuedRes = call(alice, HttpMethod.POST,
            "/invoices/" + invoiceId + "/issue", Map.of(), Map.class);
        assertThat(issuedRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(milestones.findById(milestone.getId()).orElseThrow().getInvoiceId()).isEqualTo(invoiceId);

        // 2. Create a credit note for the issued invoice and issue it — exercises releaseInvoice() mid-transaction
        ResponseEntity<Map> creditDraft = call(alice, HttpMethod.POST,
            "/invoices/" + invoiceId + "/credit-note", null, Map.class);
        assertThat(creditDraft.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long creditId = ((Number) creditDraft.getBody().get("id")).longValue();

        ResponseEntity<Map> creditIssued = call(alice, HttpMethod.POST,
            "/invoices/" + creditId + "/issue", Map.of(), Map.class);
        assertThat(creditIssued.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(creditIssued.getBody().get("status")).isEqualTo("ISSUED");

        // Milestone is released back to READY with invoiceId cleared
        ProjectMilestone released = milestones.findById(milestone.getId()).orElseThrow();
        assertThat(released.getInvoiceId()).isNull();
        assertThat(released.getStatus()).isEqualTo(MilestoneStatus.READY);
    }

    @Test
    @SuppressWarnings("unchecked")
    void enforcesLiveFeatureFlagVersionAndPass22OptimisticLocksAndValidationBounds() {
        Account admin = adminAccount();

        // 1. First toggle persists FeatureFlagState and returns its real non-null @Version
        ResponseEntity<List> toggled = call(admin, HttpMethod.PUT, "/admin/features/YEARLY_REVIEW",
            Map.of("enabled", false), List.class);
        assertThat(toggled.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> features = call(admin, HttpMethod.GET, "/admin/features", null, List.class).getBody();
        Map<String, Object> yearly = features.stream()
            .filter(entry -> "YEARLY_REVIEW".equals(entry.get("flag")))
            .findFirst().orElseThrow();
        assertThat(yearly.get("version")).isNotNull();
        long currentVersion = ((Number) yearly.get("version")).longValue();

        // Stale version returns 409 Conflict; current version succeeds and increments @Version
        assertThat(call(admin, HttpMethod.PUT, "/admin/features/YEARLY_REVIEW",
            Map.of("enabled", true, "version", currentVersion + 99), Map.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<List> restored = call(admin, HttpMethod.PUT, "/admin/features/YEARLY_REVIEW",
            Map.of("enabled", true, "version", currentVersion), List.class);
        assertThat(restored.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 2. Onboarding completion enforces optional User.@Version
        ResponseEntity<Map> profile = call(alice, HttpMethod.GET, "/users/profile", null, Map.class);
        long userVersion = ((Number) profile.getBody().get("version")).longValue();
        assertThat(call(alice, HttpMethod.POST, "/users/onboarding/complete?version=" + (userVersion + 77),
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/users/onboarding/complete?version=" + userVersion,
            null, Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // 3. Session revocation exposes AccountSession.@Version and rejects stale version with 409
        ResponseEntity<Map> secondLogin = login(aliceEmail);
        assertThat(secondLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> sessions = call(alice, HttpMethod.GET, "/users/sessions", null, List.class).getBody();
        Map<String, Object> otherSession = sessions.stream()
            .filter(s -> !Boolean.TRUE.equals(s.get("current")))
            .findFirst().orElseThrow();
        long sessionId = ((Number) otherSession.get("id")).longValue();
        long sessionVersion = ((Number) otherSession.get("version")).longValue();
        assertThat(call(alice, HttpMethod.DELETE, "/users/sessions/" + sessionId + "?version=" + (sessionVersion + 5),
            null, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/users/sessions/" + sessionId + "?version=" + sessionVersion,
            null, Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // 4. Class-level @Validated bounds reject out-of-range query parameters with 400
        assertThat(call(admin, HttpMethod.GET, "/admin/accounts?page=-1", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/results?months=99", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/users/activity?page=-1", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/ideas?page=-1", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.GET, "/network/events?page=-1", null, Map.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void loadsPublicProfileWithEntityGraphAndStopsSequencesInBatch() {
        User aliceUser = users.findByEmail(aliceEmail).orElseThrow();
        aliceUser.setPublicProfileEnabled(true);
        aliceUser.setPublicProfileSlug("alice-pass22-graph");
        aliceUser.setSkills(List.of("Java", "Spring"));
        aliceUser.setSkillDetails(Map.of("Java", new SkillDetail(SkillLevel.EXPERT, 8)));
        aliceUser.setLanguages(List.of("Français", "English"));
        users.saveAndFlush(aliceUser);

        PublicProfileDto viewed = publicProfiles.view("alice-pass22-graph");
        assertThat(viewed.skills()).extracting(PublicProfileDto.Skill::name).containsExactly("Java", "Spring");
        assertThat(viewed.skills().getFirst().years()).isEqualTo(8);
        assertThat(viewed.languages()).containsExactly("Français", "English");

        // Batched multi-contact sequence stop updates all active recipients and deletes their scheduled campaign emails
        Freelance workspace = freelances.findByEmail(aliceEmail).orElseThrow();
        Client esn = new Client();
        esn.setCompanyName("ESN Batch");
        esn.setCity("Lyon");
        esn.setIsFinal(false);
        esn.setFreelance(workspace);
        esn = clients.saveAndFlush(esn);

        Contact c1 = new Contact();
        c1.setFirstName("Clara");
        c1.setLastName("One");
        c1.setEmail("clara.one@esn.test");
        c1.setClient(esn);
        c1.setFreelance(workspace);
        c1 = contacts.saveAndFlush(c1);

        Contact c2 = new Contact();
        c2.setFirstName("Claire");
        c2.setLastName("Two");
        c2.setEmail("claire.two@esn.test");
        c2.setClient(esn);
        c2.setFreelance(workspace);
        c2 = contacts.saveAndFlush(c2);

        CampaignRecipient r1 = new CampaignRecipient();
        r1.setCampaignId(77L);
        r1.setFreelanceId(workspace.getId());
        r1.setContactId(c1.getId());
        r1.setCurrentStep(1);
        r1.setStatus(CampaignRecipientStatus.ACTIVE);
        r1.setNextSendAt(Instant.now().plusSeconds(3600));
        r1 = recipients.saveAndFlush(r1);

        CampaignRecipient r2 = new CampaignRecipient();
        r2.setCampaignId(77L);
        r2.setFreelanceId(workspace.getId());
        r2.setContactId(c2.getId());
        r2.setCurrentStep(1);
        r2.setStatus(CampaignRecipientStatus.PAUSED);
        r2 = recipients.saveAndFlush(r2);

        ScheduledContactEmail se1 = new ScheduledContactEmail();
        se1.setFreelanceId(workspace.getId());
        se1.setUserId(aliceUser.getId());
        se1.setContact(c1);
        se1.setCampaignId(77L);
        se1.setSubject("Follow-up 1");
        se1.setBody("Hello 1");
        se1.setSendAt(Instant.now().plusSeconds(3600));
        scheduledEmails.saveAndFlush(se1);

        ScheduledContactEmail se2 = new ScheduledContactEmail();
        se2.setFreelanceId(workspace.getId());
        se2.setUserId(aliceUser.getId());
        se2.setContact(c2);
        se2.setCampaignId(77L);
        se2.setSubject("Follow-up 2");
        se2.setBody("Hello 2");
        se2.setSendAt(Instant.now().plusSeconds(3600));
        scheduledEmails.saveAndFlush(se2);

        int stopped = sequences.stopForContacts(List.of(c1.getId(), c2.getId()), CampaignRecipientStatus.OPTED_OUT);
        assertThat(stopped).isEqualTo(2);
        assertThat(recipients.findById(r1.getId()).orElseThrow().getStatus()).isEqualTo(CampaignRecipientStatus.OPTED_OUT);
        assertThat(recipients.findById(r2.getId()).orElseThrow().getStatus()).isEqualTo(CampaignRecipientStatus.OPTED_OUT);
        assertThat(scheduledEmails.findByContactIdOrderBySendAtAsc(c1.getId())).isEmpty();
        assertThat(scheduledEmails.findByContactIdOrderBySendAtAsc(c2.getId())).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private Account adminAccount() {
        ResponseEntity<Map> signedIn = login(ADMIN_EMAIL);
        if (signedIn.getStatusCode() != HttpStatus.OK) {
            registerAs(ADMIN_EMAIL);
            signedIn = login(ADMIN_EMAIL);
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
