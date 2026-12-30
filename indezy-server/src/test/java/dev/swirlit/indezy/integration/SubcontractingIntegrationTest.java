package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.SubcontractingDtos.EntryView;
import dev.swirlit.indezy.dto.SubcontractingDtos.EntryWrite;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractingSummary;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorView;
import dev.swirlit.indezy.dto.SubcontractingDtos.SubcontractorWrite;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SubcontractorEntryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class SubcontractingIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private ClientRepository clients;
    @Autowired private ProjectRepository projects;
    @Autowired private FreelanceRepository freelances;
    @Autowired private ExpenseRepository expenses;
    @Autowired private SubcontractorEntryRepository subEntries;

    @Test
    void partnerCrudMonthlyEntryWithLinkedExpenseAndNetMarginComputation() {
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = new Client();
        client.setFreelance(aliceFreelance);
        client.setCompanyName("Groupement Client");
        client.setCity("Paris");
        client.setIsFinal(true);
        client = clients.save(client);

        Project mission = new Project();
        mission.setFreelance(aliceFreelance);
        mission.setClient(client);
        mission.setRole("Refonte Plateforme");
        mission.setPricingKind(OfferPricingKind.FORFAIT);
        mission.setFixedBudget(20_000);
        mission.setDailyRate(700);
        mission.setStatus(ProjectStatus.WON);
        mission = projects.save(mission);

        String base = "/projects/" + mission.getId() + "/subcontractors";

        ResponseEntity<SubcontractorView> created = call(alice, HttpMethod.POST, base,
            new SubcontractorWrite(null, null, "Marc DevOps SASU", new BigDecimal("500"), null, "DevOps Engineer", "Infra", null),
            SubcontractorView.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long subId = created.getBody().id();

        ResponseEntity<EntryView> entry = call(alice, HttpMethod.POST, base + "/" + subId + "/entries",
            new EntryWrite("2026-12", new BigDecimal("10"), null, "FAC-MARC-2026-12", LocalDate.of(2026, 12, 20), true, new BigDecimal("20.0")),
            EntryView.class);
        assertThat(entry.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(entry.getBody().costHt()).isEqualByComparingTo("5000.00");
        assertThat(entry.getBody().expenseId()).isNotNull();
        assertThat(expenses.findById(entry.getBody().expenseId())).isPresent();

        ResponseEntity<SubcontractingSummary> sum = call(alice, HttpMethod.GET, base, null, SubcontractingSummary.class);
        assertThat(sum.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sum.getBody().grossRevenueHt()).isEqualByComparingTo("20000.00");
        assertThat(sum.getBody().totalSubcontractedCostHt()).isEqualByComparingTo("5000.00");
        assertThat(sum.getBody().netMarginHt()).isEqualByComparingTo("15000.00");
        assertThat(sum.getBody().netMarginPct()).isEqualByComparingTo("75.0");

        // Update subcontractor (version bump + stale 409)
        long v0 = created.getBody().version();
        ResponseEntity<SubcontractorView> updated = call(alice, HttpMethod.PUT, base + "/" + subId,
            new SubcontractorWrite(null, null, "Marc DevOps Updated", new BigDecimal("520"), null, "Lead DevOps", "Infra", v0),
            SubcontractorView.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().version()).isGreaterThan(v0);

        ResponseEntity<String> stale = call(alice, HttpMethod.PUT, base + "/" + subId,
            new SubcontractorWrite(null, null, "Stale", new BigDecimal("520"), null, null, null, v0), String.class);
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Deleting the linked expense clears subcontractor_entries.expense_id (no dangling orphan FK)
        assertThat(call(alice, HttpMethod.DELETE, "/expenses/" + entry.getBody().expenseId(), null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(subEntries.findById(entry.getBody().id()).orElseThrow().getExpenseId()).isNull();

        // Delete entry & partner
        assertThat(call(alice, HttpMethod.DELETE, base + "/" + subId + "/entries/" + entry.getBody().id(), null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.DELETE, base + "/" + subId, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        // Bob isolation
        assertThat(call(bob, HttpMethod.GET, base, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
