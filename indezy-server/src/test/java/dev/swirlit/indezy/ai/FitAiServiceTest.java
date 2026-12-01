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
}
