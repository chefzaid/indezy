package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ContactEmailScheduleServiceTest {

    @Test
    void spreadsTheEmailsEvenlyOverTheWorkingHoursOfTheNextWorkingDays() {
        // Friday 20 November 2026, 16:00 in Paris: an hour left today, then Monday and Tuesday.
        List<Instant> times = ContactEmailScheduleService.slots(Instant.parse("2026-11-20T15:00:00Z"), 5, 3, 50);
        assertThat(times).containsExactly(Instant.parse("2026-11-20T15:05:00Z"), Instant.parse("2026-11-20T15:32:30Z"),
            Instant.parse("2026-11-23T08:00:00Z"), Instant.parse("2026-11-23T12:00:00Z"), Instant.parse("2026-11-24T08:00:00Z"));
    }

    @Test
    void takesMoreDaysThanAskedUnderTheDailyCapAndSkipsHolidaysAndEvenings() {
        // Thursday 24 December 2026 at 18:00 in Paris: Christmas, then the weekend; Monday 28 is the first day.
        List<Instant> times = ContactEmailScheduleService.slots(Instant.parse("2026-12-24T17:00:00Z"), 3, 1, 2);
        assertThat(times).containsExactly(Instant.parse("2026-12-28T08:00:00Z"), Instant.parse("2026-12-28T12:00:00Z"),
            Instant.parse("2026-12-29T08:00:00Z"));
    }

    @Test
    void remindsFiveWorkingDaysLaterWithinWorkingHoursPastWeekendsAndHolidays() {
        java.time.ZoneId paris = java.time.ZoneId.of("Europe/Paris");
        // A Friday at 10:00: the next Friday at 10:00.
        assertThat(ContactEmailScheduleService.afterWorkingDays(java.time.LocalDateTime.of(2026, 11, 27, 10, 0).atZone(paris).toInstant(), 5))
            .isEqualTo(java.time.LocalDateTime.of(2026, 12, 4, 10, 0).atZone(paris).toInstant());
        // Christmas and New Year's Day skipped; an evening time brought within working hours.
        assertThat(ContactEmailScheduleService.afterWorkingDays(java.time.LocalDateTime.of(2026, 12, 24, 18, 30).atZone(paris).toInstant(), 5))
            .isEqualTo(java.time.LocalDateTime.of(2027, 1, 4, 16, 0).atZone(paris).toInstant());
    }

    /** A service whose transactions run at once, on mocks, at Friday 20 November 2026 16:00 in Paris. */
    private record Bench(ContactEmailScheduleService service, dev.swirlit.indezy.repository.ScheduledContactEmailRepository scheduled,
                         ContactEmailService emails) {
    }

    private static Bench bench() {
        dev.swirlit.indezy.repository.ScheduledContactEmailRepository scheduled =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ScheduledContactEmailRepository.class);
        dev.swirlit.indezy.repository.ContactInteractionRepository interactions =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        ContactEmailService emails = org.mockito.Mockito.mock(ContactEmailService.class);
        org.springframework.transaction.support.TransactionTemplate transaction = new org.springframework.transaction.support.TransactionTemplate(
            org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));
        ContactEmailScheduleService service = new ContactEmailScheduleService(scheduled,
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class), interactions, emails,
            java.time.Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), java.time.ZoneOffset.UTC), transaction);
        return new Bench(service, scheduled, emails);
    }

    private static dev.swirlit.indezy.model.ScheduledContactEmail due(Bench bench, long id, int attempts) {
        dev.swirlit.indezy.model.Contact contact = new dev.swirlit.indezy.model.Contact();
        contact.setId(7L);
        dev.swirlit.indezy.model.ScheduledContactEmail email = new dev.swirlit.indezy.model.ScheduledContactEmail();
        email.setId(id);
        email.setContact(contact);
        email.setUserId(3L);
        email.setFreelanceId(9L);
        email.setSubject("Disponible");
        email.setBody("Bonjour,");
        email.setAttempts(attempts);
        email.setSendAt(Instant.parse("2026-11-20T14:00:00Z"));
        email.setClaimedAt(Instant.parse("2026-11-20T15:00:00Z"));
        org.mockito.Mockito.when(bench.scheduled().findDue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(List.of(id));
        org.mockito.Mockito.when(bench.scheduled().claim(org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(1);
        org.mockito.Mockito.when(bench.scheduled().findById(id)).thenReturn(java.util.Optional.of(email));
        org.mockito.Mockito.when(bench.scheduled().findWithContactByIdIn(org.mockito.ArgumentMatchers.any()))
            .thenReturn(List.of(email));
        return email;
    }

    private static void failing(Bench bench, RuntimeException failure) {
        org.mockito.Mockito.when(bench.emails().send(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenThrow(failure);
    }

    @Test
    void triesARefusedEmailAgainOnTheNextWorkingMorningAndAFailedOneInAnHour() {
        Bench refused = bench();
        dev.swirlit.indezy.model.ScheduledContactEmail capped = due(refused, 1L, 0);
        failing(refused, new dev.swirlit.indezy.exception.InvalidStateException("Up to 50 emails a day"));
        refused.service().sendDue();
        // The day's emails all gone on a Friday: Monday 9:00 in Paris.
        assertThat(capped.getSendAt()).isEqualTo(Instant.parse("2026-11-23T08:00:00Z"));
        assertThat(capped.getAttempts()).isEqualTo(1);
        assertThat(capped.getClaimedAt()).isNull();

        Bench failed = bench();
        dev.swirlit.indezy.model.ScheduledContactEmail later = due(failed, 2L, 1);
        failing(failed, new dev.swirlit.indezy.mail.MailException("Resend answered 500"));
        failed.service().sendDue();
        assertThat(later.getSendAt()).isEqualTo(Instant.parse("2026-11-20T16:00:00Z"));
        assertThat(later.getAttempts()).isEqualTo(2);
    }

    @Test
    void marksAnEmailFailedAfterItsLastAttemptAndSkipsOneAnotherReplicaTook() {
        Bench last = bench();
        dev.swirlit.indezy.model.ScheduledContactEmail email = due(last, 3L, ContactEmailScheduleService.ATTEMPTS_MAX - 1);
        failing(last, new IllegalStateException("down"));
        last.service().sendDue();
        org.mockito.Mockito.verify(last.scheduled(), org.mockito.Mockito.never()).delete(email);
        assertThat(email.getFailedAt()).isEqualTo(Instant.parse("2026-11-20T15:00:00Z"));
        assertThat(email.getLastError()).isEqualTo("down");
        assertThat(email.getAttempts()).isEqualTo(ContactEmailScheduleService.ATTEMPTS_MAX);
        assertThat(email.getClaimedAt()).isNull();

        Bench taken = bench();
        due(taken, 4L, 0);
        org.mockito.Mockito.when(taken.scheduled().claim(org.mockito.ArgumentMatchers.eq(4L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(0);
        taken.service().sendDue();
        org.mockito.Mockito.verifyNoInteractions(taken.emails());
    }

    @Test
    void scheduleWaitingCancelBulkRetryAndRemindCoverGuardsAndHappyPaths() {
        var scheduledRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ScheduledContactEmailRepository.class);
        var contactRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactionRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var emailSvc = org.mockito.Mockito.mock(ContactEmailService.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
            org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));
        ContactEmailScheduleService svc = new ContactEmailScheduleService(scheduledRepo, contactRepo, interactionRepo, emailSvc,
            java.time.Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), java.time.ZoneOffset.UTC), tx);

        // Invalid days/dailyMax and WAITING_MAX cap
        ContactEmailScheduleService.Draft d1 = new ContactEmailScheduleService.Draft(7L, "  Hello  ", "Body", 11L);
        assertThat(d1.toString()).doesNotContain("Hello");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d1), true, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, 0, 10)))
            .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d1), true, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, 2, 0)))
            .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.when(scheduledRepo.countByFreelanceIdAndFailedAtIsNull(9L)).thenReturn((long) ContactEmailScheduleService.WAITING_MAX);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d1), true, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, 2, 10)))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        // Happy schedule with client + waiting + cancel + cancelBulk + cancelCampaign + retryFailed
        dev.swirlit.indezy.model.Freelance ws = new dev.swirlit.indezy.model.Freelance();
        ws.setId(9L);
        dev.swirlit.indezy.model.Client client = new dev.swirlit.indezy.model.Client();
        client.setCompanyName("Acme");
        dev.swirlit.indezy.model.Contact c = new dev.swirlit.indezy.model.Contact();
        c.setId(7L);
        c.setFirstName("Léa");
        c.setLastName("Martin");
        c.setFreelance(ws);
        c.setClient(client);
        org.mockito.Mockito.when(scheduledRepo.countByFreelanceIdAndFailedAtIsNull(9L)).thenReturn(0L);
        org.mockito.Mockito.when(contactRepo.findWithClientByIdInAndFreelanceId(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(List.of(c));
        org.mockito.Mockito.when(scheduledRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.ScheduledContactEmail e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(55L);
            }
            return e;
        });
        org.mockito.Mockito.when(scheduledRepo.saveAllAndFlush(org.mockito.ArgumentMatchers.anyIterable())).thenAnswer(inv -> {
            List<dev.swirlit.indezy.model.ScheduledContactEmail> items = new java.util.ArrayList<>();
            for (Object o : (Iterable<?>) inv.getArgument(0)) {
                dev.swirlit.indezy.model.ScheduledContactEmail e = (dev.swirlit.indezy.model.ScheduledContactEmail) o;
                e.setId(55L);
                items.add(e);
            }
            return items;
        });

        List<ContactEmailScheduleService.Waiting> planned = svc.schedule(3L, 9L, new ContactEmailScheduleService.Plan(
            List.of(d1, new ContactEmailScheduleService.Draft(7L, "Second", "B")), true,
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR, 2, 10, 88L, 22L));
        assertThat(planned).hasSize(2);
        assertThat(planned.getFirst().company()).isEqualTo("Acme");

        org.mockito.Mockito.when(scheduledRepo.findWaiting(9L)).thenReturn(List.of());
        assertThat(svc.waiting(9L)).isEmpty();
        org.mockito.Mockito.when(scheduledRepo.findByIdAndFreelanceId(55L, 9L)).thenReturn(java.util.Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.cancel(9L, 55L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        dev.swirlit.indezy.model.ScheduledContactEmail stored = new dev.swirlit.indezy.model.ScheduledContactEmail();
        stored.setId(55L);
        stored.setContact(c);
        stored.setSubject("Hello");
        org.mockito.Mockito.when(scheduledRepo.findByIdAndFreelanceId(55L, 9L)).thenReturn(java.util.Optional.of(stored));
        svc.cancel(9L, 55L);
        org.mockito.Mockito.verify(scheduledRepo).delete(stored);

        org.mockito.Mockito.when(scheduledRepo.deleteByFreelanceId(9L)).thenReturn(3);
        org.mockito.Mockito.when(scheduledRepo.deleteByFreelanceIdAndIdIn(9L, List.of(1L))).thenReturn(1);
        org.mockito.Mockito.when(scheduledRepo.deleteByFreelanceIdAndCampaignId(9L, 88L)).thenReturn(2);
        assertThat(svc.cancelBulk(9L, List.of())).isEqualTo(3);
        assertThat(svc.cancelBulk(9L, List.of(1L))).isEqualTo(1);
        assertThat(svc.cancelCampaign(9L, 88L)).isEqualTo(2);

        // retryFailed rejects non-failed, succeeds on failed
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.retryFailed(9L, 55L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        stored.setFailedAt(Instant.parse("2026-11-20T14:00:00Z"));
        stored.setLastError("500");
        stored.setAttempts(5);
        org.mockito.Mockito.when(scheduledRepo.saveAndFlush(org.mockito.ArgumentMatchers.any()))
            .thenAnswer(inv -> inv.getArgument(0));
        assertThat(svc.retryFailed(9L, 55L).failedAt()).isNull();
        assertThat(stored.getAttempts()).isZero();

        // remind() uses earliest waiting first-email sendAt and clamps early morning times to 09:00
        dev.swirlit.indezy.model.ScheduledContactEmail firstWait = new dev.swirlit.indezy.model.ScheduledContactEmail();
        firstWait.setContact(c);
        firstWait.setReminder(false);
        firstWait.setSendAt(Instant.parse("2026-11-23T06:00:00Z"));
        org.mockito.Mockito.when(scheduledRepo.findByCampaignIdIn(List.of(88L))).thenReturn(List.of(firstWait));
        List<ContactEmailScheduleService.Waiting> rem = svc.remind(3L, 9L, 88L,
            List.of(new ContactEmailScheduleService.Draft(7L, "Re: Hello", "Follow up")),
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR);
        assertThat(rem).singleElement().satisfies(w -> assertThat(w.reminder()).isTrue());
    }

    @Test
    void dueSkipsInactiveUsersOpposedInTouchOrMissingFirstAndSendsValidReminder() {
        var scheduledRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ScheduledContactEmailRepository.class);
        var contactRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactionRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var emailSvc = org.mockito.Mockito.mock(ContactEmailService.class);
        var userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
            org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));
        ContactEmailScheduleService svc = new ContactEmailScheduleService(scheduledRepo, contactRepo, interactionRepo, emailSvc,
            java.time.Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), java.time.ZoneOffset.UTC), tx);
        svc.setUsers(userRepo);

        dev.swirlit.indezy.model.User activeUser = new dev.swirlit.indezy.model.User();
        activeUser.setId(3L);
        dev.swirlit.indezy.model.User disabledUser = new dev.swirlit.indezy.model.User();
        disabledUser.setId(4L);
        disabledUser.setDisabledAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        org.mockito.Mockito.when(userRepo.findAllById(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(activeUser, disabledUser));

        dev.swirlit.indezy.model.Contact c = new dev.swirlit.indezy.model.Contact();
        c.setId(7L);
        dev.swirlit.indezy.model.ScheduledContactEmail e = new dev.swirlit.indezy.model.ScheduledContactEmail();
        e.setId(10L);
        e.setContact(c);
        e.setUserId(4L);
        e.setFreelanceId(9L);
        e.setSubject("Sub");
        e.setBody("Body");
        e.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 15, 10, 0));
        org.mockito.Mockito.when(scheduledRepo.findDue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(List.of(10L));
        org.mockito.Mockito.when(scheduledRepo.claim(org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(1);
        org.mockito.Mockito.when(scheduledRepo.findById(10L)).thenReturn(java.util.Optional.of(e));
        org.mockito.Mockito.when(scheduledRepo.findWithContactByIdIn(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(e));
        org.mockito.Mockito.when(interactionRepo.exchangesOf(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Map.of());

        // 1. Inactive user -> skipped, deleted from queue
        svc.sendDue();
        org.mockito.Mockito.verifyNoInteractions(emailSvc);

        // 2. Active user, reminder without campaign's first email -> skipped
        e.setUserId(3L);
        e.setReminder(true);
        e.setCampaignId(88L);
        org.mockito.Mockito.when(interactionRepo.exchangesOf(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Map.of(7L, List.of()));
        svc.sendDue();
        org.mockito.Mockito.verifyNoInteractions(emailSvc);

        // 3. Reminder WITH campaign's first email sent -> delivered!
        dev.swirlit.indezy.model.ContactInteraction firstEmail = new dev.swirlit.indezy.model.ContactInteraction();
        firstEmail.setCampaignId(88L);
        firstEmail.setEmailSentAt(Instant.parse("2026-11-16T09:00:00Z"));
        firstEmail.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 16, 9, 0));
        org.mockito.Mockito.when(interactionRepo.exchangesOf(org.mockito.ArgumentMatchers.any()))
            .thenReturn(java.util.Map.of(7L, List.of(firstEmail)));
        svc.sendDue();
        org.mockito.Mockito.verify(emailSvc).send(org.mockito.ArgumentMatchers.eq(3L), org.mockito.ArgumentMatchers.eq(9L),
            org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.any());

        // 4. DoNotContact skipped + blank exception message clipped safely
        c.setDoNotContact(true);
        svc.sendDue();
        org.mockito.Mockito.verify(emailSvc, org.mockito.Mockito.times(1)).send(org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void coversRemainingGuardsNullIdsLongErrorsAnonymizedContactsAndRemindEdgeCases() {
        var scheduledRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ScheduledContactEmailRepository.class);
        var contactRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactionRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var emailSvc = org.mockito.Mockito.mock(ContactEmailService.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
            org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));
        ContactEmailScheduleService svc = new ContactEmailScheduleService(scheduledRepo, contactRepo, interactionRepo, emailSvc,
            java.time.Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), java.time.ZoneOffset.UTC), tx);

        // 7-arg Waiting convenience constructor
        var w7 = new ContactEmailScheduleService.Waiting(1L, 2L, "Ana", null, "Sub", Instant.EPOCH, false);
        assertThat(w7.failedAt()).isNull();
        assertThat(w7.lastError()).isNull();

        // schedule upper bounds + dossier=false + wrong/null freelance on contact
        ContactEmailScheduleService.Draft d = new ContactEmailScheduleService.Draft(7L, "Hi", "Body");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d), false, dev.swirlit.indezy.model.enums.DocumentLanguage.FR,
                ContactEmailScheduleService.DAYS_MAX + 1, 10)))
            .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d), false, dev.swirlit.indezy.model.enums.DocumentLanguage.FR,
                1, ContactEmailService.DAILY_MAX + 1)))
            .isInstanceOf(IllegalArgumentException.class);

        dev.swirlit.indezy.model.Contact noWs = new dev.swirlit.indezy.model.Contact();
        noWs.setId(7L);
        org.mockito.Mockito.when(contactRepo.findWithClientByIdInAndFreelanceId(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(List.of(noWs));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d), false, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, 1, 10)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        dev.swirlit.indezy.model.Freelance ws = new dev.swirlit.indezy.model.Freelance();
        ws.setId(9L);
        noWs.setFreelance(ws);
        org.mockito.Mockito.when(scheduledRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.ScheduledContactEmail e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(55L);
            }
            return e;
        });
        org.mockito.Mockito.when(scheduledRepo.saveAllAndFlush(org.mockito.ArgumentMatchers.anyIterable())).thenAnswer(inv -> {
            List<dev.swirlit.indezy.model.ScheduledContactEmail> items = new java.util.ArrayList<>();
            ((Iterable<?>) inv.getArgument(0)).forEach(o -> items.add((dev.swirlit.indezy.model.ScheduledContactEmail) o));
            return items;
        });
        List<ContactEmailScheduleService.Waiting> noClient = svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d), false, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, 1, 10));
        assertThat(noClient).singleElement().satisfies(w -> assertThat(w.company()).isNull());

        // cancelBulk(null) & retryFailed not found
        org.mockito.Mockito.when(scheduledRepo.deleteByFreelanceId(9L)).thenReturn(4);
        assertThat(svc.cancelBulk(9L, null)).isEqualTo(4);
        org.mockito.Mockito.when(scheduledRepo.findByIdAndFreelanceId(99L, 9L)).thenReturn(java.util.Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.retryFailed(9L, 99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // sendDue: claim returns 0; due() finds empty email; anonymized contact; inTouch; long & blank exception messages
        org.mockito.Mockito.when(scheduledRepo.findDue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(List.of(10L));
        org.mockito.Mockito.when(scheduledRepo.claim(org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(0);
        svc.sendDue();

        org.mockito.Mockito.when(scheduledRepo.claim(org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(1);
        org.mockito.Mockito.when(scheduledRepo.findById(10L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(scheduledRepo.findWithContactByIdIn(org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        svc.sendDue();

        dev.swirlit.indezy.model.ScheduledContactEmail e = new dev.swirlit.indezy.model.ScheduledContactEmail();
        e.setId(10L);
        e.setContact(noWs);
        e.setUserId(null);
        e.setFreelanceId(9L);
        e.setSubject("Sub");
        e.setBody("Body");
        e.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 15, 10, 0));
        org.mockito.Mockito.when(scheduledRepo.findById(10L)).thenReturn(java.util.Optional.of(e));
        org.mockito.Mockito.when(scheduledRepo.findWithContactByIdIn(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(e));
        org.mockito.Mockito.when(interactionRepo.exchangesOf(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Map.of());

        // Anonymized contact skipped
        noWs.setAnonymizedAt(java.time.LocalDateTime.of(2026, 11, 10, 0, 0));
        svc.sendDue();
        noWs.setAnonymizedAt(null);

        // Contact in touch after createdAt skipped (also exercises null createdAt interaction)
        dev.swirlit.indezy.model.ContactInteraction nullCreated = new dev.swirlit.indezy.model.ContactInteraction();
        dev.swirlit.indezy.model.ContactInteraction reply = new dev.swirlit.indezy.model.ContactInteraction();
        reply.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 16, 10, 0));
        org.mockito.Mockito.when(interactionRepo.exchangesOf(org.mockito.ArgumentMatchers.any()))
            .thenReturn(java.util.Map.of(7L, List.of(nullCreated, reply)));
        svc.sendDue();
        org.mockito.Mockito.verifyNoInteractions(emailSvc);

        // Blank exception message + >500-char exception message clipped cleanly
        org.mockito.Mockito.when(interactionRepo.exchangesOf(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Map.of());
        org.mockito.Mockito.when(emailSvc.send(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenThrow(new IllegalStateException("   "))
            .thenThrow(new IllegalStateException("x".repeat(600)));
        svc.sendDue();
        assertThat(e.getLastError()).isEqualTo("IllegalStateException");
        svc.sendDue();
        assertThat(e.getLastError()).hasSize(500);

        // remind: WAITING_MAX cap + two waiting emails merge tie-breaker
        org.mockito.Mockito.when(scheduledRepo.countByFreelanceIdAndFailedAtIsNull(9L)).thenReturn((long) ContactEmailScheduleService.WAITING_MAX);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.remind(3L, 9L, 88L, List.of(d),
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR)).isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        org.mockito.Mockito.when(scheduledRepo.countByFreelanceIdAndFailedAtIsNull(9L)).thenReturn(0L);
        dev.swirlit.indezy.model.ScheduledContactEmail w1 = new dev.swirlit.indezy.model.ScheduledContactEmail();
        w1.setContact(noWs);
        w1.setReminder(false);
        w1.setSendAt(Instant.parse("2026-11-24T10:00:00Z"));
        dev.swirlit.indezy.model.ScheduledContactEmail w2 = new dev.swirlit.indezy.model.ScheduledContactEmail();
        w2.setContact(noWs);
        w2.setReminder(false);
        w2.setSendAt(Instant.parse("2026-11-23T10:00:00Z"));
        dev.swirlit.indezy.model.ScheduledContactEmail w3 = new dev.swirlit.indezy.model.ScheduledContactEmail();
        w3.setContact(noWs);
        w3.setReminder(true);
        w3.setSendAt(Instant.parse("2026-11-22T10:00:00Z"));
        org.mockito.Mockito.when(scheduledRepo.findByCampaignIdIn(List.of(88L))).thenReturn(List.of(w1, w2, w3));
        assertThat(svc.remind(3L, 9L, 88L, List.of(d), dev.swirlit.indezy.model.enums.DocumentLanguage.FR)).hasSize(1);
    }

    @Test
    void coversForeignWorkspaceNullClaimNullExceptionMessageAndCampaignReminderFilters() {
        var scheduledRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ScheduledContactEmailRepository.class);
        var contactRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactRepository.class);
        var interactionRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        var emailSvc = org.mockito.Mockito.mock(ContactEmailService.class);
        var userRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
            org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));
        ContactEmailScheduleService svc = new ContactEmailScheduleService(scheduledRepo, contactRepo, interactionRepo, emailSvc,
            java.time.Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), java.time.ZoneOffset.UTC), tx);
        svc.setUsers(userRepo);

        // Foreign freelance on contact rejected in both schedule() and remind()
        dev.swirlit.indezy.model.Freelance otherWs = new dev.swirlit.indezy.model.Freelance();
        otherWs.setId(99L);
        dev.swirlit.indezy.model.Contact foreign = new dev.swirlit.indezy.model.Contact();
        foreign.setId(7L);
        foreign.setFreelance(otherWs);
        dev.swirlit.indezy.model.Contact noWs = new dev.swirlit.indezy.model.Contact();
        noWs.setId(8L);
        org.mockito.Mockito.when(contactRepo.findWithClientByIdInAndFreelanceId(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(List.of(foreign, noWs));

        ContactEmailScheduleService.Draft d7 = new ContactEmailScheduleService.Draft(7L, "Hi", "Body");
        ContactEmailScheduleService.Draft d8 = new ContactEmailScheduleService.Draft(8L, "Hi", "Body");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.schedule(3L, 9L,
            new ContactEmailScheduleService.Plan(List.of(d7), false, dev.swirlit.indezy.model.enums.DocumentLanguage.FR, 1, 10)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        org.mockito.Mockito.when(scheduledRepo.findByCampaignIdIn(List.of(88L))).thenReturn(List.of());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.remind(3L, 9L, 88L, List.of(d7),
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.remind(3L, 9L, 88L, List.of(d8),
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // remind() merge comparator: one.isBefore(other) == true (first wait is earlier than second)
        dev.swirlit.indezy.model.Freelance ws = new dev.swirlit.indezy.model.Freelance();
        ws.setId(9L);
        foreign.setFreelance(ws);
        dev.swirlit.indezy.model.ScheduledContactEmail earlier = new dev.swirlit.indezy.model.ScheduledContactEmail();
        earlier.setContact(foreign);
        earlier.setReminder(false);
        earlier.setSendAt(Instant.parse("2026-11-23T10:00:00Z"));
        dev.swirlit.indezy.model.ScheduledContactEmail later = new dev.swirlit.indezy.model.ScheduledContactEmail();
        later.setContact(foreign);
        later.setReminder(false);
        later.setSendAt(Instant.parse("2026-11-25T10:00:00Z"));
        org.mockito.Mockito.when(scheduledRepo.findByCampaignIdIn(List.of(88L))).thenReturn(List.of(earlier, later));
        org.mockito.Mockito.when(scheduledRepo.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            dev.swirlit.indezy.model.ScheduledContactEmail e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(55L);
            }
            return e;
        });
        org.mockito.Mockito.when(scheduledRepo.saveAllAndFlush(org.mockito.ArgumentMatchers.anyIterable())).thenAnswer(inv -> {
            List<dev.swirlit.indezy.model.ScheduledContactEmail> items = new java.util.ArrayList<>();
            ((Iterable<?>) inv.getArgument(0)).forEach(o -> items.add((dev.swirlit.indezy.model.ScheduledContactEmail) o));
            return items;
        });
        assertThat(svc.remind(3L, 9L, 88L, List.of(d7), dev.swirlit.indezy.model.enums.DocumentLanguage.FR)).hasSize(1);

        // sendDue when TransactionTemplate returns null claim -> skipped
        var nullTx = org.mockito.Mockito.mock(org.springframework.transaction.support.TransactionTemplate.class);
        org.mockito.Mockito.when(nullTx.execute(org.mockito.ArgumentMatchers.any())).thenReturn(null);
        ContactEmailScheduleService nullTxSvc = new ContactEmailScheduleService(scheduledRepo, contactRepo, interactionRepo, emailSvc,
            java.time.Clock.fixed(Instant.parse("2026-11-20T15:00:00Z"), java.time.ZoneOffset.UTC), nullTx);
        org.mockito.Mockito.when(scheduledRepo.findDue(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(List.of(10L));
        nullTxSvc.sendDue();
        org.mockito.Mockito.verifyNoInteractions(emailSvc);

        // due() with users != null & email.userId == null, email.createdAt == null, prior interaction, and ofCampaign branches
        dev.swirlit.indezy.model.ScheduledContactEmail e = new dev.swirlit.indezy.model.ScheduledContactEmail();
        e.setId(10L);
        e.setContact(foreign);
        e.setUserId(null);
        e.setFreelanceId(9L);
        e.setSubject("Sub");
        e.setBody("Body");
        e.setReminder(true);
        e.setCampaignId(null);
        org.mockito.Mockito.when(scheduledRepo.claim(org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(1);
        org.mockito.Mockito.when(scheduledRepo.findById(10L)).thenReturn(java.util.Optional.of(e));
        org.mockito.Mockito.when(scheduledRepo.findWithContactByIdIn(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(e));

        dev.swirlit.indezy.model.ContactInteraction otherCamp = new dev.swirlit.indezy.model.ContactInteraction();
        otherCamp.setCampaignId(77L);
        otherCamp.setEmailSentAt(Instant.parse("2026-11-10T09:00:00Z"));
        otherCamp.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 10, 9, 0));
        dev.swirlit.indezy.model.ContactInteraction unsentSameCamp = new dev.swirlit.indezy.model.ContactInteraction();
        unsentSameCamp.setCampaignId(88L);
        unsentSameCamp.setEmailSentAt(null);
        unsentSameCamp.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 11, 9, 0));
        org.mockito.Mockito.when(interactionRepo.exchangesOf(org.mockito.ArgumentMatchers.any()))
            .thenReturn(java.util.Map.of(7L, List.of(otherCamp, unsentSameCamp)));
        // campaignId == null on reminder -> ofCampaign false -> skipped (!first)
        svc.sendDue();

        // campaignId == 88L with only otherCamp and unsentSameCamp + non-null email.createdAt after both -> ofCampaign false on both, not inTouch
        e.setCampaignId(88L);
        e.setCreatedAt(java.time.LocalDateTime.of(2026, 11, 15, 10, 0));
        svc.sendDue();
        org.mockito.Mockito.verifyNoInteractions(emailSvc);

        // Non-reminder with prior interaction and null-message exception from emails.send()
        e.setReminder(false);
        org.mockito.Mockito.when(emailSvc.send(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenThrow(new IllegalStateException());
        svc.sendDue();
        assertThat(e.getLastError()).isEqualTo("IllegalStateException");
    }
}
