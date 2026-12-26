package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.OfferRateMarketDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.OfferRateBenchmarkService;
import dev.swirlit.indezy.service.Transactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An opportunity weighed against the member's profile and priorities: what the AI reads, and its answer kept within bounds. */
class FitAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OfferRateBenchmarkService market = mock(OfferRateBenchmarkService.class);
    private final FitAiService service = new FitAiService(ai, Transactions.inline(), projects, users, market);
    private final Project project = new Project();

    @BeforeEach
    void setUp() {
        Freelance freelance = new Freelance();
        freelance.setEmail("ada@example.com");
        project.setFreelance(freelance);
        project.setRole("Lead Java");
        project.setTechStack("Java, Kafka");
        project.setDailyRate(650);
        project.setDescription("d".repeat(7_000));
        Client client = new Client();
        client.setCity("Lyon");
        project.setClient(client);
        when(projects.findById(4L)).thenReturn(Optional.of(project));
        when(ai.structured(anyLong(), eq(AiFeature.FIT), any(), any(), eq(FitAiService.Fit.class), anyLong(), any()))
            .thenReturn(new FitAiService.Fit(140, "  Allez-y  ", List.of(" a ", "b", "c", "d", "e", "f"), null,
                Arrays.asList(" ", null, "rythme"), List.of(), null, -50));
    }

    private String context() {
        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(anyLong(), eq(AiFeature.FIT), any(), context.capture(), eq(FitAiService.Fit.class), anyLong(), any());
        return context.getValue();
    }

    @Test
    void keepsTheAnswerWithinBounds() {
        FitAiService.Fit fit = service.weigh(1L, 4L, DocumentLanguage.FR, null);

        assertThat(fit.score()).isEqualTo(100);
        assertThat(fit.verdict()).isEqualTo("Allez-y");
        assertThat(fit.pros()).containsExactly("a", "b", "c", "d", "e");
        assertThat(fit.cons()).isEmpty();
        assertThat(fit.softCriteria()).containsExactly("rythme");
        assertThat(fit.rateAdvice()).isEmpty();
        assertThat(fit.suggestedRate()).isZero();
    }

    @Test
    void givesTheMissionTheProfileTheMarketAndThePriorities() {
        User user = new User();
        user.setSkills(List.of("Java", "Kafka"));
        user.setSkillDetails(Map.of("Java", new SkillDetail(null, 12)));
        user.setTargetDailyRate(700);
        user.setCity("Villeurbanne");
        user.setBio("Lead");
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
        when(market.compare(650, 650, null, "Java")).thenReturn(new OfferRateMarketDto(5, 620, 40, "java", null));

        service.weigh(1L, 4L, DocumentLanguage.EN, "  " + "p".repeat(1_200) + "  ");

        String context = context();
        assertThat(context).startsWith("Answer in English.\n<mission>\nRole: Lead Java\nStack: Java, Kafka\nDaily rate: 650 EUR\n")
            .contains("Work mode: unknown\n").contains("Place: Lyon\n").contains("Start: unknown, duration: unknown\n")
            .contains("Skills: Java (12 years), Kafka\n").contains("Target daily rate: 700 EUR\n").contains("Lives in: Villeurbanne\n")
            .contains("Market: the median daily rate of open offers naming java first is 620 EUR over 40 offers.\n")
            .contains("<priorities>\n" + "p".repeat(FitAiService.PRIORITIES_MAX) + "\n</priorities>\n");
        // The description capped, the rest of a long one left out.
        assertThat(context).contains("d".repeat(6_000) + "\n</mission>").doesNotContain("d".repeat(6_001));
    }

    @Test
    void weighsWithoutAProfileARateOrPriorities() {
        project.setDailyRate(null);
        project.setTechStack(null);
        project.setClient(null);
        when(users.findByEmail(any())).thenReturn(Optional.empty());

        service.weigh(1L, 4L, DocumentLanguage.FR, "   ");

        String context = context();
        assertThat(context).startsWith("Answer in French.\n").contains("Daily rate: unknown\n").contains("Place: \n")
            .contains("<profile>\n</profile>\n").doesNotContain("Market:").doesNotContain("<priorities>");
        when(projects.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.weigh(1L, 9L, DocumentLanguage.FR, null)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void enrichesPromptWithWorkspaceSignalsAndForfaitPricing() {
        var health = mock(dev.swirlit.indezy.service.CompanyHealthService.class);
        var scorecard = mock(dev.swirlit.indezy.service.CompanyScorecardService.class);
        var nonSolicit = mock(dev.swirlit.indezy.service.NonSolicitationService.class);
        var commute = mock(dev.swirlit.indezy.service.CommuteService.class);
        service.setWorkspaceSignals(health, scorecard, nonSolicit, commute);

        project.setId(4L);
        project.getFreelance().setId(1L);
        project.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        project.setFixedBudget(25_000);
        project.setRemoteDaysPerMonth(12);
        project.setDurationInMonths(6);

        Client client = project.getClient();
        client.setId(10L);
        client.setCompanyName("ClosedCorp");
        client.setIsBlacklisted(true);
        client.setBlacklistReason("Late payer");
        client.setSiren("123456789");

        Client esn = new Client();
        esn.setId(11L);
        esn.setCompanyName("RiskEsn");
        esn.setSiren("987654321");
        project.setMiddleman(esn);

        when(scorecard.scorecard(10L)).thenReturn(new dev.swirlit.indezy.service.CompanyScorecardService.Scorecard(
            3, 1, 1, 50, 14, 2, null, null, 0, null, null, 0));
        when(scorecard.scorecard(11L)).thenThrow(new RuntimeException("err"));
        when(health.check("123456789")).thenReturn(new dev.swirlit.indezy.dto.CompanyHealthDto(true, true, null, null));
        when(health.check("987654321")).thenReturn(new dev.swirlit.indezy.dto.CompanyHealthDto(
            true, false, dev.swirlit.indezy.dto.CompanyHealthDto.Procedure.REDRESSEMENT, java.time.LocalDate.of(2026, 1, 1)));
        when(nonSolicit.forFreelance(eq(1L), any())).thenReturn(List.of(
            new dev.swirlit.indezy.dto.NonSolicitationDto(4L, 2L, "Old", "RiskEsn", "ClosedCorp", 12, java.time.LocalDate.of(2027, 1, 1))));
        when(commute.getProjectCommute(4L)).thenReturn(List.of(dev.swirlit.indezy.dto.CommuteInfoDto.builder()
            .travelMode(dev.swirlit.indezy.model.enums.TravelMode.TRANSIT)
            .durationInSeconds(2400).rushDurationInSeconds(3000).build()));

        service.weigh(1L, 4L, DocumentLanguage.EN, null);

        String ctx = context();
        assertThat(ctx)
            .contains("Pricing: fixed price (forfait), budget: 25000 EUR")
            .contains("ClosedCorp) is blacklisted: Late payer")
            .contains("legal health (ClosedCorp): CLOSED")
            .contains("legal health (RiskEsn): REDRESSEMENT")
            .contains("Active non-solicitation clause with RiskEsn")
            .contains("Commute (TRANSIT): 40 min (rush: 50 min)");
    }

    @Test
    void coversForfaitUnknownBudgetNullFreelanceSignalExceptionsAndEdgeNullBranches() {
        var health = mock(dev.swirlit.indezy.service.CompanyHealthService.class);
        var scorecard = mock(dev.swirlit.indezy.service.CompanyScorecardService.class);
        var nonSolicit = mock(dev.swirlit.indezy.service.NonSolicitationService.class);
        var commute = mock(dev.swirlit.indezy.service.CommuteService.class);
        service.setWorkspaceSignals(health, scorecard, nonSolicit, commute);

        // Null freelance, FORFAIT with null fixedBudget, blacklisted without reason, scorecard with 0 opps & null processDays,
        // unchecked/healthy companyHealth, exceptions on health/nonSolicit/commute, commute with null rush & zero duration
        project.setId(4L);
        project.setFreelance(null);
        project.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        project.setFixedBudget(null);
        Client client = project.getClient();
        client.setId(10L);
        client.setCompanyName("BlankCorp");
        client.setIsBlacklisted(true);
        client.setBlacklistReason(null);
        client.setSiren("   ");

        Client esn = new Client();
        esn.setId(11L);
        esn.setCompanyName("ThrowCorp");
        esn.setSiren("111222333");
        project.setMiddleman(esn);

        when(scorecard.scorecard(10L)).thenReturn(new dev.swirlit.indezy.service.CompanyScorecardService.Scorecard(
            0, 0, 0, 0, null, 0, null, null, 0, null, null, 0));
        when(scorecard.scorecard(11L)).thenReturn(new dev.swirlit.indezy.service.CompanyScorecardService.Scorecard(
            2, 0, 0, 0, null, 0, null, null, 0, null, null, 0));
        when(health.check("111222333")).thenThrow(new RuntimeException("down"));
        when(commute.getProjectCommute(4L)).thenReturn(List.of(
            dev.swirlit.indezy.dto.CommuteInfoDto.builder().travelMode(dev.swirlit.indezy.model.enums.TravelMode.DRIVING)
                .durationInSeconds(0).build(),
            dev.swirlit.indezy.dto.CommuteInfoDto.builder().travelMode(dev.swirlit.indezy.model.enums.TravelMode.DRIVING)
                .durationInSeconds(1200).rushDurationInSeconds(null).build()));

        service.weigh(1L, 4L, DocumentLanguage.FR, null);
        String ctx1 = context();
        assertThat(ctx1).contains("Pricing: fixed price (forfait), budget: unknown")
            .contains("BlankCorp) is blacklisted\n")
            .contains("ESN history (ThrowCorp): 2 opportunities, 0 won\n")
            .contains("Commute (DRIVING): 20 min\n");

        // Second pass: non-matching nonSolicit clause + null endsOn + nonSolicit/commute throwing + healthy/unchecked health + user with null target & null years
        Freelance f = new Freelance();
        f.setId(1L);
        f.setEmail("u@ex.com");
        project.setFreelance(f);
        project.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE);
        project.setDailyRate(0);
        User user = new User();
        user.setSkills(List.of("Java"));
        user.setSkillDetails(Map.of("Java", new SkillDetail(dev.swirlit.indezy.model.enums.SkillLevel.EXPERT, null)));
        user.setTargetDailyRate(null);
        assertThat(AvailabilityAiService.context(user, java.time.LocalDate.of(2026, 11, 1), DocumentLanguage.FR))
            .contains("Skills: Java\n");
        when(users.findByEmail("u@ex.com")).thenReturn(Optional.of(user));
        when(nonSolicit.forFreelance(eq(1L), any())).thenReturn(List.of(
            new dev.swirlit.indezy.dto.NonSolicitationDto(999L, 2L, "Other", "E", "C", 6, null),
            new dev.swirlit.indezy.dto.NonSolicitationDto(4L, 2L, "Mine", "E", "C", 6, null)));
        doReturn(new dev.swirlit.indezy.dto.CompanyHealthDto(true, false, null, null)).when(health).check("111222333");
        doThrow(new RuntimeException("scorecard down")).when(scorecard).scorecard(10L);
        doThrow(new RuntimeException("commute down")).when(commute).getProjectCommute(4L);
        service.weigh(1L, 4L, DocumentLanguage.FR, null);

        doThrow(new RuntimeException("ns down")).when(nonSolicit).forFreelance(eq(1L), any());
        doReturn(new dev.swirlit.indezy.dto.CompanyHealthDto(false, false, null, null)).when(health).check("111222333");
        service.weigh(1L, 4L, DocumentLanguage.FR, null);

        // Fit compact constructor with null lists
        FitAiService.Fit nullLists = new FitAiService.Fit(50, "ok", null, null, null, null, "adv", 600);
        assertThat(nullLists.pros()).isEmpty();
        assertThat(nullLists.questions()).isEmpty();

        // Remaining null guards: positive dailyRate + blank techStack, workAddress set, null projectId, null commute duration, null clientId, null health
        project.setId(null);
        project.setDailyRate(650);
        project.setTechStack("   ");
        project.setWorkAddress("10 rue de Lyon");
        client.setId(null);
        esn.setId(null);
        doReturn(null).when(health).check("111222333");
        doReturn(List.of(
            new dev.swirlit.indezy.dto.NonSolicitationDto(4L, 2L, "M", "E", "C", 6, null)))
            .when(nonSolicit).forFreelance(eq(1L), any());
        service.weigh(1L, 4L, DocumentLanguage.FR, null);

        project.setId(4L);
        doReturn(List.of(
            dev.swirlit.indezy.dto.CommuteInfoDto.builder().travelMode(dev.swirlit.indezy.model.enums.TravelMode.DRIVING)
                .durationInSeconds(null).build()))
            .when(commute).getProjectCommute(4L);
        service.weigh(1L, 4L, DocumentLanguage.FR, null);
    }
}
