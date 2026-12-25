package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.InterviewBriefDtos.InterviewBrief;
import dev.swirlit.indezy.dto.InterviewBriefDtos.NotesPatch;
import dev.swirlit.indezy.dto.InterviewBriefDtos.StepBrief;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.StepChecklistItem;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InterviewStepRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewBriefIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private ClientRepository clients;
    @Autowired private ContactRepository contacts;
    @Autowired private ContactInteractionRepository interactions;
    @Autowired private ProjectRepository projects;
    @Autowired private InterviewStepRepository steps;
    @Autowired private FreelanceRepository freelances;

    @Test
    void loadsCompositeBriefPatchesNotesAndEnforcesIsolation() {
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = new Client();
        client.setFreelance(aliceFreelance);
        client.setCompanyName("FinTech Client");
        client.setCity("Paris");
        client.setIsFinal(true);
        client = clients.save(client);

        Contact contact = new Contact();
        contact.setFreelance(aliceFreelance);
        contact.setClient(client);
        contact.setFirstName("Claire");
        contact.setLastName("Dupont");
        contact.setJobTitle("Engineering Manager");
        contact.setEmail("claire@fintech.example");
        contact = contacts.save(contact);

        Project project = new Project();
        project.setFreelance(aliceFreelance);
        project.setClient(client);
        project.setRole("Staff Backend Engineer");
        project.setDailyRate(820);
        project.setTechStack("Java 25, Spring Boot, Kafka");
        project.setStatus(ProjectStatus.INTERVIEW);
        project = projects.save(project);

        ContactInteraction exchange = new ContactInteraction();
        exchange.setContact(contact);
        exchange.setProject(project);
        exchange.setOccurredOn(LocalDate.now().minusDays(2));
        exchange.setChannel(InteractionChannel.PHONE);
        exchange.setDirection(InteractionDirection.INCOMING);
        exchange.setSummary("Initial scoping call went great.");
        interactions.save(exchange);

        InterviewStep step = new InterviewStep();
        step.setProject(project);
        step.setTitle("Technical Architecture Round");
        step.setDate(LocalDateTime.now().plusDays(1));
        step.setStatus(StepStatus.PLANNED);
        step.setNotes("Prepare event-sourcing tradeoffs.");
        step.setChecklist(List.of(new StepChecklistItem("Review Kafka partitioning", false)));
        step = steps.save(step);

        // 1. Load brief
        ResponseEntity<InterviewBrief> resp = call(alice, HttpMethod.GET,
            "/projects/" + project.getId() + "/interview-brief/" + step.getId(), null, InterviewBrief.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        InterviewBrief brief = resp.getBody();
        assertThat(brief.projectRole()).isEqualTo("Staff Backend Engineer");
        assertThat(brief.client().name()).isEqualTo("FinTech Client");
        assertThat(brief.contacts()).hasSize(1);
        assertThat(brief.recentInteractions()).hasSize(1);
        assertThat(brief.step().checklist()).hasSize(1);
        assertThat(brief.cvs()).isEmpty();

        // Attach a tailored CV version and confirm it appears in the interview brief
        call(alice, HttpMethod.POST, "/projects/" + project.getId() + "/cv-versions",
            Map.of("label", "FinTech Tailored", "language", "EN",
                "wording", Map.of("headline", "Staff Engineer", "skills", List.of("Java"), "missions", List.of())),
            Map.class);
        InterviewBrief briefWithCv = call(alice, HttpMethod.GET,
            "/projects/" + project.getId() + "/interview-brief/" + step.getId(), null, InterviewBrief.class).getBody();
        assertThat(briefWithCv.cvs()).singleElement().satisfies(cv -> {
            assertThat(cv.kind()).isEqualTo("VERSION");
            assertThat(cv.name()).isEqualTo("FinTech Tailored");
            assertThat(cv.language()).isEqualTo("EN");
        });

        // 2. Patch notes
        ResponseEntity<StepBrief> patched = call(alice, HttpMethod.PATCH,
            "/interview-steps/" + step.getId() + "/notes",
            new NotesPatch("Live notes: team uses PostgreSQL + Kafka.", brief.step().version()),
            StepBrief.class);
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody().notes()).contains("PostgreSQL + Kafka");

        // 3. Stale version rejected with 409
        ResponseEntity<String> conflict = call(alice, HttpMethod.PATCH,
            "/interview-steps/" + step.getId() + "/notes",
            new NotesPatch("Stale overwrite", brief.step().version()),
            String.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 4. Bob isolation
        assertThat(call(bob, HttpMethod.GET,
            "/projects/" + project.getId() + "/interview-brief/" + step.getId(), null, String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.PATCH,
            "/interview-steps/" + step.getId() + "/notes",
            new NotesPatch("Hack", null), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
