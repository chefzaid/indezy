package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.CommuteInfoDto;
import dev.swirlit.indezy.dto.CompanyHealthDto;
import dev.swirlit.indezy.dto.NonSolicitationDto;
import dev.swirlit.indezy.dto.OfferRateMarketDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.TravelMode;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.CommuteService;
import dev.swirlit.indezy.service.CompanyHealthService;
import dev.swirlit.indezy.service.CompanyScorecardService;
import dev.swirlit.indezy.service.NonSolicitationService;
import dev.swirlit.indezy.service.OfferRateBenchmarkService;
import dev.swirlit.indezy.service.Transactions;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NegotiationAndPackAiBranchTest {

    private static Transactions immediateTx() {
        Transactions tx = mock(Transactions.class);
        when(tx.read(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        return tx;
    }

    @Test
    void negotiationAiCoversWorkspaceSignalsMarginsAndExceptions() {
        AiService ai = mock(AiService.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        UserRepository users = mock(UserRepository.class);
        OfferRateBenchmarkService market = mock(OfferRateBenchmarkService.class);
        CompanyHealthService health = mock(CompanyHealthService.class);
        CompanyScorecardService scorecard = mock(CompanyScorecardService.class);
        NonSolicitationService nonSolicit = mock(NonSolicitationService.class);
        CommuteService commute = mock(CommuteService.class);

        NegotiationAiService service = new NegotiationAiService(ai, immediateTx(), projects, users, market);
        service.setWorkspaceSignals(health, scorecard, nonSolicit, commute);

        Freelance freelance = new Freelance();
        freelance.setId(1L);
        freelance.setEmail("z@ex.com");
        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setTargetDailyRate(700);
        Client client = new Client();
        client.setId(10L);
        client.setCompanyName("EndClient");
        client.setSiren("123456789");
        Client esn = new Client();
        esn.setId(11L);
        esn.setCompanyName("EsnCo");
        esn.setSiren("987654321");

        Project p1 = new Project();
        p1.setId(50L);
        p1.setRole("Lead");
        p1.setTechStack("Java, Spring");
        p1.setFreelance(freelance);
        p1.setClient(client);
        p1.setMiddleman(esn);
        p1.setPricingKind(OfferPricingKind.FORFAIT);
        p1.setFixedBudget(20000);
        p1.setOfferedDailyRate(600);
        p1.setAskedDailyRate(700);
        p1.setClientDailyRate(800);
        p1.setDurationInMonths(6);
        p1.setStatus(ProjectStatus.OFFER);
        p1.setDescription("Desc");

        when(projects.findById(50L)).thenReturn(Optional.of(p1));
        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(user));
        when(market.compare(1, 1, null, "Java")).thenReturn(new OfferRateMarketDto(5, 680, 12, "Java", "IDF"));
        when(scorecard.scorecard(10L)).thenReturn(new CompanyScorecardService.Scorecard(3, 1, 2, 75, 10, 2, null, null, 0, null, null, 0));
        when(scorecard.scorecard(11L)).thenReturn(new CompanyScorecardService.Scorecard(0, 0, 0, null, null, 0, null, null, 0, null, null, 0));
        when(health.check("123456789")).thenReturn(new CompanyHealthDto(true, true, null, null));
        when(health.check("987654321")).thenReturn(new CompanyHealthDto(true, false, CompanyHealthDto.Procedure.REDRESSEMENT, LocalDate.now()));
        when(nonSolicit.forFreelance(eq(1L), any())).thenReturn(List.of(
            new NonSolicitationDto(50L, 1L, "M", "EsnCo", "EndClient", 12, LocalDate.of(2027, 1, 1)),
            new NonSolicitationDto(99L, 2L, "Other", "X", "Y", 6, null)));
        when(commute.getProjectCommute(50L)).thenReturn(List.of(
            CommuteInfoDto.builder().travelMode(TravelMode.TRANSIT).durationInSeconds(2400).build(),
            CommuteInfoDto.builder().travelMode(TravelMode.DRIVING).durationInSeconds(0).build()));
        when(ai.structured(any(), eq(AiFeature.NEGOTIATION), any(), any(), eq(NegotiationAiService.Answer.class), anyLong(), any()))
            .thenReturn(new NegotiationAiService.Answer(720, 800, "Hold firm", List.of("Arg 1", "   ")));

        NegotiationAiService.Preparation prep = service.prepare(1L, 50L, DocumentLanguage.EN);
        assertThat(prep.counterOffer()).isEqualTo(720);
        assertThat(prep.walkAway()).isEqualTo(720);
        assertThat(prep.marginEuros()).isEqualTo(200);
        assertThat(prep.marginPercent()).isEqualTo(25);
        assertThat(prep.arguments()).containsExactly("Arg 1");

        Project p2 = new Project();
        p2.setId(51L);
        p2.setRole("Bare");
        p2.setTechStack("  ");
        p2.setClient(client);
        p2.setMiddleman(esn);
        p2.setDailyRate(500);
        p2.setClientDailyRate(0);
        p2.setStatus(ProjectStatus.CONTACT);
        when(projects.findById(51L)).thenReturn(Optional.of(p2));
        when(scorecard.scorecard(any())).thenThrow(new RuntimeException("boom"));
        when(health.check(any())).thenThrow(new RuntimeException("boom"));
        when(nonSolicit.forFreelance(any(), any())).thenThrow(new RuntimeException("boom"));
        when(commute.getProjectCommute(51L)).thenThrow(new RuntimeException("boom"));
        when(ai.structured(any(), eq(AiFeature.NEGOTIATION), any(), any(), eq(NegotiationAiService.Answer.class), anyLong(), any()))
            .thenReturn(new NegotiationAiService.Answer(0, 550, null, null));

        NegotiationAiService.Preparation prep2 = service.prepare(1L, 51L, DocumentLanguage.FR);
        assertThat(prep2.counterOffer()).isZero();
        assertThat(prep2.walkAway()).isEqualTo(550);
        assertThat(prep2.marginPercent()).isNull();
        assertThat(prep2.marketMedian()).isZero();
    }

    @Test
    void applicationPackAiCoversOfferAndProjectChannelsForfaitAndTruncation() {
        AiService ai = mock(AiService.class);
        JobOfferRepository offers = mock(JobOfferRepository.class);
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        OfferRateBenchmarkService market = mock(OfferRateBenchmarkService.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

        ApplicationPackAiService service = new ApplicationPackAiService(ai, immediateTx(), offers, users, freelances, market, clock);
        assertThatThrownBy(() -> service.packProject(1L, 1L, 10L, ApplicationPackAiService.Channel.MALT, DocumentLanguage.FR))
            .isInstanceOf(ResourceNotFoundException.class);
        service.setProjects(projects);

        User user = new User();
        user.setId(1L);
        user.setFirstName("Zaid");
        user.setPosition("Architect");
        user.setSkills(List.of("Java"));
        user.setTargetDailyRate(750);
        user.setCity("Paris");
        user.setBio("Experienced");
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(freelances.findAvailabilityDate(1L)).thenReturn(Optional.of(LocalDate.of(2026, 11, 1)));
        when(market.compare(anyInt(), anyInt(), any(), any())).thenReturn(new OfferRateMarketDto(0, 680, 10, "Java", null));

        JobOffer forfaitOffer = new JobOffer();
        forfaitOffer.setId(10L);
        forfaitOffer.setTitle("Site");
        forfaitOffer.setCompany("Acme");
        forfaitOffer.setPricingKind(OfferPricingKind.FORFAIT);
        forfaitOffer.setBudgetMin(5000);
        forfaitOffer.setBudgetMax(10000);
        forfaitOffer.setWorkMode(WorkMode.REMOTE);
        forfaitOffer.setRemoteDaysPerWeek(5);
        forfaitOffer.setSkills(List.of("Java"));

        JobOffer emptyRegieOffer = new JobOffer();
        emptyRegieOffer.setId(11L);
        emptyRegieOffer.setTitle("Dev");
        emptyRegieOffer.setPricingKind(OfferPricingKind.REGIE);
        emptyRegieOffer.setSkills(List.of());
        when(offers.findById(10L)).thenReturn(Optional.of(forfaitOffer));
        when(offers.findById(11L)).thenReturn(Optional.of(emptyRegieOffer));

        String longWords = "Bonjour intéressé par cette mission freelance Java Spring Boot ".repeat(8);
        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(ApplicationPackAiService.Draft.class), anyLong(), any()))
            .thenReturn(new ApplicationPackAiService.Draft("Ignored", longWords,
                List.of(new ApplicationPackAiService.Answer("Rate?", "750"), new ApplicationPackAiService.Answer(" ", "skip")),
                -10, List.of("Reason 1", "  ")));
        ApplicationPackAiService.Draft li1 = service.pack(1L, 1L, 10L, ApplicationPackAiService.Channel.LINKEDIN, DocumentLanguage.EN);
        assertThat(li1.subject()).isEmpty();
        assertThat(li1.message()).endsWith("…").hasSizeLessThanOrEqualTo(ApplicationPackAiService.LINKEDIN_MAX);
        assertThat(li1.rate()).isZero();
        assertThat(li1.screening()).hasSize(1);

        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(ApplicationPackAiService.Draft.class), anyLong(), any()))
            .thenReturn(new ApplicationPackAiService.Draft("Sub", "X".repeat(350), null, 700, null));
        ApplicationPackAiService.Draft li2 = service.pack(1L, 1L, 11L, ApplicationPackAiService.Channel.LINKEDIN, DocumentLanguage.FR);
        assertThat(li2.message()).hasSize(ApplicationPackAiService.LINKEDIN_MAX).endsWith("…");
    }

    @Test
    void applicationPackAiCoversProjectChannelsAndMinimalContexts() {
        AiService ai = mock(AiService.class);
        JobOfferRepository offers = mock(JobOfferRepository.class);
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        OfferRateBenchmarkService market = mock(OfferRateBenchmarkService.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);

        ApplicationPackAiService service = new ApplicationPackAiService(ai, immediateTx(), offers, users, freelances, market, clock);
        service.setProjects(projects);

        User user = new User();
        user.setId(1L);
        user.setFirstName("Zaid");
        user.setSkills(List.of("Java"));
        user.setTargetDailyRate(750);
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(freelances.findAvailabilityDate(1L)).thenReturn(Optional.of(LocalDate.of(2026, 11, 1)));
        when(market.compare(anyInt(), anyInt(), any(), any())).thenReturn(new OfferRateMarketDto(0, 680, 10, "Java", null));

        Client client = new Client();
        client.setCompanyName("EndClient");
        Client esn = new Client();
        esn.setCompanyName("EsnCo");

        Project pForfait = new Project();
        pForfait.setId(20L);
        pForfait.setRole("Build");
        pForfait.setMiddleman(esn);
        pForfait.setClient(client);
        pForfait.setPricingKind(OfferPricingKind.FORFAIT);
        pForfait.setFixedBudget(15000);
        pForfait.setRemoteDaysPerMonth(12);
        pForfait.setTechStack("Java");

        Project pRegie = new Project();
        pRegie.setId(21L);
        pRegie.setRole("API");
        pRegie.setClient(client);
        pRegie.setPricingKind(OfferPricingKind.REGIE);
        pRegie.setDailyRate(700);
        pRegie.setTechStack("Java, AWS");

        Project pBare = new Project();
        pBare.setId(22L);
        pBare.setRole("Bare");
        pBare.setMiddleman(esn);
        pBare.setPricingKind(OfferPricingKind.FORFAIT);
        pBare.setFixedBudget(0);
        pBare.setTechStack(" ");

        when(projects.findById(20L)).thenReturn(Optional.of(pForfait));
        when(projects.findById(21L)).thenReturn(Optional.of(pRegie));
        when(projects.findById(22L)).thenReturn(Optional.of(pBare));
        when(ai.structured(any(), eq(AiFeature.MESSAGE), any(), any(), eq(ApplicationPackAiService.Draft.class), anyLong(), any()))
            .thenReturn(new ApplicationPackAiService.Draft(" ESN Subject ", " Hello ", List.of(), 700, List.of("Strong match")));

        ApplicationPackAiService.Draft esnDraft = service.packProject(1L, 1L, 20L, ApplicationPackAiService.Channel.ESN_EMAIL, DocumentLanguage.EN);
        assertThat(esnDraft.subject()).isEqualTo("ESN Subject");
        assertThat(service.packProject(1L, 1L, 21L, ApplicationPackAiService.Channel.MALT, DocumentLanguage.FR).subject()).isEmpty();
        assertThat(service.packProject(1L, 1L, 22L, ApplicationPackAiService.Channel.MALT, DocumentLanguage.FR).message()).isEqualTo("Hello");

        User minimalUser = new User();
        minimalUser.setId(2L);
        minimalUser.setSkills(List.of());
        JobOffer minOffer = new JobOffer();
        minOffer.setPricingKind(OfferPricingKind.FORFAIT);
        minOffer.setSkills(List.of());
        assertThat(ApplicationPackAiService.context(
            minOffer, minimalUser, null, null, ApplicationPackAiService.Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 10, 15)))
            .contains("not stated", "not set");
        Project minProj = new Project();
        minProj.setPricingKind(OfferPricingKind.REGIE);
        minProj.setDailyRate(0);
        assertThat(ApplicationPackAiService.projectContext(
            minProj, minimalUser, null, null, ApplicationPackAiService.Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 10, 15)))
            .contains("not stated", "not set");
    }
}
