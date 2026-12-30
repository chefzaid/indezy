package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.ActivityDayDto;
import dev.swirlit.indezy.dto.ActivityReportUpdateRequest;
import dev.swirlit.indezy.dto.MissionLogDtos.EntryView;
import dev.swirlit.indezy.dto.MissionLogDtos.EntryWrite;
import dev.swirlit.indezy.dto.MissionLogDtos.SynthesisResponse;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ActivityDayType;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MissionLogIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private ClientRepository clients;
    @Autowired private ProjectRepository projects;
    @Autowired private FreelanceRepository freelances;

    @Test
    void crudSynthesizeRenderOnCraPdfAndEnforceWorkspaceIsolation() throws Exception {
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = new Client();
        client.setFreelance(aliceFreelance);
        client.setCompanyName("Acme Corp");
        client.setCity("Paris");
        client.setIsFinal(true);
        client = clients.save(client);

        Project project = new Project();
        project.setFreelance(aliceFreelance);
        project.setClient(client);
        project.setRole("Lead Cloud Architect");
        project.setDailyRate(750);
        project.setStatus(ProjectStatus.WON);
        project.setStartDate(LocalDate.of(2026, 10, 1));
        project = projects.save(project);

        String base = "/projects/" + project.getId() + "/mission-log";

        ResponseEntity<EntryView> created = call(alice, HttpMethod.POST, base,
            new EntryWrite(LocalDate.of(2026, 10, 5),
                "Migrated payment microservice to Kubernetes with zero downtime and cut p95 latency by 40%.",
                List.of("Performance", "Kubernetes"), true, null),
            EntryView.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        EntryView entry = created.getBody();
        assertThat(entry).isNotNull();
        assertThat(entry.impactTags()).containsExactly("Performance", "Kubernetes");

        ResponseEntity<EntryView[]> listed = call(alice, HttpMethod.GET, base, null, EntryView[].class);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody()).hasSize(1);

        ResponseEntity<SynthesisResponse> synth = call(alice, HttpMethod.POST, base + "/synthesize", null, SynthesisResponse.class);
        assertThat(synth.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(synth.getBody()).isNotNull();
        assertThat(synth.getBody().bullets()).isNotEmpty();
        assertThat(synth.getBody().bullets().getFirst()).contains("Performance");

        // Record one day in October 2026 CRA and render PDF with includeMissionLog=true
        ActivityReportUpdateRequest craReq = new ActivityReportUpdateRequest();
        craReq.setDays(List.of(new ActivityDayDto(LocalDate.of(2026, 10, 5), ActivityDayType.REMOTE, false, null)));
        ResponseEntity<String> savedCra = call(alice, HttpMethod.PUT,
            "/projects/" + project.getId() + "/activity-reports/2026/10", craReq, String.class);
        assertThat(savedCra.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<byte[]> pdfResp = call(alice, HttpMethod.GET,
            "/projects/" + project.getId() + "/activity-reports/2026/10/pdf?includeMissionLog=true", null, byte[].class);
        assertThat(pdfResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pdfResp.getBody()).isNotEmpty();
        try (PDDocument doc = Loader.loadPDF(pdfResp.getBody())) {
            String pdfText = new PDFTextStripper().getText(doc);
            assertThat(pdfText).contains("Travaux réalisés");
            assertThat(pdfText).contains("Kubernetes");
        }

        // Update entry (version bump + stale 409) & delete
        long v0 = entry.version();
        ResponseEntity<EntryView> updated = call(alice, HttpMethod.PUT, base + "/" + entry.id(),
            new EntryWrite(LocalDate.of(2026, 10, 5),
                "Migrated payment microservice to Kubernetes with zero downtime and cut p95 latency by 45%.",
                List.of("Performance", "Kubernetes"), true, v0),
            EntryView.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().version()).isGreaterThan(v0);

        ResponseEntity<String> stale = call(alice, HttpMethod.PUT, base + "/" + entry.id(),
            new EntryWrite(LocalDate.of(2026, 10, 5), "Stale update", List.of(), true, v0), String.class);
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        assertThat(call(alice, HttpMethod.DELETE, base + "/" + entry.id(), null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        // Bob cannot list or create on Alice's project
        ResponseEntity<String> bobList = call(bob, HttpMethod.GET, base, null, String.class);
        assertThat(bobList.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
