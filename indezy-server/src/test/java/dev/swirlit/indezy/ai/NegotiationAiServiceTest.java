package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.OfferRateMarketDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.OfferRateBenchmarkService;
import dev.swirlit.indezy.service.Transactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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

/** A daily rate negotiation prepared with AI: the ESN's margin, the market, and a walk-away rate never above the counter-offer. */
class NegotiationAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OfferRateBenchmarkService market = mock(OfferRateBenchmarkService.class);
    private final NegotiationAiService service = new NegotiationAiService(ai, Transactions.inline(), projects, users, market);
    private final Project project = new Project();

    @BeforeEach
    void setUp() {
        Freelance freelance = new Freelance();
        freelance.setEmail("ada@example.com");
        project.setFreelance(freelance);
        project.setRole("Lead Java");
        project.setTechStack("Java; Kafka");
        project.setStatus(ProjectStatus.OFFER);
        project.setOfferedDailyRate(550);
        project.setClientDailyRate(800);
        Client esn = new Client();
        esn.setCompanyName("ESN Conseil");
        project.setMiddleman(esn);
        when(projects.findById(4L)).thenReturn(Optional.of(project));
    }

    private void answers(NegotiationAiService.Answer answer) {
        when(ai.structured(anyLong(), eq(AiFeature.NEGOTIATION), any(), any(), eq(NegotiationAiService.Answer.class), anyLong(), any()))
            .thenReturn(answer);
    }

    private String context() {
        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(anyLong(), eq(AiFeature.NEGOTIATION), any(), context.capture(), eq(NegotiationAiService.Answer.class),
            anyLong(), any());
        return context.getValue();
    }

    @Test
    void givesTheMarginAndTheMarketAndKeepsTheWalkAwayAtMostTheCounterOffer() {
        User user = new User();
        user.setTargetDailyRate(650);
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
        when(market.compare(1, 1, null, "Java")).thenReturn(new OfferRateMarketDto(0, 620, 40, "java", null));
        answers(new NegotiationAiService.Answer(640, 700, "  Ancrez haut  ",
            Arrays.asList(" a ", null, " ", "b", "c", "d", "e", "f")));

        NegotiationAiService.Preparation preparation = service.prepare(1L, 4L, DocumentLanguage.FR);

        assertThat(preparation.counterOffer()).isEqualTo(640);
        assertThat(preparation.walkAway()).isEqualTo(640);
        assertThat(preparation.strategy()).isEqualTo("Ancrez haut");
        assertThat(preparation.arguments()).containsExactly("a", "b", "c", "d", "e");
        // 250 € a day of the 800 the client pays: 31 %.
        assertThat(preparation.marginEuros()).isEqualTo(250);
        assertThat(preparation.marginPercent()).isEqualTo(31);
        assertThat(preparation.marketMedian()).isEqualTo(620);
        assertThat(context()).startsWith("Answer in French.\n<mission>\nRole: Lead Java\nStack: Java; Kafka\nThrough an ESN: yes, ESN Conseil\n")
            .contains("Stage: OFFER\nRate offered: 550 EUR\nRate the freelancer asked: unknown\nRate the client pays the ESN: 800 EUR\n")
            .contains("Target daily rate: 650 EUR\n").contains("The ESN's margin: 250 EUR a day, 31 % of the client rate.\n")
            .contains("Market: the median daily rate of open offers naming java first is 620 EUR over 40 offers.\n");
    }

    @Test
    void preparesWithoutAMarginAMarketOrAProfile() {
        project.setOfferedDailyRate(null);
        project.setDailyRate(600);
        project.setClientDailyRate(null);
        project.setMiddleman(null);
        project.setTechStack(null);
        when(users.findByEmail(any())).thenReturn(Optional.empty());
        answers(new NegotiationAiService.Answer(0, -20, null, null));

        NegotiationAiService.Preparation preparation = service.prepare(1L, 4L, DocumentLanguage.EN);

        assertThat(preparation.counterOffer()).isZero();
        assertThat(preparation.walkAway()).isZero();
        assertThat(preparation.strategy()).isEmpty();
        assertThat(preparation.arguments()).isEmpty();
        assertThat(preparation.marginEuros()).isNull();
        assertThat(preparation.marginPercent()).isNull();
        assertThat(preparation.marketMedian()).isZero();
        // The rate offered falls back on the opportunity's daily rate.
        assertThat(context()).startsWith("Answer in English.").contains("Through an ESN: no\n").contains("Rate offered: 600 EUR\n")
            .contains("Target daily rate: not set\n").doesNotContain("margin").doesNotContain("Market:");
    }

    @Test
    void keepsTheWalkAwayWithoutACounterOfferAndGivesNoPercentOfAZeroClientRate() {
        project.setClientDailyRate(0);
        answers(new NegotiationAiService.Answer(0, 500, "", List.of()));

        NegotiationAiService.Preparation preparation = service.prepare(1L, 4L, DocumentLanguage.FR);

        assertThat(preparation.walkAway()).isEqualTo(500);
        assertThat(preparation.marginEuros()).isEqualTo(-550);
        assertThat(preparation.marginPercent()).isNull();
        when(projects.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.prepare(1L, 9L, DocumentLanguage.FR)).isInstanceOf(ResourceNotFoundException.class);
    }
}
