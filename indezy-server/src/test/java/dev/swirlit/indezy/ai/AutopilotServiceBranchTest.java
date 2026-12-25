package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.dto.OfferPageDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.AutopilotPack;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.AutopilotPackRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.service.ContactEmailService;
import dev.swirlit.indezy.service.ContactInteractionService;
import dev.swirlit.indezy.service.OfferSearchService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AutopilotServiceBranchTest {

    @Test
    void coversNightlyLocksForfaitSearchSendDraftAndOvertakenBranches() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        OfferSearchService search = mock(OfferSearchService.class);
        OfferTriageAiService triage = mock(OfferTriageAiService.class);
        OfferVerdictRepository verdicts = mock(OfferVerdictRepository.class);
        JobOfferRepository offers = mock(JobOfferRepository.class);
        AiService ai = mock(AiService.class);
        ContactInteractionService interactions = mock(ContactInteractionService.class);
        MessageAiService messages = mock(MessageAiService.class);
        AutopilotDraftRepository drafts = mock(AutopilotDraftRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ApplicationPackAiService applications = mock(ApplicationPackAiService.class);
        AutopilotPackRepository packs = mock(AutopilotPackRepository.class);
        ContactEmailService contactEmails = mock(ContactEmailService.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SavedOfferSearchRepository savedSearches = mock(SavedOfferSearchRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T04:10:00Z"), ZoneOffset.UTC);

        AutopilotService service = new AutopilotService(users, freelances, search, triage, verdicts, offers, ai,
            interactions, messages, drafts, contacts, applications, packs, clock);

        // sendDraft without email service
        assertThatThrownBy(() -> service.sendDraft(1L, 1L, 5L,
            new AutopilotService.SendDraftOptions(null, null, false, false, false, DocumentLanguage.FR)))
            .isInstanceOf(InvalidStateException.class);

        service.setOptionalDependencies(contactEmails, jdbc, savedSearches);

        // Advisory lock denied -> immediate return
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), anyLong())).thenReturn(false);
        service.runNightly();

        // Advisory lock throws (H2 fallback) -> proceeds
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), anyLong())).thenThrow(new RuntimeException("H2"));
        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setAutopilot(true);
        user.setLanguagePreference("fr");
        Freelance freelance = new Freelance();
        freelance.setId(10L);
        freelance.setEmail("z@ex.com");
        when(users.findByAutopilotTrue()).thenReturn(List.of(user));
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.of(freelance));
        AiDtos.Status availableStatus = mock(AiDtos.Status.class);
        when(availableStatus.available()).thenReturn(true);
        when(ai.status(1L)).thenReturn(availableStatus);

        SavedOfferSearch forfaitSaved = new SavedOfferSearch();
        forfaitSaved.setFilters("{\"pricingKind\":\"FORFAIT\"}");
        when(savedSearches.findByFreelanceIdOrderByNameAsc(10L)).thenReturn(List.of(forfaitSaved));

        OfferDto o1 = mock(OfferDto.class);
        when(o1.id()).thenReturn(100L);
        OfferDto o2 = mock(OfferDto.class);
        when(o2.id()).thenReturn(101L);
        when(search.foundBetween(eq(10L), any(), any(), any(), anyInt()))
            .thenReturn(new OfferPageDto(List.of(o1), 1, 1, 0, 30, false, false))
            .thenReturn(new OfferPageDto(List.of(o1, o2), 2, 1, 0, 10, false, false));
        when(verdicts.findByFreelanceIdAndOfferId(10L, 100L)).thenReturn(Optional.empty());
        when(verdicts.findByFreelanceIdAndOfferId(10L, 101L)).thenReturn(Optional.empty());
        OfferTriageAiService.Verdict goodVerdict = mock(OfferTriageAiService.Verdict.class);
        when(goodVerdict.goodFit()).thenReturn(true);
        when(triage.triage(1L, 10L, 100L, DocumentLanguage.FR)).thenReturn(goodVerdict);
        when(triage.triage(1L, 10L, 101L, DocumentLanguage.FR)).thenThrow(new InvalidStateException("quota"));

        DashboardStatsDto.FollowUpDue due = new DashboardStatsDto.FollowUpDue();
        due.setContactId(5L);
        due.setProjectId(null);
        when(interactions.followUpsDue(eq(10L), anyInt(), any(LocalDate.class))).thenReturn(List.of(due));
        when(drafts.existsByFreelanceIdAndContactIdAndCreatedAtAfter(eq(10L), eq(5L), any())).thenReturn(false);
        when(messages.draftContactFollowUp(1L, 5L, DocumentLanguage.FR)).thenReturn(new MessageAiService.Draft("Sub", "Body"));

        service.runNightly();
        verify(drafts).save(any());
        assertPackAndSendDraft(service, packs, offers, drafts, contactEmails);
    }

    private static void assertPackAndSendDraft(AutopilotService service, AutopilotPackRepository packs,
                                               JobOfferRepository offers, AutopilotDraftRepository drafts,
                                               ContactEmailService contactEmails) {
        AutopilotPack pack = new AutopilotPack();
        pack.setId(7L);
        pack.setOfferId(100L);
        pack.setScreening("Q — A");
        JobOffer offer = new JobOffer();
        offer.setId(100L);
        offer.setTitle("Java");
        offer.setCompany("Acme");
        when(packs.findFirstByFreelanceIdAndOfferIdOrderByCreatedAtDesc(10L, 100L)).thenReturn(Optional.of(pack));
        when(offers.findById(100L)).thenReturn(Optional.of(offer));
        assertThat(service.packForOffer(10L, 100L)).isPresent();

        AutopilotDraft d = new AutopilotDraft();
        d.setId(8L);
        d.setContactId(5L);
        d.setSubject("Old");
        d.setBody("Old body");
        d.setCreatedAt(LocalDateTime.of(2026, 10, 14, 10, 0));
        d.setAnswer(true);
        when(drafts.findByIdAndFreelanceId(8L, 10L)).thenReturn(Optional.of(d));
        when(contactEmails.send(eq(1L), eq(10L), eq(5L), any())).thenReturn(mock(ContactInteractionDto.class));
        service.sendDraft(1L, 10L, 8L, new AutopilotService.SendDraftOptions("New Sub", "New Body", true, false, false, DocumentLanguage.FR));
        assertThatThrownBy(() -> service.sendDraft(1L, 10L, 8L,
            new AutopilotService.SendDraftOptions(" ", " ", false, false, false, DocumentLanguage.FR)))
            .isInstanceOf(InvalidStateException.class);

        ContactInteraction incoming = new ContactInteraction();
        incoming.setCreatedAt(LocalDateTime.of(2026, 10, 14, 12, 0));
        incoming.setDirection(InteractionDirection.INCOMING);
        ContactInteraction outgoing = new ContactInteraction();
        outgoing.setCreatedAt(LocalDateTime.of(2026, 10, 14, 13, 0));
        outgoing.setDirection(InteractionDirection.OUTGOING);
        assertThat(AutopilotService.overtaken(d, List.of(incoming))).isFalse();
        assertThat(AutopilotService.overtaken(d, List.of(outgoing))).isTrue();
        service.dropOld();
    }
}
