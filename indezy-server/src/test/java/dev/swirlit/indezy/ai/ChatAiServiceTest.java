package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProjectChatMessage;
import dev.swirlit.indezy.model.ProjectNote;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.StepStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ProjectChatMessageRepository;
import dev.swirlit.indezy.repository.ProjectNoteRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The AI conversation about an opportunity: a question of 1 to 2,000 characters, sent with the latest 20 turns
 * (starting with the member's) and the opportunity's context, its steps and journal; kept with the answer, cut to what a
 * turn holds.
 */
class ChatAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ProjectNoteRepository notes = mock(ProjectNoteRepository.class);
    private final ProjectChatMessageRepository chat = mock(ProjectChatMessageRepository.class);
    private final ChatAiService service = new ChatAiService(ai, dev.swirlit.indezy.service.Transactions.inline(), projects, notes, chat);
    private final Project project = new Project();
    private final List<ProjectChatMessage> kept = new ArrayList<>();

    @BeforeEach
    void setUp() {
        project.setId(12L);
        project.setRole("Lead Kafka");
        when(projects.findById(12L)).thenReturn(Optional.of(project));
        when(chat.findByProjectIdOrderByIdAsc(12L)).thenAnswer(invocation -> List.copyOf(kept));
        when(chat.save(any())).thenAnswer(invocation -> {
            kept.add(invocation.getArgument(0));
            return invocation.getArgument(0);
        });
        when(ai.chat(eq(7L), eq(AiFeature.CHAT), anyString(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM))).thenReturn("Réponse");
    }

    private static ProjectChatMessage turn(boolean fromMember, String text) {
        ProjectChatMessage message = new ProjectChatMessage();
        message.setFromMember(fromMember);
        message.setText(text);
        return message;
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsTheLatestTurnsStartingWithTheMembersAndKeepsTheAnswerCut() {
        // 21 turns before: the latest 20 start with an answer, which goes.
        IntStream.range(0, 21).forEach(i -> kept.add(turn(i % 2 == 0, "tour " + i)));
        when(ai.chat(eq(7L), eq(AiFeature.CHAT), anyString(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM)))
            .thenReturn("x".repeat(ProjectChatMessage.TEXT_MAX + 10));

        List<ChatAiService.Turn> history = service.ask(7L, 12L, "  Comment négocier ?  ");

        ArgumentCaptor<List<AiClient.Turn>> sent = ArgumentCaptor.forClass(List.class);
        verify(ai).chat(eq(7L), eq(AiFeature.CHAT), anyString(), sent.capture(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM));
        assertThat(sent.getValue()).hasSize(20);
        assertThat(sent.getValue().getFirst()).isEqualTo(new AiClient.Turn(true, "tour 2"));
        assertThat(sent.getValue().getLast()).isEqualTo(new AiClient.Turn(true, "Comment négocier ?"));
        assertThat(history).hasSize(23);
        assertThat(history.get(21).text()).isEqualTo("Comment négocier ?");
        assertThat(history.get(22).fromMember()).isFalse();
        assertThat(history.get(22).text()).hasSize(ProjectChatMessage.TEXT_MAX);
    }

    @Test
    void tellsTheAiTheOpportunityItsStepsAndJournal() {
        Client client = new Client();
        client.setCompanyName("Banque Z");
        Client middleman = new Client();
        middleman.setCompanyName("ESN Y");
        project.setClient(client);
        project.setMiddleman(middleman);
        project.setDailyRate(650);
        project.setDurationInMonths(6);
        project.setDescription("Plateforme de paiement");
        InterviewStep met = new InterviewStep();
        met.setTitle("Entretien technique");
        met.setStatus(StepStatus.VALIDATED);
        met.setDate(LocalDateTime.of(2026, 11, 20, 14, 0));
        met.setNotes("  Questions Kafka Streams ");
        InterviewStep next = new InterviewStep();
        next.setTitle("Client");
        next.setStatus(StepStatus.PLANNED);
        project.setSteps(List.of(met, next));
        ProjectNote note = new ProjectNote();
        note.setContent(" Rappeler jeudi ");
        when(notes.findByProjectIdOrderByCreatedAtDesc(12L)).thenReturn(List.of(note));

        service.ask(7L, 12L, "Prépare-moi");

        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        verify(ai).chat(eq(7L), eq(AiFeature.CHAT), system.capture(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM));
        assertThat(system.getValue()).contains("Role: Lead Kafka", "Client: Banque Z", "Through: ESN Y", "Daily rate: 650 EUR",
            "duration: 6 months", "Description: Plateforme de paiement",
            "Step: Entretien technique (VALIDATED, 2026-11-20): Questions Kafka Streams", "Step: Client (PLANNED)\n",
            "Journal: Rappeler jeudi");

        // Without a client, middleman, rate or duration, each is said unknown or direct.
        project.setClient(null);
        project.setMiddleman(null);
        project.setDailyRate(null);
        project.setDurationInMonths(null);
        project.setSteps(List.of());
        service.ask(7L, 12L, "Et maintenant ?");
        verify(ai, times(2)).chat(eq(7L), eq(AiFeature.CHAT), system.capture(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM));
        assertThat(system.getValue()).contains("Client: \n", "Through: direct", "Daily rate: unknown", "duration: unknown").doesNotContain("Step:");
    }

    @Test
    void refusesAnEmptyOrTooLongQuestionAndAnUnknownOpportunity() {
        assertThatThrownBy(() -> service.ask(7L, 12L, "   ")).hasMessage("A question of 1 to 2000 characters");
        assertThatThrownBy(() -> service.ask(7L, 12L, "x".repeat(ChatAiService.QUESTION_MAX + 1)))
            .hasMessage("A question of 1 to 2000 characters");
        assertThatThrownBy(() -> service.ask(7L, 13L, "Bonjour")).isInstanceOf(ResourceNotFoundException.class);
        verify(chat, never()).save(any());
    }

    @Test
    void exportsTheWorkspacesConversationsAndClearsOne() {
        when(projects.findByFreelanceId(3L)).thenReturn(List.of());
        assertThat(service.export(3L)).isEmpty();
        ProjectChatMessage message = turn(true, "Bonjour");
        message.setProjectId(12L);
        when(projects.findByFreelanceId(4L)).thenReturn(List.of(project));
        when(chat.findByProjectIdInOrderByIdAsc(List.of(12L))).thenReturn(List.of(message));
        assertThat(service.export(4L)).containsExactly(new ChatAiService.Exported(12L, true, "Bonjour", null));

        service.clear(12L);
        verify(chat).deleteByProjectId(12L);
    }

    @Test
    void includesFreelancerProfileInSystemContextWhenAvailable() {
        UserRepository userRepo = mock(UserRepository.class);
        User member = new User();
        member.setPosition("Principal Java Architect");
        member.setTargetDailyRate(750);
        member.setCity("Lyon");
        member.setSkills(List.of("Java", "Kafka"));
        when(userRepo.findById(7L)).thenReturn(Optional.of(member));
        service.setUsers(userRepo);

        service.ask(7L, 12L, "Quel TJM demander ?");

        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        verify(ai).chat(eq(7L), eq(AiFeature.CHAT), system.capture(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM));
        assertThat(system.getValue()).contains("<freelancer>", "Position: Principal Java Architect",
            "Target daily rate: 750 EUR", "City: Lyon", "Skills: Java, Kafka", "</freelancer>");
    }

    @Test
    void includesForfaitNegotiationRatesWorkModeAddressInteractionsAndFreelancerEdgeCases() {
        project.setPricingKind(OfferPricingKind.FORFAIT);
        project.setFixedBudget(45_000);
        project.setAskedDailyRate(720);
        project.setOfferedDailyRate(680);
        project.setClientDailyRate(820);
        project.setWorkMode(WorkMode.HYBRID);
        project.setRemoteDaysPerMonth(12);
        project.setWorkAddress("  10 rue de la Paix, Paris  ");
        InterviewStep blankNoteStep = new InterviewStep();
        blankNoteStep.setTitle("RH");
        blankNoteStep.setStatus(StepStatus.PLANNED);
        blankNoteStep.setNotes("   ");
        project.setSteps(List.of(blankNoteStep));

        Freelance freelance = new Freelance();
        freelance.setAvailabilityDate(LocalDate.of(2026, 9, 1));
        project.setFreelance(freelance);

        ContactInteractionRepository interactionRepo = mock(ContactInteractionRepository.class);
        ContactInteraction interaction = new ContactInteraction();
        interaction.setOccurredOn(LocalDate.of(2026, 8, 15));
        interaction.setDirection(InteractionDirection.INCOMING);
        interaction.setChannel(InteractionChannel.PHONE);
        interaction.setSummary("  Intéressé par le profil  ");
        when(interactionRepo.findByProjectIdOrderByOccurredOnDescIdDesc(12L)).thenReturn(List.of(interaction));
        service.setInteractions(interactionRepo);

        UserRepository userRepo = mock(UserRepository.class);
        User blankMember = new User();
        blankMember.setPosition("   ");
        blankMember.setCity("  ");
        blankMember.setSkills(List.of());
        when(userRepo.findById(7L)).thenReturn(Optional.of(blankMember));
        service.setUsers(userRepo);

        service.ask(7L, 12L, "Analyse ce forfait");

        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        verify(ai).chat(eq(7L), eq(AiFeature.CHAT), system.capture(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM));
        assertThat(system.getValue()).contains(
            "Pricing: fixed price (forfait), budget: 45000 EUR",
            "Asked daily rate: 720 EUR",
            "Offered daily rate: 680 EUR",
            "Client daily rate (paid to ESN): 820 EUR",
            "Work mode: HYBRID, 12 remote days/month",
            "Work address: 10 rue de la Paix, Paris",
            "Step: RH (PLANNED)\n",
            "Exchange: 2026-08-15 (INCOMING PHONE) Intéressé par le profil",
            "Available from: 2026-09-01"
        ).doesNotContain("Position:", "City:", "Skills:");

        // Forfait without budget, blank workAddress, missing user, null userId, and freelance without availabilityDate
        project.setFixedBudget(null);
        project.setWorkAddress("   ");
        freelance.setAvailabilityDate(null);
        when(userRepo.findById(7L)).thenReturn(Optional.empty());
        service.ask(7L, 12L, "Sans budget ?");
        verify(ai, times(2)).chat(eq(7L), eq(AiFeature.CHAT), system.capture(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM));
        assertThat(system.getValue()).contains("budget: unknown").doesNotContain("Work address:", "<freelancer>");

        // Null userId with userRepo set and null member fields
        when(ai.chat(eq(null), eq(AiFeature.CHAT), anyString(), anyList(), eq(4_000L), eq(OutputConfig.Effort.MEDIUM))).thenReturn("Ok");
        service.ask(null, 12L, "Anonyme ?");
        User nullFieldsMember = new User();
        when(userRepo.findById(7L)).thenReturn(Optional.of(nullFieldsMember));
        service.ask(7L, 12L, "Vide ?");
    }
}
