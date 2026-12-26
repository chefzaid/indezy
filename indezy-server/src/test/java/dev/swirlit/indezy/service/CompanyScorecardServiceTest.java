package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CompanyScorecardServiceTest {

    @Mock
    private ClientRepository clients;
    @Mock
    private ProjectRepository projects;
    @Mock
    private ContactInteractionService interactions;
    @Mock
    private InvoicePaymentDelays paymentDelays;

    private CompanyScorecardService service;
    private Freelance freelance;
    private Client esn;
    private Client finalClient;
    private Client otherEsn;

    @BeforeEach
    void setUp() {
        service = new CompanyScorecardService(clients, projects, interactions);
        freelance = new Freelance();
        freelance.setId(1L);
        esn = new Client();
        esn.setId(10L);
        esn.setFreelance(freelance);
        esn.setIsFinal(false);
        finalClient = new Client();
        finalClient.setId(20L);
        finalClient.setFreelance(freelance);
        finalClient.setIsFinal(true);
        otherEsn = new Client();
        otherEsn.setId(30L);
        otherEsn.setFreelance(freelance);
        otherEsn.setIsFinal(false);
    }

    private static Project project(ProjectStatus status, Client client, Client middleman,
                                   Integer dailyRate, Integer clientDailyRate,
                                   LocalDateTime createdAt, LocalDateTime... stepDates) {
        Project p = new Project();
        p.setStatus(status);
        p.setClient(client);
        p.setMiddleman(middleman);
        p.setDailyRate(dailyRate);
        p.setClientDailyRate(clientDailyRate);
        p.setCreatedAt(createdAt);
        List<InterviewStep> steps = new java.util.ArrayList<>();
        for (LocalDateTime d : stepDates) {
            InterviewStep s = new InterviewStep();
            s.setDate(d);
            steps.add(s);
        }
        p.setSteps(steps);
        return p;
    }

    @Test
    void scorecardThrowsWhenMissingAndHandlesEmptyProjectsWithoutPaymentDelays() {
        when(clients.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.scorecard(99L)).isInstanceOf(ResourceNotFoundException.class);

        when(clients.findById(10L)).thenReturn(Optional.of(esn));
        when(projects.findByCompany(10L)).thenReturn(List.of());
        when(interactions.usualAnswerDays(1L)).thenReturn(Map.of());

        CompanyScorecardService.Scorecard sc = service.scorecard(10L);
        assertThat(sc.opportunities()).isZero();
        assertThat(sc.offerRate()).isNull();
        assertThat(sc.processDays()).isNull();
        assertThat(sc.marginMin()).isNull();
        assertThat(sc.paymentDays()).isNull();
        assertThat(sc.paidInvoices()).isZero();
    }

    @Test
    void scorecardComputesOfferRateEvenMedianMarginsAndPaymentDelays() {
        service.setPaymentDelays(paymentDelays);
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);

        Project wonMid = project(ProjectStatus.WON, finalClient, esn, 600, 750, base,
            null, base.plusDays(10)); // margin 20%, process 10d
        Project lostEsnClient = project(ProjectStatus.LOST, esn, null, 700, 1000, base,
            base.plusDays(20)); // margin 30%, process 20d
        Project offerNoMargin = project(ProjectStatus.OFFER, esn, null, null, 800, base); // open + offer
        Project withdrawnNegativeDays = project(ProjectStatus.WITHDRAWN, esn, null, 0, 800, base,
            base.minusDays(2)); // negative days filtered, dailyRate==0 ignored
        Project openNullCreated = project(ProjectStatus.INTERVIEW, esn, otherEsn, 800, 700, null); // other middleman
        Project invertedRateEsn = project(ProjectStatus.CONTACT, finalClient, esn, 800, 700, null); // clientDailyRate < dailyRate
        Project noClientNoMid = project(ProjectStatus.CONTACT, null, null, 600, 700, null); // both null
        Project wonNoCreated = project(ProjectStatus.WON, null, esn, 600, null, null); // null createdAt, null clientDailyRate

        when(clients.findById(10L)).thenReturn(Optional.of(esn));
        when(projects.findByCompany(10L)).thenReturn(List.of(
            wonMid, lostEsnClient, offerNoMargin, withdrawnNegativeDays, openNullCreated, invertedRateEsn, noClientNoMid, wonNoCreated));
        when(interactions.usualAnswerDays(1L)).thenReturn(Map.of(10L, 2));
        when(paymentDelays.byClient(1L)).thenReturn(List.of(
            new InvoiceDtos.PaymentDelay(99L, 5, 45L, 15L),
            new InvoiceDtos.PaymentDelay(10L, 4, 32L, 2L)));

        CompanyScorecardService.Scorecard sc = service.scorecard(10L);
        assertThat(sc.opportunities()).isEqualTo(8);
        assertThat(sc.open()).isEqualTo(4);
        assertThat(sc.won()).isEqualTo(2);
        // pastInterviews = 5 (2 WON + 1 OFFER + 1 LOST + 1 WITHDRAWN), offers = 3 -> 60%
        assertThat(sc.offerRate()).isEqualTo(60);
        // processes = [10, 20] -> even median = 15
        assertThat(sc.processDays()).isEqualTo(15);
        assertThat(sc.processes()).isEqualTo(2);
        assertThat(sc.marginMin()).isEqualTo(20);
        assertThat(sc.marginMax()).isEqualTo(30);
        assertThat(sc.margins()).isEqualTo(2);
        assertThat(sc.answerDays()).isEqualTo(2);
        assertThat(sc.paymentDays()).isEqualTo(32);
        assertThat(sc.paidInvoices()).isEqualTo(4);
    }

    @Test
    void scorecardComputesOddMedianAndSkipsFinalClientMarginsAndUnmatchedPaymentDelays() {
        service.setPaymentDelays(paymentDelays);
        LocalDateTime base = LocalDateTime.of(2026, 2, 1, 9, 0);

        Project p1 = project(ProjectStatus.WON, finalClient, null, 600, 800, base, base.plusDays(7));
        Project p2 = project(ProjectStatus.LOST, otherEsn, null, 600, 800, base, base.plusDays(15));
        Project p3 = project(ProjectStatus.WON, finalClient, null, 600, 800, base, base.plusDays(30));

        when(clients.findById(20L)).thenReturn(Optional.of(finalClient));
        when(projects.findByCompany(20L)).thenReturn(List.of(p1, p2, p3));
        when(interactions.usualAnswerDays(1L)).thenReturn(Map.of());
        when(paymentDelays.byClient(1L)).thenReturn(List.of(new InvoiceDtos.PaymentDelay(999L, 1, 10L, 0L)));

        CompanyScorecardService.Scorecard sc = service.scorecard(20L);
        assertThat(sc.processDays()).isEqualTo(15);
        assertThat(sc.processes()).isEqualTo(3);
        assertThat(sc.margins()).isZero();
        assertThat(sc.paymentDays()).isNull();
    }
}
