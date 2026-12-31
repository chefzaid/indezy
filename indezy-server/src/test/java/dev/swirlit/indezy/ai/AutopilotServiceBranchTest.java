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
        SavedOfferSearchRepository savedSearches = mock(SavedOfferSearchRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T04:10:00Z"), ZoneOffset.UTC);

        AutopilotService service = new AutopilotService(users, freelances, search, triage, verdicts, offers, ai,
            interactions, messages, drafts, contacts, applications, packs, clock);

        // sendDraft without email service
        assertThatThrownBy(() -> service.sendDraft(1L, 1L, 5L,
            new AutopilotService.SendDraftOptions(null, null, false, false, false, DocumentLanguage.FR)))
            .isInstanceOf(InvalidStateException.class);

        service.setOptionalDependencies(contactEmails, savedSearches);
        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setAutopilot(true);
        user.setLanguagePreference("fr");
        Freelance freelance = new Freelance();
        freelance.setId(10L);
        freelance.setEmail("z@ex.com");
        when(users.findByAutopilotTrue()).thenReturn(List.of(user));
        when(users.claimAutopilotRun(eq(1L), any(LocalDate.class))).thenReturn(1);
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
        when(drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(10L), any())).thenReturn(List.of());
        when(messages.draftContactFollowUp(1L, 5L, DocumentLanguage.FR)).thenReturn(new MessageAiService.Draft("Sub", "Body"));

        service.runNightly();
        verify(drafts).save(any());
        assertPackAndSendDraft(service, packs, offers, drafts, contactEmails);
    }

    @Test
    void skipsAccountAlreadyClaimedByAnotherReplicaAndReleasesDraftOnSendFailure() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        AutopilotDraftRepository drafts = mock(AutopilotDraftRepository.class);
        ContactEmailService contactEmails = mock(ContactEmailService.class);
        AutopilotService service = new AutopilotService(users, freelances, mock(OfferSearchService.class),
            mock(OfferTriageAiService.class), mock(OfferVerdictRepository.class), mock(JobOfferRepository.class),
            mock(AiService.class), mock(ContactInteractionService.class), mock(MessageAiService.class),
            drafts, mock(ContactRepository.class), mock(ApplicationPackAiService.class),
            mock(AutopilotPackRepository.class), Clock.fixed(Instant.parse("2026-10-15T04:10:00Z"), ZoneOffset.UTC));
        service.setOptionalDependencies(contactEmails, null);

        User claimedElsewhere = new User();
        claimedElsewhere.setId(9L);
        claimedElsewhere.setEmail("u@ex.com");
        claimedElsewhere.setAutopilot(true);
        when(users.findByAutopilotTrue()).thenReturn(List.of(claimedElsewhere));
        when(users.claimAutopilotRun(eq(9L), any(LocalDate.class))).thenReturn(0);
        service.runNightly();
        verify(freelances, org.mockito.Mockito.never()).findByEmail(any());

        // Email failure releases the draft claim so the user can retry
        AutopilotDraft d = new AutopilotDraft();
        d.setId(99L);
        d.setContactId(5L);
        d.setSubject("Sub");
        d.setBody("Body");
        when(drafts.findByIdAndFreelanceId(99L, 10L)).thenReturn(Optional.of(d));
        when(drafts.claimDraftSend(eq(99L), eq(10L), eq("Sub"), eq("Body"), any())).thenReturn(1);
        when(contactEmails.send(eq(1L), eq(10L), eq(5L), any())).thenThrow(new IllegalStateException("SMTP down"));
        assertThatThrownBy(() -> service.sendDraft(1L, 10L, 99L,
            new AutopilotService.SendDraftOptions(null, null, false, false, false, DocumentLanguage.FR)))
            .isInstanceOf(IllegalStateException.class);
        verify(drafts).releaseDraftSend(99L, 10L);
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
        when(drafts.claimDraftSend(eq(8L), eq(10L), any(), any(), any())).thenReturn(1, 0);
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

    @Test
    void coversInactiveUsersQueueFilteringDismissalsNullGuardsAndLimits() {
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
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T04:10:00Z"), ZoneOffset.UTC);

        AutopilotService service = new AutopilotService(users, freelances, search, triage, verdicts, offers, ai,
            interactions, messages, drafts, contacts, applications, packs, clock);

        // Inactive or autopilot-off users return 0 in run() and draft()
        User off = new User();
        off.setId(2L);
        off.setAutopilot(false);
        assertThat(service.run(off)).isZero();
        assertThat(service.draft(off)).isZero();

        User disabled = new User();
        disabled.setId(3L);
        disabled.setAutopilot(true);
        disabled.setDisabledAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        assertThat(service.run(disabled)).isZero();
        assertThat(service.draft(disabled)).isZero();

        // Missing freelance or AI unavailable return 0
        User active = new User();
        active.setId(4L);
        active.setEmail("en@ex.com");
        active.setAutopilot(true);
        active.setLanguagePreference("en");
        when(freelances.findByEmail("en@ex.com")).thenReturn(Optional.empty());
        assertThat(service.run(active)).isZero();
        assertThat(service.draft(active)).isZero();

        Freelance f = new Freelance();
        f.setId(20L);
        when(freelances.findByEmail("en@ex.com")).thenReturn(Optional.of(f));
        AiDtos.Status unavailable = mock(AiDtos.Status.class);
        when(unavailable.available()).thenReturn(false);
        when(ai.status(4L)).thenReturn(unavailable);
        assertThat(service.run(active)).isZero();
        assertThat(service.draft(active)).isZero();

        // runNightly without jdbcTemplate catches per-user RuntimeException
        when(users.findByAutopilotTrue()).thenReturn(List.of(active));
        when(ai.status(4L)).thenThrow(new RuntimeException("boom"));
        service.runNightly();

        // dismiss / dismissPack 404 and happy paths
        when(drafts.findByIdAndFreelanceId(99L, 20L)).thenReturn(Optional.empty());
        when(packs.findByIdAndFreelanceId(99L, 20L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.dismiss(20L, 99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.dismissPack(20L, 99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // sendDraft with blank override falls back to original draft subject/body
        service.setOptionalDependencies(contactEmails, null);
        AutopilotDraft original = new AutopilotDraft();
        original.setId(50L);
        original.setContactId(7L);
        original.setSubject("Orig Sub");
        original.setBody("Orig Body");
        when(drafts.findByIdAndFreelanceId(50L, 20L)).thenReturn(Optional.of(original));
        when(drafts.claimDraftSend(eq(50L), eq(20L), eq("Orig Sub"), eq("Orig Body"), any())).thenReturn(1);
        when(contactEmails.send(eq(4L), eq(20L), eq(7L), any())).thenReturn(mock(ContactInteractionDto.class));
        service.sendDraft(4L, 20L, 50L, new AutopilotService.SendDraftOptions("  ", null, false, false, false, DocumentLanguage.EN));
        verify(drafts).claimDraftSend(eq(50L), eq(20L), eq("Orig Sub"), eq("Orig Body"), any());

        // overtaken null/before/follow-up edge cases
        AutopilotDraft noCreated = new AutopilotDraft();
        assertThat(AutopilotService.overtaken(noCreated, List.of(new ContactInteraction()))).isFalse();
        AutopilotDraft followUp = new AutopilotDraft();
        followUp.setCreatedAt(LocalDateTime.of(2026, 10, 14, 10, 0));
        followUp.setAnswer(false);
        ContactInteraction nullTime = new ContactInteraction();
        ContactInteraction before = new ContactInteraction();
        before.setCreatedAt(LocalDateTime.of(2026, 10, 14, 9, 0));
        ContactInteraction afterIn = new ContactInteraction();
        afterIn.setCreatedAt(LocalDateTime.of(2026, 10, 14, 11, 0));
        afterIn.setDirection(InteractionDirection.INCOMING);
        assertThat(AutopilotService.overtaken(followUp, List.of(nullTime, before))).isFalse();
        assertThat(AutopilotService.overtaken(followUp, List.of(afterIn))).isTrue();
    }

    @Test
    void queueFiltersSentDraftsMissingOffersContactsNullClientAndBlankScreening() {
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
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T04:10:00Z"), ZoneOffset.UTC);

        AutopilotService service = new AutopilotService(users, freelances, search, triage, verdicts, offers, ai,
            interactions, messages, drafts, contacts, applications, packs, clock);

        when(users.findById(4L)).thenReturn(Optional.empty());
        dev.swirlit.indezy.model.OfferVerdict vMissing = new dev.swirlit.indezy.model.OfferVerdict();
        vMissing.setOfferId(999L);
        when(verdicts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(20L), any())).thenReturn(List.of(vMissing));

        AutopilotDraft sentDraft = new AutopilotDraft();
        sentDraft.setId(51L);
        sentDraft.setContactId(7L);
        sentDraft.setSentAt(Instant.EPOCH);
        AutopilotDraft liveDraft = new AutopilotDraft();
        liveDraft.setId(52L);
        liveDraft.setContactId(7L);
        liveDraft.setSubject("Hi");
        liveDraft.setBody("Body");
        liveDraft.setCreatedAt(LocalDateTime.of(2026, 10, 14, 10, 0));
        AutopilotDraft orphanDraft = new AutopilotDraft();
        orphanDraft.setId(53L);
        orphanDraft.setContactId(888L);
        when(drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(20L), any()))
            .thenReturn(List.of(sentDraft, liveDraft, orphanDraft));

        dev.swirlit.indezy.model.Contact cNoClient = new dev.swirlit.indezy.model.Contact();
        cNoClient.setId(7L);
        cNoClient.setFirstName("Sam");
        cNoClient.setLastName("Lee");
        when(contacts.findWithClientByIdInAndFreelanceId(any(), eq(20L))).thenReturn(List.of(cNoClient));
        when(interactions.recordedSince(any(), any())).thenReturn(java.util.Map.of());

        AutopilotPack pMissingOffer = new AutopilotPack();
        pMissingOffer.setId(60L);
        pMissingOffer.setOfferId(777L);
        AutopilotPack pBlankScreen = new AutopilotPack();
        pBlankScreen.setId(61L);
        pBlankScreen.setOfferId(778L);
        pBlankScreen.setScreening("   ");
        JobOffer offer778 = new JobOffer();
        offer778.setId(778L);
        offer778.setTitle("Dev");
        when(packs.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(20L), any()))
            .thenReturn(List.of(pMissingOffer, pBlankScreen));
        when(offers.findAllById(any())).thenReturn(List.of(offer778));

        AutopilotService.Queue q = service.queue(4L, 20L);
        assertThat(q.on()).isFalse();
        assertThat(q.offers()).isEmpty();
        assertThat(q.drafts()).singleElement().satisfies(dr -> assertThat(dr.company()).isNull());
        assertThat(q.packs()).singleElement().satisfies(pk -> assertThat(pk.screening()).isEmpty());
    }

    @Test
    void coversForfaitNullFiltersSendDraftNullAndBlankTruncationAndMultilineBreakers() {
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
        SavedOfferSearchRepository savedSearches = mock(SavedOfferSearchRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T04:10:00Z"), ZoneOffset.UTC);

        AutopilotService service = new AutopilotService(users, freelances, search, triage, verdicts, offers, ai,
            interactions, messages, drafts, contacts, applications, packs, clock);
        service.setOptionalDependencies(contactEmails, savedSearches);

        // Saved searches with null filters and non-FORFAIT filters -> hasForfaitSavedSearch false
        User user = new User();
        user.setId(1L);
        user.setEmail("u@ex.com");
        user.setAutopilot(true);
        Freelance f = new Freelance();
        f.setId(10L);
        when(freelances.findByEmail("u@ex.com")).thenReturn(Optional.of(f));
        AiDtos.Status ok = mock(AiDtos.Status.class);
        when(ok.available()).thenReturn(true);
        when(ai.status(1L)).thenReturn(ok);
        SavedOfferSearch sNull = new SavedOfferSearch();
        SavedOfferSearch sRegie = new SavedOfferSearch();
        sRegie.setFilters("{\"pricingKind\":\"REGIE\"}");
        when(savedSearches.findByFreelanceIdOrderByNameAsc(10L)).thenReturn(List.of(sNull, sRegie));
        when(search.foundBetween(eq(10L), any(), any(), any(), anyInt()))
            .thenReturn(new OfferPageDto(List.of(), 0, 0, 0, 30, false, false));
        assertThat(service.run(user)).isZero();

        // sendDraft with null subject + blank body (keeps originals), then oversized subject/body (triggers cut truncation)
        AutopilotDraft d1 = new AutopilotDraft();
        d1.setId(71L);
        d1.setContactId(5L);
        d1.setSubject("OrigS");
        d1.setBody("OrigB");
        AutopilotDraft d2 = new AutopilotDraft();
        d2.setId(72L);
        d2.setContactId(5L);
        when(drafts.findByIdAndFreelanceId(71L, 10L)).thenReturn(Optional.of(d1));
        when(drafts.findByIdAndFreelanceId(72L, 10L)).thenReturn(Optional.of(d2));
        when(drafts.claimDraftSend(eq(71L), eq(10L), any(), any(), any())).thenReturn(1);
        when(drafts.claimDraftSend(eq(72L), eq(10L), any(), any(), any())).thenReturn(1);
        when(contactEmails.send(eq(1L), eq(10L), eq(5L), any())).thenReturn(mock(ContactInteractionDto.class));
        service.sendDraft(1L, 10L, 71L, new AutopilotService.SendDraftOptions(null, "   ", false, false, false, DocumentLanguage.FR));
        verify(drafts).claimDraftSend(eq(71L), eq(10L), eq("OrigS"), eq("OrigB"), any());
        service.sendDraft(1L, 10L, 72L, new AutopilotService.SendDraftOptions(
            "S".repeat(AutopilotDraft.SUBJECT_MAX + 20), "B".repeat(AutopilotDraft.BODY_MAX + 20),
            false, false, false, DocumentLanguage.FR));
        verify(drafts).claimDraftSend(eq(72L), eq(10L), eq("S".repeat(AutopilotDraft.SUBJECT_MAX)),
            eq("B".repeat(AutopilotDraft.BODY_MAX)), any());

        // draft() with null subject/body from MessageAiService triggers cut(null, ...)
        DashboardStatsDto.FollowUpDue due = new DashboardStatsDto.FollowUpDue();
        due.setContactId(6L);
        when(interactions.followUpsDue(eq(10L), anyInt(), any(LocalDate.class))).thenReturn(List.of(due));
        when(drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(10L), any())).thenReturn(List.of());
        when(messages.draftContactFollowUp(1L, 6L, DocumentLanguage.EN)).thenReturn(new MessageAiService.Draft(null, null));
        assertThat(service.draft(user)).isEqualTo(1);

        // packForOffer with null screening & multiline screening containing blank lines
        JobOffer offer = new JobOffer();
        offer.setId(100L);
        offer.setTitle("Dev");
        when(offers.findById(100L)).thenReturn(Optional.of(offer));
        AutopilotPack nullScreen = new AutopilotPack();
        nullScreen.setId(80L);
        nullScreen.setOfferId(100L);
        nullScreen.setScreening(null);
        AutopilotPack multiScreen = new AutopilotPack();
        multiScreen.setId(81L);
        multiScreen.setOfferId(100L);
        multiScreen.setScreening("Line 1\n   \nLine 2");
        when(packs.findFirstByFreelanceIdAndOfferIdOrderByCreatedAtDesc(10L, 100L))
            .thenReturn(Optional.of(nullScreen), Optional.of(multiScreen));
        assertThat(service.packForOffer(10L, 100L).orElseThrow().screening()).isEmpty();
        assertThat(service.packForOffer(10L, 100L).orElseThrow().screening()).containsExactly("Line 1", "Line 2");
    }
}
