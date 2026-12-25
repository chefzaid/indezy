package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitRequest;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.CommitResponse;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.ParseRequest;
import dev.swirlit.indezy.dto.VoiceCaptureDtos.ParseResponse;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class VoiceCaptureIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private ClientRepository clients;
    @Autowired private ContactRepository contacts;
    @Autowired private FreelanceRepository freelances;
    @Autowired private ProjectRepository projects;

    @Test
    void parsesRecruiterNoteMatchesExistingWorkspaceEntitiesAndCommitsAtomically() {
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client esn = new Client();
        esn.setFreelance(aliceFreelance);
        esn.setCompanyName("Octo Consulting");
        esn.setCity("Paris");
        esn.setIsFinal(false);
        esn = clients.save(esn);

        Contact recruiter = new Contact();
        recruiter.setFreelance(aliceFreelance);
        recruiter.setClient(esn);
        recruiter.setFirstName("Claire");
        recruiter.setLastName("Dupont");
        recruiter.setEmail("claire@octo.fr");
        recruiter = contacts.save(recruiter);

        String note = "Appel avec Claire Dupont de chez Octo Consulting pour une mission Architecte Java à Paris, " +
            "TJM 720 €, 3 jours remote par semaine, relancer dans 4 jours.";
        ResponseEntity<ParseResponse> parsed = call(alice, HttpMethod.POST, "/ai/capture-note",
            new ParseRequest(note, null, null), ParseResponse.class);
        assertThat(parsed.getStatusCode()).isEqualTo(HttpStatus.OK);
        ParseResponse body = parsed.getBody();
        assertThat(body).isNotNull();
        assertThat(body.client().matchedClientId()).isEqualTo(esn.getId());
        assertThat(body.contact().matchedContactId()).isEqualTo(recruiter.getId());
        assertThat(body.project().enabled()).isTrue();
        assertThat(body.project().dailyRate()).isEqualTo(720);
        assertThat(body.project().remoteDaysPerMonth()).isEqualTo(12);
        assertThat(body.interaction().nextActionOn()).isEqualTo(LocalDate.now().plusDays(4));

        CommitRequest commitReq = new CommitRequest(
            false, esn.getId(), esn.getCompanyName(), "Paris", false,
            false, recruiter.getId(), "Claire", "Dupont", null, "claire@octo.fr", null,
            true, null, "Architecte Java", 720, 12, "Paris", LocalDate.now().plusWeeks(2), ProjectStatus.CONTACT,
            true, InteractionChannel.PHONE, InteractionDirection.INCOMING,
            "Appel découverte Architecte Java 720 EUR", LocalDate.now().plusDays(4), "Relance Claire"
        );
        ResponseEntity<CommitResponse> committed = call(alice, HttpMethod.POST, "/crm/capture-commit",
            commitReq, CommitResponse.class);
        assertThat(committed.getStatusCode()).isEqualTo(HttpStatus.OK);
        CommitResponse res = committed.getBody();
        assertThat(res).isNotNull();
        assertThat(res.clientId()).isEqualTo(esn.getId());
        assertThat(res.contactId()).isEqualTo(recruiter.getId());
        assertThat(res.projectId()).isNotNull();
        assertThat(res.interactionId()).isNotNull();
        assertThat(res.nextActionStepId()).isNotNull();
        var savedProject = projects.findById(res.projectId()).orElseThrow();
        assertThat(savedProject.getPricingKind()).isEqualTo(OfferPricingKind.REGIE);
        assertThat(savedProject.getWorkMode()).isEqualTo(WorkMode.HYBRID);
        assertThat(savedProject.getStatus()).isEqualTo(ProjectStatus.CONTACT);

        // Bob cannot commit against Alice's existing client
        ResponseEntity<String> bobAttempt = call(bob, HttpMethod.POST, "/crm/capture-commit",
            commitReq, String.class);
        assertThat(bobAttempt.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
