package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanUpdate;
import dev.swirlit.indezy.dto.MissionTransitionDtos.PlanView;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class MissionTransitionIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private ClientRepository clients;
    @Autowired private ProjectRepository projects;
    @Autowired private FreelanceRepository freelances;

    @Test
    void triggersWithinSixtyDaysPersistsStepsAndAutoClearsOnExtensionOrNextMission() {
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = new Client();
        client.setFreelance(aliceFreelance);
        client.setCompanyName("Ending Mission Client");
        client.setCity("Paris");
        client.setIsFinal(true);
        client = clients.save(client);

        LocalDate today = LocalDate.now();
        Project mission = new Project();
        mission.setFreelance(aliceFreelance);
        mission.setClient(client);
        mission.setRole("Architecte Java");
        mission.setDailyRate(750);
        mission.setStatus(ProjectStatus.WON);
        mission.setStartDate(today.minusMonths(5));
        mission.setDurationInMonths(6);
        mission = projects.save(mission);

        Long missionId = mission.getId();
        String url = "/projects/" + missionId + "/transition-plan";

        // 1. Triggered at T-35
        ResponseEntity<PlanView> initial = call(alice, HttpMethod.GET, url, null, PlanView.class);
        assertThat(initial.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(initial.getBody().triggered()).isTrue();
        assertThat(initial.getBody().triggerReason()).isEqualTo("END_DATE");
        assertThat(initial.getBody().daysRemaining()).isBetween(25L, 35L);

        // 2. Listed in active playbooks
        ResponseEntity<PlanView[]> active = call(alice, HttpMethod.GET, "/projects/transition-plans/active", null, PlanView[].class);
        assertThat(active.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(active.getBody()).anySatisfy(p -> assertThat(p.projectId()).isEqualTo(missionId));

        // 3. Tick checklist steps & schedule flip date
        LocalDate flipDate = today.plusDays(15);
        ResponseEntity<PlanView> updated = call(alice, HttpMethod.PUT, url,
            new PlanUpdate(flipDate, false, true, true, false, false, false, null), PlanView.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().stepRenewalDone()).isTrue();
        assertThat(updated.getBody().stepMissionLogDone()).isTrue();
        assertThat(updated.getBody().scheduledAvailabilityFlipDate()).isEqualTo(flipDate);

        // 4. Bob isolation
        assertThat(call(bob, HttpMethod.GET, url, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 5. Auto-clears when mission duration is extended beyond 60 days
        mission.setDurationInMonths(10);
        mission = projects.save(mission);
        ResponseEntity<PlanView> extended = call(alice, HttpMethod.GET, url, null, PlanView.class);
        assertThat(extended.getBody().triggered()).isFalse();

        // 6. Re-trigger at T-30, then auto-clear when a subsequent WON mission is added
        mission.setDurationInMonths(6);
        mission = projects.save(mission);
        assertThat(call(alice, HttpMethod.GET, url, null, PlanView.class).getBody().triggered()).isTrue();

        Project nextMission = new Project();
        nextMission.setFreelance(aliceFreelance);
        nextMission.setClient(client);
        nextMission.setRole("Lead Backend Next");
        nextMission.setDailyRate(800);
        nextMission.setStatus(ProjectStatus.WON);
        nextMission.setStartDate(today.plusDays(25));
        nextMission.setDurationInMonths(6);
        projects.save(nextMission);

        assertThat(call(alice, HttpMethod.GET, url, null, PlanView.class).getBody().triggered()).isFalse();
    }
}
