package dev.swirlit.indezy.ai;

import com.anthropic.models.messages.OutputConfig;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.service.ContactEmailService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProspectionAiServiceTest {

    private final AiService ai = mock(AiService.class);
    private final ContactEmailService emails = mock(ContactEmailService.class);
    private final ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
    private final dev.swirlit.indezy.repository.UserRepository users = mock(dev.swirlit.indezy.repository.UserRepository.class);
    private final dev.swirlit.indezy.repository.ProjectRepository projects = mock(dev.swirlit.indezy.repository.ProjectRepository.class);
    private final ProspectionAiService service = new ProspectionAiService(ai, dev.swirlit.indezy.service.Transactions.inline(), emails, interactions, users, projects);

    private static ContactEmailService.Recipient recipient(long id, String firstName, String company, String mission) {
        return new ContactEmailService.Recipient(id, firstName, firstName + " Martin", company, firstName.toLowerCase() + "@example.com", 2, null,
            mission == null ? 0 : 1, mission, 0, 0, null, null, true, null, null);
    }

    @Test
    void writesEachTickedContactsOwnMessageFromWhatIsKnownOfThem() {
        when(emails.availabilityRecipients(5L)).thenReturn(List.of(recipient(1, "Léa", "Conseil X", "Lead Java"),
            recipient(2, "Paul", "ESN Y", null), recipient(3, "Zoé", "ESN Z", null)));
        ContactInteraction exchange = new ContactInteraction();
        exchange.setContact(new Contact());
        exchange.setOccurredOn(LocalDate.of(2026, 9, 1));
        exchange.setDirection(InteractionDirection.INCOMING);
        exchange.setSummary("Merci, je reviens vers vous en janvier");
        when(interactions.exchangesOf(any())).thenReturn(java.util.Map.of(1L, List.of(exchange)));
        // The AI answers a contact twice, one not asked and an empty message: only the first of each asked one is kept.
        when(ai.structured(eq(7L), eq(AiFeature.MESSAGE), any(), any(), eq(ProspectionAiService.Answer.class), anyLong(), eq(OutputConfig.Effort.LOW)))
            .thenReturn(new ProspectionAiService.Answer(List.of(new ProspectionAiService.Item(1L, " Bonjour Léa, "),
                new ProspectionAiService.Item(1L, "again"), new ProspectionAiService.Item(3L, "Bonjour Zoé"),
                new ProspectionAiService.Item(2L, " "))));

        List<ProspectionAiService.Written> written = service.write(7L, 5L, "Disponible en février", "Bonjour {{firstName}},", List.of(1L, 2L, 9L),
            DocumentLanguage.FR);

        assertThat(written).containsExactly(new ProspectionAiService.Written(1L, "Bonjour Léa,"));

        ArgumentCaptor<String> context = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(eq(7L), eq(AiFeature.MESSAGE), any(), context.capture(), eq(ProspectionAiService.Answer.class), anyLong(),
            eq(OutputConfig.Effort.LOW));
        assertThat(context.getValue()).contains("Answer in French", "Subject: Disponible en février", "<contact id=\"1\">", "First name: Léa",
            "Company: Conseil X", "Newest mission their company posted for this profile: Lead Java",
            "Exchange on 2026-09-01 (from them): Merci, je reviens vers vous en janvier", "<contact id=\"2\">").doesNotContain("Zoé");
    }

    @Test
    void refusesWhenNoneOfTheContactsCanBeWrittenTo() {
        when(emails.availabilityRecipients(5L)).thenReturn(List.of(recipient(1, "Léa", "Conseil X", null)));
        assertThatThrownBy(() -> service.write(7L, 5L, "s", "b", List.of(9L), DocumentLanguage.EN)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void givesTheConsultantsRateAndLatestMissionsWonAsReferences() {
        dev.swirlit.indezy.model.User user = new dev.swirlit.indezy.model.User();
        user.setTargetDailyRate(650);
        when(users.findById(7L)).thenReturn(java.util.Optional.of(user));
        dev.swirlit.indezy.model.Client bank = new dev.swirlit.indezy.model.Client();
        bank.setCompanyName("Banque Exemple");
        dev.swirlit.indezy.model.Project won = new dev.swirlit.indezy.model.Project();
        won.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);
        won.setRole("Lead Java");
        won.setClient(bank);
        won.setTechStack("Java, Kafka");
        won.setDurationInMonths(12);
        won.setStartDate(LocalDate.of(2025, 1, 6));
        dev.swirlit.indezy.model.Project lost = new dev.swirlit.indezy.model.Project();
        lost.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.LOST);
        lost.setRole("Architecte");
        when(projects.findByFreelanceId(5L)).thenReturn(List.of(won, lost));
        assertThat(service.consultant(7L, 5L)).contains("Daily rate from: 650 EUR", "Reference: Lead Java for Banque Exemple (Java, Kafka), 12 months")
            .doesNotContain("Architecte");
    }

    @Test
    void coversNullAnswerMessagesTruncationEnglishOutgoingExchangeAndReferenceVariants() {
        assertThat(new ProspectionAiService.Answer(null).messages()).isEmpty();

        // English context + OUTGOING exchange + overlong AI body truncated to BODY_MAX
        when(emails.availabilityRecipients(5L)).thenReturn(List.of(recipient(1, "Léa", "Conseil X", null)));
        ContactInteraction out = new ContactInteraction();
        out.setContact(new Contact());
        out.setOccurredOn(LocalDate.of(2026, 9, 2));
        out.setDirection(InteractionDirection.OUTGOING);
        out.setSummary("Following up");
        when(interactions.exchangesOf(any())).thenReturn(java.util.Map.of(1L, List.of(out)));
        String huge = "A".repeat(ProspectionAiService.BODY_MAX + 50);
        when(ai.structured(eq(7L), eq(AiFeature.MESSAGE), any(), any(), eq(ProspectionAiService.Answer.class), anyLong(), eq(OutputConfig.Effort.LOW)))
            .thenReturn(new ProspectionAiService.Answer(List.of(
                new ProspectionAiService.Item(null, "ignored"),
                new ProspectionAiService.Item(1L, huge))));

        List<ProspectionAiService.Written> written = service.write(7L, 5L, "Available", "Hi", List.of(1L), DocumentLanguage.EN);
        assertThat(written).singleElement().satisfies(w -> assertThat(w.body()).hasSize(ProspectionAiService.BODY_MAX));
        ArgumentCaptor<String> ctx = ArgumentCaptor.forClass(String.class);
        verify(ai).structured(eq(7L), eq(AiFeature.MESSAGE), any(), ctx.capture(), eq(ProspectionAiService.Answer.class), anyLong(),
            eq(OutputConfig.Effort.LOW));
        assertThat(ctx.getValue()).contains("Answer in English", "(from the consultant): Following up");

        // Consultant references: null role skipped, null startDate sorted, null client, null/blank stack, null duration
        when(users.findById(7L)).thenReturn(java.util.Optional.empty());
        dev.swirlit.indezy.model.Project nullRole = new dev.swirlit.indezy.model.Project();
        nullRole.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);
        dev.swirlit.indezy.model.Project bare1 = new dev.swirlit.indezy.model.Project();
        bare1.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);
        bare1.setRole("Backend Dev");
        bare1.setStartDate(null);
        bare1.setTechStack(null);
        dev.swirlit.indezy.model.Project bare2 = new dev.swirlit.indezy.model.Project();
        bare2.setStatus(dev.swirlit.indezy.model.enums.ProjectStatus.WON);
        bare2.setRole("Cloud Eng");
        bare2.setStartDate(LocalDate.of(2025, 3, 1));
        bare2.setTechStack("   ");
        when(projects.findByFreelanceId(5L)).thenReturn(List.of(nullRole, bare1, bare2));
        String refs = service.consultant(7L, 5L);
        assertThat(refs).contains("Reference: Cloud Eng\n", "Reference: Backend Dev\n").doesNotContain("Daily rate from:");
    }
}
