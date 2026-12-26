package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.ai.ApplicationPackAiService.Answer;
import dev.swirlit.indezy.ai.ApplicationPackAiService.Channel;
import dev.swirlit.indezy.ai.ApplicationPackAiService.Draft;
import dev.swirlit.indezy.dto.OfferRateMarketDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.OfferRateBenchmarkService;
import dev.swirlit.indezy.service.Transactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An application pack written with AI for an offer: the message fit for its channel, the screening answers and the rate. */
class ApplicationPackAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final JobOfferRepository offers = mock(JobOfferRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final OfferRateBenchmarkService market = mock(OfferRateBenchmarkService.class);
    private final ApplicationPackAiService service = new ApplicationPackAiService(ai, Transactions.inline(), offers, users, freelances,
        market, Clock.fixed(Instant.parse("2026-11-30T23:30:00Z"), ZoneOffset.UTC));
    private final JobOffer offer = new JobOffer();

    @BeforeEach
    void setUp() {
        offer.setTitle("Lead Java");
        offer.setSkills(List.of("Java", "Kafka"));
        offer.setRegionCode("84");
        offer.setRateMax(700);
        when(offers.findById(5L)).thenReturn(Optional.of(offer));
        User user = new User();
        user.setFirstName("Ada");
        user.setSkills(List.of("Java"));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(freelances.findAvailabilityDate(7L)).thenReturn(Optional.of(LocalDate.of(2027, 1, 4)));
    }

    private void answers(Draft draft) {
        when(ai.structured(anyLong(), eq(AiFeature.MESSAGE), any(), any(), eq(Draft.class), anyLong(), any())).thenReturn(draft);
    }

    private String context() {
        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(anyLong(), eq(AiFeature.MESSAGE), any(), context.capture(), eq(Draft.class), anyLong(), any());
        return context.getValue();
    }

    @Test
    void writesTheEsnEmailWithItsSubjectAndKeepsTheAnswersAndReasonsWithinBounds() {
        when(market.compare(1, 1, "84", "Java")).thenReturn(new OfferRateMarketDto(0, 640, 30, "java", "Auvergne-Rhône-Alpes"));
        answers(new Draft("  Candidature Lead Java  ", "  Bonjour,  ",
            Arrays.asList(new Answer(" Disponibilité ? ", " Janvier "), new Answer(" ", "ignorée"), new Answer("TJM ?", null), null),
            -10, Arrays.asList(" marché ", null, " ", "expérience", "Kafka", "Lyon")));

        Draft draft = service.pack(1L, 7L, 5L, Channel.ESN_EMAIL, DocumentLanguage.FR);

        assertThat(draft.subject()).isEqualTo("Candidature Lead Java");
        assertThat(draft.message()).isEqualTo("Bonjour,");
        assertThat(draft.screening()).containsExactly(new Answer("Disponibilité ?", "Janvier"), new Answer("TJM ?", ""));
        assertThat(draft.rate()).isZero();
        assertThat(draft.rateReasons()).containsExactly("marché", "expérience", "Kafka");
        assertThat(context()).startsWith("Answer in French. Today is 2026-12-01.\nChannel: an email to the ESN's recruiter")
            .contains("Rate: ? to 700 EUR\n").contains("Name: Ada\n").contains("Available from: 2027-01-04\n")
            .contains("Market: the median daily rate of open offers naming java first is 640 EUR over 30 offers.\n");
    }

    @Test
    void cutsALinkedInMessageAtAWordWithinItsLimitAndDropsTheSubject() {
        String words = "Bonjour, je suis disponible pour cette mission Java à Lyon. ".repeat(10);
        answers(new Draft("Sujet", words, null, 650, null));

        Draft draft = service.pack(1L, 7L, 5L, Channel.LINKEDIN, DocumentLanguage.EN);

        assertThat(draft.subject()).isEmpty();
        assertThat(draft.message()).hasSizeLessThanOrEqualTo(ApplicationPackAiService.LINKEDIN_MAX).endsWith("…")
            .doesNotEndWith(" …").startsWith("Bonjour, je suis");
        assertThat(draft.message().substring(0, draft.message().length() - 1)).isEqualTo(words.substring(0, draft.message().length() - 1));
        assertThat(draft.screening()).isEmpty();
        assertThat(draft.rateReasons()).isEmpty();
        assertThat(draft.rate()).isEqualTo(650);
        assertThat(context()).contains("Channel: a LinkedIn message of 300 characters at most");
    }

    @Test
    void cutsALinkedInMessageWithoutSpacesAtItsLimitAndLeavesAShortOneWhole() {
        answers(new Draft(null, "x".repeat(400), null, 0, null));
        assertThat(service.pack(1L, 7L, 5L, Channel.LINKEDIN, DocumentLanguage.FR).message()).isEqualTo("x".repeat(299) + "…");

        offer.setSkills(List.of());
        offer.setRateMax(null);
        when(freelances.findAvailabilityDate(7L)).thenReturn(Optional.empty());
        answers(new Draft(null, "Bonjour Léa", null, 0, null));
        Draft draft = service.pack(1L, 7L, 5L, Channel.MALT, DocumentLanguage.FR);
        assertThat(draft.message()).isEqualTo("Bonjour Léa");
        assertThat(draft.subject()).isEmpty();

        when(offers.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.pack(1L, 7L, 9L, Channel.MALT, DocumentLanguage.FR)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void writesAnApplicationPackForAPipelineProject() {
        dev.swirlit.indezy.repository.ProjectRepository projectRepo = mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        service.setProjects(projectRepo);
        dev.swirlit.indezy.model.Project project = new dev.swirlit.indezy.model.Project();
        project.setId(12L);
        project.setRole("Architecte Cloud");
        project.setTechStack("Java, Kubernetes");
        project.setDailyRate(720);
        project.setDescription("Mission externe LinkedIn");
        dev.swirlit.indezy.model.Client client = new dev.swirlit.indezy.model.Client();
        client.setCompanyName("Banque Directe");
        project.setClient(client);
        when(projectRepo.findById(12L)).thenReturn(Optional.of(project));
        when(market.compare(1, 1, null, "Java")).thenReturn(new OfferRateMarketDto(0, 680, 20, "java", null));
        answers(new Draft("Objet", "Bonjour Banque Directe", List.of(new Answer("Dispo ?", "Janvier")), 750, List.of("Expertise cloud")));

        Draft draft = service.packProject(1L, 7L, 12L, Channel.ESN_EMAIL, DocumentLanguage.FR);

        assertThat(draft.subject()).isEqualTo("Objet");
        assertThat(draft.message()).isEqualTo("Bonjour Banque Directe");
        assertThat(draft.rate()).isEqualTo(750);
        assertThat(context()).contains("Title: Architecte Cloud").contains("Company: Banque Directe").contains("Rate: 720 EUR");
    }

    @Test
    void coversProjectAndOfferContextVariantsForfaitNullRepoAndShortLinkedIn() {
        // packProject without ProjectRepository set throws 404
        assertThatThrownBy(() -> service.packProject(1L, 7L, 12L, Channel.MALT, DocumentLanguage.FR))
            .isInstanceOf(ResourceNotFoundException.class);

        dev.swirlit.indezy.repository.ProjectRepository projectRepo = mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        service.setProjects(projectRepo);

        // FORFAIT project with middleman + client, remoteDaysPerMonth, fixedBudget, EN language, short LinkedIn + null question
        dev.swirlit.indezy.model.Project forfaitProj = new dev.swirlit.indezy.model.Project();
        forfaitProj.setId(20L);
        forfaitProj.setRole("Audit");
        forfaitProj.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitProj.setFixedBudget(15000);
        forfaitProj.setRemoteDaysPerMonth(10);
        dev.swirlit.indezy.model.Client esn = new dev.swirlit.indezy.model.Client();
        esn.setCompanyName("ESN Alpha");
        dev.swirlit.indezy.model.Client finalClient = new dev.swirlit.indezy.model.Client();
        finalClient.setCompanyName("Banque Finale");
        forfaitProj.setMiddleman(esn);
        forfaitProj.setClient(finalClient);
        when(projectRepo.findById(20L)).thenReturn(Optional.of(forfaitProj));
        answers(new Draft("Sub", "Short LinkedIn message", List.of(new Answer(null, "ignored")), 500, List.of()));
        Draft shortLi = service.packProject(1L, 7L, 20L, Channel.LINKEDIN, DocumentLanguage.EN);
        assertThat(shortLi.message()).isEqualTo("Short LinkedIn message");
        assertThat(shortLi.screening()).isEmpty();

        // REGIE project with empty techStack skips market lookup
        dev.swirlit.indezy.model.Project noStackRegie = new dev.swirlit.indezy.model.Project();
        noStackRegie.setId(21L);
        noStackRegie.setRole("PMO");
        noStackRegie.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE);
        when(projectRepo.findById(21L)).thenReturn(Optional.of(noStackRegie));
        assertThat(service.packProject(1L, 7L, 21L, Channel.MALT, DocumentLanguage.FR).message()).isEqualTo("Short LinkedIn message");

        // Direct static context tests covering remaining projectContext and offer context branches
        User user = new User();
        user.setFirstName("Ada");
        user.setTargetDailyRate(700);
        user.setSkills(List.of("Java"));
        dev.swirlit.indezy.model.Project p2 = new dev.swirlit.indezy.model.Project();
        p2.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        p2.setFixedBudget(0);
        p2.setMiddleman(esn);
        assertThat(ApplicationPackAiService.projectContext(p2, user, null, null, Channel.MALT, DocumentLanguage.EN, LocalDate.of(2026, 12, 1)))
            .contains("Company: ESN Alpha\n", "Budget: not stated", "Target daily rate: 700 EUR", "Available from: not set");

        p2.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE);
        p2.setDailyRate(0);
        p2.setMiddleman(new dev.swirlit.indezy.model.Client());
        assertThat(ApplicationPackAiService.projectContext(p2, user, null, null, Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 12, 1)))
            .contains("Rate: not stated", "Company: \n");
        p2.setDailyRate(null);
        assertThat(ApplicationPackAiService.projectContext(p2, user, null, null, Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 12, 1)))
            .contains("Rate: not stated");
        p2.setFixedBudget(null);
        p2.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        assertThat(ApplicationPackAiService.projectContext(p2, user, null, null, Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 12, 1)))
            .contains("Budget: not stated");

        // JobOffer context with FORFAIT (stated & not stated) and REGIE with rateMin only & remoteDaysPerWeek
        JobOffer forfaitOffer = new JobOffer();
        forfaitOffer.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitOffer.setRemoteDaysPerWeek(3);
        assertThat(ApplicationPackAiService.context(forfaitOffer, user, null, null, Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 12, 1)))
            .contains("Budget: not stated", "3 remote days a week");
        forfaitOffer.setBudgetMin(10000);
        assertThat(ApplicationPackAiService.context(forfaitOffer, user, null, null, Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 12, 1)))
            .contains("Budget: 10000 to ? EUR");
        forfaitOffer.setBudgetMin(null);
        forfaitOffer.setBudgetMax(20000);
        assertThat(ApplicationPackAiService.context(forfaitOffer, user, null, null, Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 12, 1)))
            .contains("Budget: ? to 20000 EUR");
        JobOffer minRateOffer = new JobOffer();
        minRateOffer.setRateMin(600);
        assertThat(ApplicationPackAiService.context(minRateOffer, user, null, null, Channel.MALT, DocumentLanguage.FR, LocalDate.of(2026, 12, 1)))
            .contains("Rate: 600 to ? EUR");
    }
}
