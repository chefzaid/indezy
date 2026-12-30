package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.ForfaitTrackingDtos.DraftedMilestoneInvoice;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneSummary;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.MilestoneWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryView;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeEntryWrite;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos.TimeTrackingSummary;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.MilestoneStatus;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class ForfaitTrackingIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private ClientRepository clients;
    @Autowired private ProjectRepository projects;
    @Autowired private FreelanceRepository freelances;
    @Autowired private UserRepository users;

    @Test
    void milestoneInvoicingDraftUnlinkCapGuardAndEffectiveTjmTracking() {
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = new Client();
        client.setFreelance(aliceFreelance);
        client.setCompanyName("Forfait Client SA");
        client.setCity("Lyon");
        client.setAddress("10 rue de la République, 69001 Lyon");
        client.setIsFinal(true);
        client = clients.save(client);

        Project forfait = new Project();
        forfait.setFreelance(aliceFreelance);
        forfait.setClient(client);
        forfait.setRole("Refonte API Forfait");
        forfait.setPricingKind(OfferPricingKind.FORFAIT);
        forfait.setFixedBudget(10_000);
        forfait.setDailyRate(600);
        forfait.setStatus(ProjectStatus.WON);
        forfait = projects.save(forfait);

        String msUrl = "/projects/" + forfait.getId() + "/milestones";

        // 1. Create 30% deposit milestone -> derives 3000 HT
        ResponseEntity<MilestoneView> m1 = call(alice, HttpMethod.POST, msUrl,
            new MilestoneWrite("Acompte démarrage", new BigDecimal("30"), null, LocalDate.of(2026, 12, 1),
                MilestoneStatus.READY, 0, false, null), MilestoneView.class);
        assertThat(m1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(m1.getBody().amountHt()).isEqualByComparingTo("3000.00");

        // 2. Reject milestone pushing total > 100%
        ResponseEntity<String> over = call(alice, HttpMethod.POST, msUrl,
            new MilestoneWrite("Solde trop élevé", new BigDecimal("80"), null, null,
                MilestoneStatus.PLANNED, 1, false, null), String.class);
        assertThat(over.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 3. Draft invoice for milestone -> links invoice and marks INVOICED
        ResponseEntity<DraftedMilestoneInvoice> drafted = call(alice, HttpMethod.POST,
            msUrl + "/" + m1.getBody().id() + "/invoice", null, DraftedMilestoneInvoice.class);
        assertThat(drafted.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long invoiceId = drafted.getBody().invoice().id();
        assertThat(drafted.getBody().milestone().status()).isEqualTo(MilestoneStatus.INVOICED);
        assertThat(drafted.getBody().milestone().invoiceId()).isEqualTo(invoiceId);

        // 4. Delete draft invoice -> unlinks milestone back to READY
        ResponseEntity<Void> delInv = call(alice, HttpMethod.DELETE, "/invoices/" + invoiceId, null, Void.class);
        assertThat(delInv.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<MilestoneSummary> afterDelete = call(alice, HttpMethod.GET, msUrl, null, MilestoneSummary.class);
        assertThat(afterDelete.getBody().milestones().getFirst().invoiceId()).isNull();
        assertThat(afterDelete.getBody().milestones().getFirst().status()).isEqualTo(MilestoneStatus.READY);

        // 5. Private time entries -> effective TJM = 10000 / 20 = 500 vs target 600 -> DANGER
        String timeUrl = "/projects/" + forfait.getId() + "/time-entries";
        call(alice, HttpMethod.POST, timeUrl,
            new TimeEntryWrite(LocalDate.of(2026, 12, 10), new BigDecimal("5.00"), "Architecture"), TimeEntryView.class);
        call(alice, HttpMethod.POST, timeUrl,
            new TimeEntryWrite(LocalDate.of(2026, 12, 17), new BigDecimal("5.00"), "Dev"), TimeEntryView.class);
        call(alice, HttpMethod.POST, timeUrl,
            new TimeEntryWrite(LocalDate.of(2026, 12, 22), new BigDecimal("5.00"), "QA"), TimeEntryView.class);
        call(alice, HttpMethod.POST, timeUrl,
            new TimeEntryWrite(LocalDate.of(2026, 12, 23), new BigDecimal("5.00"), "Scope creep"), TimeEntryView.class);

        ResponseEntity<TimeTrackingSummary> timeSum = call(alice, HttpMethod.GET, timeUrl, null, TimeTrackingSummary.class);
        assertThat(timeSum.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(timeSum.getBody().totalLoggedDays()).isEqualByComparingTo("20.00");
        assertThat(timeSum.getBody().effectiveDailyRate()).isEqualByComparingTo("500.00");
        assertThat(timeSum.getBody().health()).isEqualTo("DANGER");

        // 6. Update milestone (version bump + stale 409) & English-owner drafted invoice language
        long v0 = afterDelete.getBody().milestones().getFirst().version();
        ResponseEntity<MilestoneView> updated = call(alice, HttpMethod.PUT, msUrl + "/" + m1.getBody().id(),
            new MilestoneWrite("Kickoff deposit", new BigDecimal("35"), null, LocalDate.of(2026, 12, 2),
                MilestoneStatus.READY, 0, false, v0), MilestoneView.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().version()).isGreaterThan(v0);

        ResponseEntity<String> stale = call(alice, HttpMethod.PUT, msUrl + "/" + m1.getBody().id(),
            new MilestoneWrite("Stale", new BigDecimal("35"), null, null, MilestoneStatus.READY, 0, false, v0), String.class);
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        var owner = users.findByEmail(aliceEmail).orElseThrow();
        owner.setLanguagePreference("en");
        users.saveAndFlush(owner);
        ResponseEntity<DraftedMilestoneInvoice> enDraft = call(alice, HttpMethod.POST,
            msUrl + "/" + m1.getBody().id() + "/invoice", null, DraftedMilestoneInvoice.class);
        assertThat(enDraft.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(enDraft.getBody().invoice().language()).isEqualTo(DocumentLanguage.EN);
        call(alice, HttpMethod.DELETE, "/invoices/" + enDraft.getBody().invoice().id(), null, Void.class);

        // Delete milestone & time entry
        assertThat(call(alice, HttpMethod.DELETE, msUrl + "/" + m1.getBody().id(), null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
        Long timeId = timeSum.getBody().entries().getFirst().id();
        assertThat(call(alice, HttpMethod.DELETE, timeUrl + "/" + timeId, null, Void.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        // 7. Bob isolation
        assertThat(call(bob, HttpMethod.GET, msUrl, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
