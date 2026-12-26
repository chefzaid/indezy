package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.ProspectionCampaign;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.ReplyKind;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProspectionCampaignRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A prospection campaign and what came of it: answers, interest, opportunities opened with its companies, calls and missions won. */
class ProspectionCampaignServiceTest {

    private static final LocalDateTime STARTED = LocalDateTime.of(2026, 11, 2, 9, 0);

    private final ProspectionCampaignRepository campaigns = mock(ProspectionCampaignRepository.class);
    private final ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
    private final ScheduledContactEmailRepository scheduled = mock(ScheduledContactEmailRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final ProspectionCampaignService service = new ProspectionCampaignService(campaigns, interactions, scheduled, projects);

    private static Client company(long id) {
        Client client = new Client();
        client.setId(id);
        return client;
    }

    private static Contact contact(long id, Client company) {
        Contact contact = new Contact();
        contact.setId(id);
        contact.setClient(company);
        return contact;
    }

    private static ContactInteraction email(long campaignId, Contact contact, LocalDate on) {
        ContactInteraction email = new ContactInteraction();
        email.setCampaignId(campaignId);
        email.setContact(contact);
        email.setOccurredOn(on);
        email.setDirection(InteractionDirection.OUTGOING);
        return email;
    }

    private static ContactInteraction answer(LocalDate on, ReplyKind kind) {
        ContactInteraction answer = new ContactInteraction();
        answer.setDirection(InteractionDirection.INCOMING);
        answer.setOccurredOn(on);
        answer.setReplyKind(kind);
        return answer;
    }

    private static ProspectionCampaign campaign(long id) {
        ProspectionCampaign campaign = new ProspectionCampaign();
        campaign.setId(id);
        campaign.setName("Banques lyonnaises");
        campaign.setCreatedAt(STARTED);
        return campaign;
    }

    private static Project project(Client client, Client middleman, LocalDateTime created, ProjectStatus status, int steps) {
        Project project = new Project();
        project.setClient(client);
        project.setMiddleman(middleman);
        project.setCreatedAt(created);
        project.setStatus(status);
        project.setSteps(Collections.nCopies(steps, new InterviewStep()));
        return project;
    }

    @Test
    void namesACampaignWithinBounds() {
        when(campaigns.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(service.start(7L, null).name()).isEqualTo("Prospection");
        assertThat(service.start(7L, "  ").name()).isEqualTo("Prospection");
        assertThat(service.start(7L, " Banques ").name()).isEqualTo("Banques");
        ArgumentCaptor<ProspectionCampaign> saved = ArgumentCaptor.forClass(ProspectionCampaign.class);
        service.start(7L, "n".repeat(250));
        verify(campaigns, times(4)).save(saved.capture());
        assertThat(saved.getValue().getName()).hasSize(ProspectionCampaign.NAME_MAX);
        assertThat(saved.getValue().getFreelanceId()).isEqualTo(7L);

        assertThat(new ProspectionCampaignService.Campaign(1L, "A", STARTED, 0, 0, 0, 0, 0, 0, 0, null).contactIds()).isEmpty();

        when(campaigns.findByIdAndFreelanceId(4L, 8L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.require(8L, 4L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void countsWhatCameOfEachCampaign() {
        Client bank = company(30L);
        Client esn = company(31L);
        Contact lea = contact(1L, bank);
        Contact paul = contact(2L, esn);
        Contact noCompany = contact(3L, null);
        Contact later = contact(4L, null);
        LocalDate sentOn = LocalDate.of(2026, 11, 3);
        ContactInteraction replied = email(5L, paul, sentOn);
        replied.setReplied(true);
        when(campaigns.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of(campaign(5L), campaign(6L)));
        when(interactions.findByCampaignIdIn(List.of(5L, 6L))).thenReturn(List.of(email(5L, lea, sentOn), replied, email(5L, noCompany, sentOn)));
        ScheduledContactEmail waiting = new ScheduledContactEmail();
        waiting.setCampaignId(5L);
        waiting.setContact(later);
        ScheduledContactEmail reminder = new ScheduledContactEmail();
        reminder.setCampaignId(5L);
        reminder.setContact(lea);
        reminder.setReminder(true);
        when(scheduled.findByCampaignIdIn(List.of(5L, 6L))).thenReturn(List.of(waiting, reminder));
        // Léa wrote back interested after the email; an answer older than it counts for nothing.
        when(interactions.exchangesOf(any())).thenReturn(Map.of(1L, List.of(answer(sentOn.plusDays(2), ReplyKind.INTERESTED)),
            3L, List.of(answer(sentOn.minusDays(1), ReplyKind.INTERESTED))));
        when(projects.findByFreelanceId(7L)).thenReturn(List.of(
            project(bank, null, STARTED.plusDays(5), ProjectStatus.WON, 2),
            project(company(99L), esn, STARTED.plusDays(6), ProjectStatus.INTERVIEW, 1),
            project(bank, null, STARTED.minusDays(1), ProjectStatus.WON, 3),
            project(company(98L), null, STARTED.plusDays(1), ProjectStatus.WON, 1),
            project(bank, null, null, ProjectStatus.WON, 1)));

        List<ProspectionCampaignService.Campaign> results = service.list(7L);

        // The campaign that sent nothing and waits for nothing is left out.
        assertThat(results).singleElement().satisfies(campaign -> {
            assertThat(campaign.sent()).isEqualTo(3);
            // The reminder is not one of the emails still to go.
            assertThat(campaign.waiting()).isEqualTo(1);
            assertThat(campaign.answered()).isEqualTo(2);
            assertThat(campaign.interested()).isEqualTo(1);
            // Opened since it started with one of its companies, as the client or the ESN.
            assertThat(campaign.opportunities()).isEqualTo(2);
            assertThat(campaign.interviews()).isEqualTo(3);
            assertThat(campaign.won()).isEqualTo(1);
            assertThat(campaign.contactIds()).containsExactly(1L, 2L, 3L, 4L);
        });
    }

    @Test
    void listsNothingWithoutACampaign() {
        when(campaigns.findByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of());
        assertThat(service.export(7L)).isEmpty();

        // Campaign with null createdAt safely yields 0 opened opportunities
        ProspectionCampaign undated = new ProspectionCampaign();
        undated.setId(9L);
        undated.setName("Undated");
        undated.setCreatedAt(null);
        Client bank = company(30L);
        Contact lea = contact(1L, bank);
        when(campaigns.findTop20ByFreelanceIdOrderByCreatedAtDescIdDesc(7L)).thenReturn(List.of(undated));
        when(interactions.findByCampaignIdIn(List.of(9L))).thenReturn(List.of(email(9L, lea, LocalDate.of(2026, 11, 3))));
        when(scheduled.findByCampaignIdIn(List.of(9L))).thenReturn(List.of());
        when(interactions.exchangesOf(any())).thenReturn(Map.of());
        when(projects.findByFreelanceId(7L)).thenReturn(List.of(project(bank, null, STARTED.plusDays(1), ProjectStatus.WON, 1)));
        assertThat(service.list(7L)).singleElement().satisfies(c -> assertThat(c.opportunities()).isZero());
    }
}
