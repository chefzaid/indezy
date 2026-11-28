package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.Transactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Messages about an opportunity drafted by the AI (an application, a follow-up, a thank-you, a decline) from what the
 * opportunity says, and a message polished in the tone asked, its {{variables}} kept or the polish refused.
 */
class MessageAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final MessageAiService service = new MessageAiService(ai, Transactions.inline(), projects);
    private final Project project = new Project();

    @BeforeEach
    void setUp() {
        project.setId(12L);
        project.setRole("Lead Kafka");
        project.setTechStack("Kafka, Java");
        Freelance freelance = new Freelance();
        freelance.setFirstName("Léa");
        freelance.setLastName("Martin");
        project.setFreelance(freelance);
        when(projects.findById(12L)).thenReturn(Optional.of(project));
    }

    private ArgumentCaptor<String> answering(String subject, String body) {
        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        when(ai.structured(eq(7L), eq(AiFeature.MESSAGE), anyString(), context.capture(), eq(MessageAiService.Draft.class), eq(2_000L),
            eq(OutputConfig.Effort.LOW))).thenReturn(new MessageAiService.Draft(subject, body));
        return context;
    }

    @Test
    void draftsEachMessageFromWhatTheOpportunitySays() {
        Client client = new Client();
        client.setCompanyName("Banque Z");
        Client esn = new Client();
        esn.setCompanyName("ESN Y");
        project.setClient(client);
        project.setMiddleman(esn);
        ArgumentCaptor<String> context = answering("  Candidature  ", " Bonjour, ... ");

        MessageAiService.Draft draft = service.draft(7L, 12L, MessageAiService.Kind.APPLICATION, DocumentLanguage.FR, "  Dispo en janvier  ");
        assertThat(draft).isEqualTo(new MessageAiService.Draft("Candidature", "Bonjour, ..."));
        assertThat(context.getValue()).contains("Write an application for this mission, in French.", "Company: ESN Y", "Stack: Kafka, Java",
            "Freelancer: Léa Martin", "<what to say>\nDispo en janvier\n</what to say>");

        project.setMiddleman(null);
        service.draft(7L, 12L, MessageAiService.Kind.FOLLOW_UP, DocumentLanguage.EN, null);
        assertThat(context.getValue()).contains("a follow-up asking where the process stands, in English.", "Company: Banque Z")
            .doesNotContain("<what to say>");
        project.setClient(null);
        project.setFreelance(null);
        service.draft(7L, 12L, MessageAiService.Kind.THANK_YOU, DocumentLanguage.FR, " ");
        assertThat(context.getValue()).contains("a thank-you after the latest interview", "Company: \n", "Freelancer: \n");
        service.draft(7L, 12L, MessageAiService.Kind.DECLINE, DocumentLanguage.FR, null);
        assertThat(context.getValue()).contains("a polite message declining this mission");

        when(ai.structured(eq(7L), eq(AiFeature.MESSAGE), anyString(), anyString(), eq(MessageAiService.Draft.class), eq(2_000L),
            eq(OutputConfig.Effort.LOW))).thenReturn(new MessageAiService.Draft(null, null));
        assertThat(service.draft(7L, 12L, MessageAiService.Kind.DECLINE, DocumentLanguage.FR, null)).isEqualTo(new MessageAiService.Draft("", ""));
        assertThatThrownBy(() -> service.draft(7L, 13L, MessageAiService.Kind.APPLICATION, DocumentLanguage.FR, null))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void polishesInTheToneAskedKeepingTheVariablesOrRefuses() {
        ArgumentCaptor<String> context = answering(" Bonjour {{firstName}} ", " Bonjour {{ firstName }}, je reviens vers vous. ");
        for (MessageAiService.Tone tone : MessageAiService.Tone.values()) {
            assertThat(service.polish(7L, "Bonjour {{firstName}}", "Bonjour {{firstName}}, je reviens vers vous", tone))
                .isEqualTo(new MessageAiService.Draft("Bonjour {{firstName}}", "Bonjour {{ firstName }}, je reviens vers vous."));
        }
        assertThat(context.getAllValues()).anyMatch(text -> text.startsWith("Fix spelling"))
            .anyMatch(text -> text.startsWith("Make it more formal")).anyMatch(text -> text.startsWith("Make it warmer"))
            .anyMatch(text -> text.startsWith("Make it shorter"));

        // A variable dropped, or nothing left: refused.
        answering("Bonjour", "Bonjour, je reviens vers vous.");
        assertThatThrownBy(() -> service.polish(7L, "Bonjour {{firstName}}", "Bonjour", MessageAiService.Tone.KEEP))
            .isInstanceOf(InvalidStateException.class).hasMessageContaining("variables");
        answering("Objet", " ");
        assertThatThrownBy(() -> service.polish(7L, null, "Bonjour", MessageAiService.Tone.SHORTER)).isInstanceOf(InvalidStateException.class);
        assertThat(MessageAiService.variables("{{ b }} et {{a}} puis {{b}}")).containsExactly("{{a}}", "{{b}}", "{{b}}");
    }
}
