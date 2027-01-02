package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.dto.OfferPageDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.OfferVerdict;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.AutopilotPackRepository;
import dev.swirlit.indezy.model.AutopilotPack;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.service.ContactInteractionService;
import org.mockito.ArgumentCaptor;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.OfferSearchService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AutopilotServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final FreelanceRepository freelances = mock(FreelanceRepository.class);
    private final OfferSearchService search = mock(OfferSearchService.class);
    private final OfferTriageAiService triage = mock(OfferTriageAiService.class);
    private final OfferVerdictRepository verdicts = mock(OfferVerdictRepository.class);
    private final AiService ai = mock(AiService.class);
    private final ContactInteractionService interactions = mock(ContactInteractionService.class);
    private final MessageAiService messages = mock(MessageAiService.class);
    private final AutopilotDraftRepository drafts = mock(AutopilotDraftRepository.class);
    private final ApplicationPackAiService applications = mock(ApplicationPackAiService.class);
    private final AutopilotPackRepository packs = mock(AutopilotPackRepository.class);
    private final AutopilotService autopilot = new AutopilotService(users, freelances, search, triage, verdicts, mock(JobOfferRepository.class), ai,
        interactions, messages, drafts, mock(ContactRepository.class), applications, packs, Clock.fixed(Instant.parse("2026-11-24T03:10:00Z"), ZoneOffset.UTC));

    private User member(boolean on) {
        User user = new User();
        user.setId(3L);
        user.setEmail("lea@example.com");
        user.setAutopilot(on);
        user.setLanguagePreference("fr");
        Freelance freelance = new Freelance();
        freelance.setId(9L);
        when(freelances.findByEmail("lea@example.com")).thenReturn(Optional.of(freelance));
        when(ai.status(3L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        return user;
    }

    private void found(long count) {
        List<OfferDto> offers = LongStream.rangeClosed(1, count).mapToObj(id -> {
            OfferDto offer = mock(OfferDto.class);
            when(offer.id()).thenReturn(id);
            return offer;
        }).toList();
        when(search.foundBetween(eq(9L), any(), any(), any(), anyInt())).thenReturn(new OfferPageDto(offers, 0, offers.size(), offers.size(), 1, false, true));
        when(applications.pack(eq(3L), eq(9L), anyLong(), any(), any())).thenReturn(new ApplicationPackAiService.Draft("", "Bonjour,", List.of(), 0,
            List.of()));
        // Even offers are worth applying to.
        when(triage.triage(eq(3L), eq(9L), anyLong(), any())).thenAnswer(call -> new OfferTriageAiService.Verdict(call.getArgument(2),
            (Long) call.getArgument(2) % 2 == 0, "Avis", List.of(), null, null));
    }

    @Test
    void triagesTheNewOffersThatFitWithoutAVerdictTenANightAtMost() {
        User user = member(true);
        found(14);
        OfferVerdict existingVerdict = new OfferVerdict();
        existingVerdict.setOfferId(2L);
        when(verdicts.findByFreelanceIdAndOfferIdIn(eq(9L), any())).thenReturn(List.of(existingVerdict));

        assertThat(autopilot.run(user)).isEqualTo(AutopilotService.MAX_OFFERS);

        verify(triage, never()).triage(3L, 9L, 2L, DocumentLanguage.FR);
        verify(triage).triage(3L, 9L, 11L, DocumentLanguage.FR);
        verify(triage, never()).triage(3L, 9L, 12L, DocumentLanguage.FR);
    }

    @Test
    void stopsWhenTheAllowanceIsUsedUpAndStaysOffUntilTurnedOn() {
        User user = member(true);
        found(5);
        when(triage.triage(3L, 9L, 3L, DocumentLanguage.FR)).thenThrow(new InvalidStateException("Your AI allowance for this month is used up"));

        assertThat(autopilot.run(user)).isEqualTo(2);
        verify(triage, times(3)).triage(eq(3L), eq(9L), anyLong(), eq(DocumentLanguage.FR));

        assertThat(autopilot.run(member(false))).isZero();
        User again = member(true);
        when(ai.status(3L)).thenReturn(new AiDtos.Status(false, "NO_KEY", false, null, Map.of(), 0, 10, Map.of(), null));
        assertThat(autopilot.run(again)).isZero();
    }

    private static DashboardStatsDto.FollowUpDue due(long contactId, Long projectId) {
        return DashboardStatsDto.FollowUpDue.builder().contactId(contactId).name("Contact " + contactId).projectId(projectId).daysWaiting(9).build();
    }

    @Test
    void draftsAFollowUpForTheContactsWaitingAboutAnOpportunityNotDraftedThisWeek() {
        User user = member(true);
        when(interactions.followUpsDue(eq(9L), anyInt(), any())).thenReturn(List.of(due(1, 41L), due(2, null), due(3, 43L), due(4, 44L)));
        AutopilotDraft existing = new AutopilotDraft();
        existing.setContactId(3L);
        when(drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(9L), any())).thenReturn(List.of(existing));
        when(messages.draft(eq(3L), anyLong(), eq(MessageAiService.Kind.FOLLOW_UP), eq(DocumentLanguage.FR), any()))
            .thenReturn(new MessageAiService.Draft("Point sur la mission", "Bonjour,\n\nOù en est le processus ?"));
        when(messages.draftContactFollowUp(eq(3L), eq(2L), eq(DocumentLanguage.FR)))
            .thenReturn(new MessageAiService.Draft("Prise de nouvelles", "Bonjour,\n\nJe reviens vers vous."));

        assertThat(autopilot.draft(user)).isEqualTo(3);

        ArgumentCaptor<AutopilotDraft> saved = ArgumentCaptor.forClass(AutopilotDraft.class);
        verify(drafts, times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(AutopilotDraft::getContactId).containsExactly(1L, 2L, 4L);
        assertThat(saved.getAllValues().getFirst().getSubject()).isEqualTo("Point sur la mission");
        assertThat(autopilot.draft(member(false))).isZero();
    }

    @Test
    void preparesTheApplicationOfTheFirstThreeOffersWorthApplyingTo() {
        User user = member(true);
        found(10);
        when(packs.findOfferIdsByFreelanceIdAndOfferIdIn(eq(9L), any())).thenReturn(java.util.Set.of(4L));
        when(applications.pack(eq(3L), eq(9L), anyLong(), eq(ApplicationPackAiService.Channel.ESN_EMAIL), eq(DocumentLanguage.FR)))
            .thenReturn(new ApplicationPackAiService.Draft("Candidature", "Bonjour,", List.of(new ApplicationPackAiService.Answer("Disponibilité", "Janvier")),
                650, List.of()));

        autopilot.run(user);

        ArgumentCaptor<AutopilotPack> saved = ArgumentCaptor.forClass(AutopilotPack.class);
        verify(packs, times(AutopilotService.MAX_PACKS)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(AutopilotPack::getOfferId).containsExactly(2L, 6L, 8L);
        assertThat(saved.getAllValues().getFirst().getScreening()).isEqualTo("Disponibilité — Janvier");
        assertThat(saved.getAllValues().getFirst().getRate()).isEqualTo(650);
    }

    @Test
    void goesOnWithTheNextAccountWhenOneFailsAtNight() {
        User broken = member(true);
        User fine = new User();
        fine.setId(4L);
        fine.setEmail("paul@example.com");
        fine.setAutopilot(true);
        Freelance workspace = new Freelance();
        workspace.setId(10L);
        workspace.setEmail("paul@example.com");
        Freelance brokenWs = new Freelance();
        brokenWs.setId(9L);
        brokenWs.setEmail(broken.getEmail());
        when(freelances.findByEmailIn(any())).thenReturn(List.of(brokenWs, workspace));
        when(ai.status(4L)).thenReturn(new AiDtos.Status(true, null, false, null, Map.of(), 0, 10, Map.of(), null));
        when(users.findByAutopilotTrue()).thenReturn(List.of(broken, fine));
        when(users.claimAutopilotRun(anyLong(), any())).thenReturn(1);
        when(search.foundBetween(eq(9L), any(), any(), any(), anyInt())).thenThrow(new IllegalStateException("search down"));
        when(search.foundBetween(eq(10L), any(), any(), any(), anyInt())).thenReturn(new OfferPageDto(List.of(), 0, 0, 0, 1, false, true));

        autopilot.runNightly();

        verify(search).foundBetween(eq(10L), any(), any(), any(), anyInt());
        verify(interactions).followUpsDue(eq(10L), anyInt(), any());
    }

    @Test
    void dropsADraftALaterExchangeMadePointless() {
        java.time.LocalDateTime drafted = java.time.LocalDateTime.of(2026, 11, 24, 4, 0);
        dev.swirlit.indezy.model.AutopilotDraft followUp = new dev.swirlit.indezy.model.AutopilotDraft();
        followUp.setCreatedAt(drafted);
        dev.swirlit.indezy.model.AutopilotDraft answer = new dev.swirlit.indezy.model.AutopilotDraft();
        answer.setCreatedAt(drafted);
        answer.setAnswer(true);
        java.util.function.BiFunction<dev.swirlit.indezy.model.enums.InteractionDirection, Integer, dev.swirlit.indezy.model.ContactInteraction> at =
            (direction, hours) -> {
                dev.swirlit.indezy.model.ContactInteraction interaction = new dev.swirlit.indezy.model.ContactInteraction();
                interaction.setDirection(direction);
                interaction.setCreatedAt(drafted.plusHours(hours));
                return interaction;
            };
        var incoming = dev.swirlit.indezy.model.enums.InteractionDirection.INCOMING;
        var outgoing = dev.swirlit.indezy.model.enums.InteractionDirection.OUTGOING;

        // A follow-up goes once the contact answered or was followed up another way; not for what came before it.
        assertThat(AutopilotService.overtaken(followUp, List.of(at.apply(incoming, 5)))).isTrue();
        assertThat(AutopilotService.overtaken(followUp, List.of(at.apply(outgoing, 1)))).isTrue();
        assertThat(AutopilotService.overtaken(followUp, List.of(at.apply(outgoing, -1)))).isFalse();
        // An answer goes once the freelancer answered; another email from the contact keeps it.
        assertThat(AutopilotService.overtaken(answer, List.of(at.apply(incoming, 5)))).isFalse();
        assertThat(AutopilotService.overtaken(answer, List.of(at.apply(outgoing, 2)))).isTrue();
        assertThat(AutopilotService.overtaken(answer, List.of())).isFalse();
    }

    @Test
    void dropsTheDraftsAndApplicationsOlderThanAWeek() {
        autopilot.dropOld();
        // 4:10 in Paris on 24 November: what was prepared before 4:10 on the 17th goes.
        java.time.LocalDateTime before = java.time.LocalDateTime.of(2026, 11, 17, 4, 10);
        verify(drafts).deleteOlderThan(before);
        verify(packs).deleteOlderThan(before);
    }

    @Test
    void draftsFiveFollowUpsAtMostAndStopsWhenTheAllowanceIsUsedUp() {
        User user = member(true);
        when(interactions.followUpsDue(eq(9L), anyInt(), any())).thenReturn(LongStream.rangeClosed(1, 8).mapToObj(id -> due(id, 40L + id)).toList());
        when(messages.draft(eq(3L), anyLong(), eq(MessageAiService.Kind.FOLLOW_UP), any(), any()))
            .thenReturn(new MessageAiService.Draft("Point", "Bonjour,"));
        assertThat(autopilot.draft(user)).isEqualTo(AutopilotService.MAX_DRAFTS);

        when(messages.draft(eq(3L), eq(43L), any(), any(), any())).thenThrow(new InvalidStateException("Your AI allowance for this month is used up"));
        assertThat(autopilot.draft(member(true))).isEqualTo(2);
    }

    @Test
    void stopsPreparingApplicationsWhenTheAllowanceIsUsedUp() {
        User user = member(true);
        found(10);
        when(applications.pack(eq(3L), eq(9L), eq(4L), any(), any())).thenThrow(new InvalidStateException("Your AI allowance for this month is used up"));

        autopilot.run(user);

        verify(packs, times(1)).save(any());
        verify(applications, never()).pack(eq(3L), eq(9L), eq(6L), any(), any());
    }
}
