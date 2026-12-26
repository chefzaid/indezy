package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.enums.SavedSearchEmails;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** When a saved search's email is due: 30 minutes after the last one, or once a day at its hour, Paris time. */
class SavedSearchEmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-23T06:30:00Z");

    @Test
    void groupsTheOffersSentAtOnceEveryThirtyMinutes() {
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.INSTANT, null, null), NOW)).isTrue();
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.INSTANT, null, NOW.minus(Duration.ofMinutes(29))), NOW)).isFalse();
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.INSTANT, null, NOW.minus(Duration.ofMinutes(30))), NOW)).isTrue();
    }

    @Test
    void sendsADigestOnceADayAtItsHourParisTime() {
        // 08:30 in Paris (summer time): today's 08:00 email is due once, until tomorrow's.
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.DAILY, 8, Instant.parse("2026-10-22T07:00:00Z")), NOW)).isTrue();
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.DAILY, 8, Instant.parse("2026-10-23T06:10:00Z")), NOW)).isFalse();
        // 07:30 in Paris: yesterday's was sent, today's is not due yet.
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.DAILY, 8, Instant.parse("2026-10-22T07:00:00Z")),
            Instant.parse("2026-10-23T05:30:00Z"))).isFalse();
        // Without an hour, at 8; after the change to winter time, 08:00 in Paris is 07:00 UTC.
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.DAILY, null, Instant.parse("2026-10-25T07:00:00Z")),
            Instant.parse("2026-10-26T06:59:00Z"))).isFalse();
        assertThat(SavedSearchEmailService.isDue(search(SavedSearchEmails.DAILY, null, Instant.parse("2026-10-25T07:00:00Z")),
            Instant.parse("2026-10-26T07:00:00Z"))).isTrue();
    }

    private static SavedOfferSearch search(SavedSearchEmails frequency, Integer hour, Instant emailedUntil) {
        SavedOfferSearch search = new SavedOfferSearch();
        search.setEmailFrequency(frequency);
        search.setEmailHour(hour);
        search.setEmailedUntil(emailedUntil);
        return search;
    }

    @Test
    @SuppressWarnings("unchecked")
    void coversUpdateOpenedUnsubscribeAndSendDueLifecycle() throws Exception {
        dev.swirlit.indezy.repository.SavedOfferSearchRepository repo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.SavedOfferSearchRepository.class);
        SavedOfferSearchService savedSvc = org.mockito.Mockito.mock(SavedOfferSearchService.class);
        OfferSearchService offerSvc = org.mockito.Mockito.mock(OfferSearchService.class);
        dev.swirlit.indezy.mail.SavedSearchEmailComposer composer =
            org.mockito.Mockito.mock(dev.swirlit.indezy.mail.SavedSearchEmailComposer.class);
        dev.swirlit.indezy.mail.ResendMailer mailer = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.ResendMailer.class);
        org.springframework.transaction.support.TransactionTemplate tx =
            org.mockito.Mockito.mock(org.springframework.transaction.support.TransactionTemplate.class);
        dev.swirlit.indezy.repository.UserRepository userRepo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        EmailUnsubscribeService unsubSvc = org.mockito.Mockito.mock(EmailUnsubscribeService.class);
        java.time.Clock clock = java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC);

        SavedSearchEmailService svc = new SavedSearchEmailService(repo, savedSvc, offerSvc, composer, mailer, tx, clock);
        svc.setUsers(userRepo);
        svc.setUnsubscribeAllService(unsubSvc);

        org.mockito.Mockito.when(tx.execute(org.mockito.ArgumentMatchers.any()))
            .thenAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<Object>) call.getArgument(0)).doInTransaction(null));
        org.mockito.Mockito.doAnswer(call -> {
            ((java.util.function.Consumer<org.springframework.transaction.TransactionStatus>) call.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(org.mockito.ArgumentMatchers.any());

        dev.swirlit.indezy.model.Freelance fl = new dev.swirlit.indezy.model.Freelance();
        fl.setId(1L);
        fl.setEmail("dev@indezy.test");
        SavedOfferSearch s = search(SavedSearchEmails.OFF, null, null);
        s.setId(10L);
        s.setName("Java");
        s.setFreelance(fl);
        org.mockito.Mockito.when(repo.findByIdAndFreelanceId(10L, 1L)).thenReturn(java.util.Optional.of(s));

        // Update OFF -> INSTANT -> DAILY -> OFF
        svc.update(1L, 10L, new dev.swirlit.indezy.dto.SavedSearchEmailsRequest(SavedSearchEmails.INSTANT, null, null, null));
        assertThat(s.getEmailToken()).isNotBlank();
        assertThat(s.getEmailedUntil()).isEqualTo(NOW);
        svc.update(1L, 10L, new dev.swirlit.indezy.dto.SavedSearchEmailsRequest(SavedSearchEmails.DAILY, 9,
            dev.swirlit.indezy.model.enums.DocumentLanguage.EN, null));
        svc.update(1L, 10L, new dev.swirlit.indezy.dto.SavedSearchEmailsRequest(SavedSearchEmails.OFF, null, null, null));
        assertThat(s.getEmailFrequency()).isEqualTo(SavedSearchEmails.OFF);

        s.setUnopenedSince(NOW.minus(Duration.ofDays(5)));
        svc.opened(1L, 10L);
        assertThat(s.getUnopenedSince()).isNull();

        // describe / unsubscribe / unsubscribeAll + invalid tokens
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.describe(null))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.describe(" "))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.describe("x".repeat(65)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        org.mockito.Mockito.when(repo.findByEmailToken("tok")).thenReturn(java.util.Optional.of(s));
        assertThat(svc.describe("tok").searchName()).isEqualTo("Java");
        assertThat(svc.unsubscribe("tok").frequency()).isEqualTo(SavedSearchEmails.OFF);
        svc.unsubscribeAll("tok");
        org.mockito.Mockito.verify(unsubSvc).unsubscribeAllByEmail("dev@indezy.test");

        // sendDue: unconfigured returns 0
        assertThat(svc.sendDue()).isZero();
        org.mockito.Mockito.when(mailer.configured()).thenReturn(true);

        // Inactive user skipped, 60-day unopened stopped, empty found skipped, digest sent, MailException gives back, race caught
        SavedOfferSearch sStopped = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sStopped.setId(11L);
        sStopped.setName("Old");
        sStopped.setFreelance(fl);
        sStopped.setUnopenedSince(NOW.minus(Duration.ofDays(61)));
        SavedOfferSearch sActive = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sActive.setId(12L);
        sActive.setName("Fresh");
        sActive.setFilters("{}");
        sActive.setFreelance(fl);
        SavedOfferSearch sFail = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sFail.setId(13L);
        sFail.setName("Fail");
        sFail.setFilters("{}");
        sFail.setFreelance(fl);

        dev.swirlit.indezy.model.User verified = new dev.swirlit.indezy.model.User();
        verified.setEmail("dev@indezy.test");
        verified.setEmailVerified(true);
        org.mockito.Mockito.when(userRepo.findByEmail("dev@indezy.test")).thenReturn(java.util.Optional.of(verified));
        org.mockito.Mockito.when(repo.findIdsByEmailFrequencyIn(org.mockito.ArgumentMatchers.any()))
            .thenReturn(java.util.List.of(10L, 11L, 12L, 13L, 14L));
        org.mockito.Mockito.when(repo.findById(10L)).thenReturn(java.util.Optional.of(s));
        org.mockito.Mockito.when(repo.findById(11L)).thenReturn(java.util.Optional.of(sStopped));
        org.mockito.Mockito.when(repo.findById(12L)).thenReturn(java.util.Optional.of(sActive));
        org.mockito.Mockito.when(repo.findById(13L)).thenReturn(java.util.Optional.of(sFail));
        org.mockito.Mockito.when(repo.findById(14L)).thenThrow(new org.springframework.dao.OptimisticLockingFailureException("raced"));

        dev.swirlit.indezy.mail.Email stopMail = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.Email.class);
        dev.swirlit.indezy.mail.Email okMail = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.Email.class);
        dev.swirlit.indezy.mail.Email failMail = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.Email.class);
        org.mockito.Mockito.when(composer.stopped(org.mockito.ArgumentMatchers.eq(11L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(stopMail);
        org.mockito.Mockito.when(offerSvc.foundBetween(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt()))
            .thenReturn(new dev.swirlit.indezy.dto.OfferPageDto(java.util.List.of(), 0, 20, 1L, 1, false, false));
        org.mockito.Mockito.when(composer.digest(org.mockito.ArgumentMatchers.any())).thenReturn(okMail, failMail);
        org.mockito.Mockito.doThrow(new dev.swirlit.indezy.mail.MailException("smtp")).when(mailer).send(failMail);

        assertThat(svc.sendDue()).isEqualTo(2);
        assertThat(sStopped.getEmailFrequency()).isEqualTo(SavedSearchEmails.OFF);
        assertThat(sFail.getEmailedUntil()).isEqualTo(NOW.minus(Duration.ofHours(2)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void coversRemainingClaimGuardsEmptyOffersInactiveUsersAndUnsubscribeAllFallbacks() throws Exception {
        dev.swirlit.indezy.repository.SavedOfferSearchRepository repo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.SavedOfferSearchRepository.class);
        SavedOfferSearchService savedSvc = org.mockito.Mockito.mock(SavedOfferSearchService.class);
        OfferSearchService offerSvc = org.mockito.Mockito.mock(OfferSearchService.class);
        dev.swirlit.indezy.mail.SavedSearchEmailComposer composer =
            org.mockito.Mockito.mock(dev.swirlit.indezy.mail.SavedSearchEmailComposer.class);
        dev.swirlit.indezy.mail.ResendMailer mailer = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.ResendMailer.class);
        org.springframework.transaction.support.TransactionTemplate tx =
            org.mockito.Mockito.mock(org.springframework.transaction.support.TransactionTemplate.class);
        dev.swirlit.indezy.repository.UserRepository userRepo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        java.time.Clock clock = java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC);

        SavedSearchEmailService svc = new SavedSearchEmailService(repo, savedSvc, offerSvc, composer, mailer, tx, clock);
        org.mockito.Mockito.when(tx.execute(org.mockito.ArgumentMatchers.any()))
            .thenAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<Object>) call.getArgument(0)).doInTransaction(null));
        org.mockito.Mockito.doAnswer(call -> {
            ((java.util.function.Consumer<org.springframework.transaction.TransactionStatus>) call.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(org.mockito.ArgumentMatchers.any());

        // unsubscribeAll when service == null, then when service != null & freelance == null
        SavedOfferSearch noFreelance = search(SavedSearchEmails.INSTANT, 8, null);
        noFreelance.setName("Orphan");
        org.mockito.Mockito.when(repo.findByEmailToken("orphan")).thenReturn(java.util.Optional.of(noFreelance));
        assertThat(svc.unsubscribeAll("orphan").frequency()).isEqualTo(SavedSearchEmails.OFF);
        EmailUnsubscribeService unsubSvc = org.mockito.Mockito.mock(EmailUnsubscribeService.class);
        svc.setUnsubscribeAllService(unsubSvc);
        assertThat(svc.unsubscribeAll("orphan").frequency()).isEqualTo(SavedSearchEmails.OFF);

        // sendDue with: missing id (20), not due (21), inactive user (22), unverified user (23), zero offers (24),
        // unopenedSince < 60d (25), stopped email failing MailException with previousUntil == null (26)
        org.mockito.Mockito.when(mailer.configured()).thenReturn(true);
        dev.swirlit.indezy.model.Freelance f22 = new dev.swirlit.indezy.model.Freelance();
        f22.setId(22L);
        f22.setEmail("disabled@indezy.test");
        dev.swirlit.indezy.model.Freelance f23 = new dev.swirlit.indezy.model.Freelance();
        f23.setId(23L);
        f23.setEmail("unverified@indezy.test");
        dev.swirlit.indezy.model.Freelance fOk = new dev.swirlit.indezy.model.Freelance();
        fOk.setId(24L);
        fOk.setEmail("ok@indezy.test");

        SavedOfferSearch notDue = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofMinutes(5)));
        SavedOfferSearch sDisabled = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sDisabled.setFreelance(f22);
        SavedOfferSearch sUnverified = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sUnverified.setFreelance(f23);
        SavedOfferSearch sZero = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sZero.setId(24L);
        sZero.setFilters("{}");
        sZero.setFreelance(fOk);
        SavedOfferSearch sUnopenedYoung = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sUnopenedYoung.setId(25L);
        sUnopenedYoung.setFilters("{}");
        sUnopenedYoung.setUnopenedSince(NOW.minus(Duration.ofDays(10)));
        sUnopenedYoung.setFreelance(fOk);
        SavedOfferSearch sStopFail = search(SavedSearchEmails.INSTANT, 8, NOW.minus(Duration.ofHours(2)));
        sStopFail.setId(26L);
        sStopFail.setUnopenedSince(NOW.minus(Duration.ofDays(65)));
        sStopFail.setFreelance(fOk);

        dev.swirlit.indezy.model.User disabledUser = new dev.swirlit.indezy.model.User();
        disabledUser.setDisabledAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        disabledUser.setEmailVerified(true);
        dev.swirlit.indezy.model.User unverifiedUser = new dev.swirlit.indezy.model.User();
        unverifiedUser.setEmailVerified(false);
        svc.setUsers(userRepo);
        org.mockito.Mockito.when(userRepo.findByEmail("disabled@indezy.test")).thenReturn(java.util.Optional.of(disabledUser));
        org.mockito.Mockito.when(userRepo.findByEmail("unverified@indezy.test")).thenReturn(java.util.Optional.of(unverifiedUser));
        org.mockito.Mockito.when(userRepo.findByEmail("ok@indezy.test")).thenReturn(java.util.Optional.empty());

        org.mockito.Mockito.when(repo.findIdsByEmailFrequencyIn(org.mockito.ArgumentMatchers.any()))
            .thenReturn(java.util.List.of(20L, 21L, 22L, 23L, 24L, 25L, 26L));
        org.mockito.Mockito.when(repo.findById(20L)).thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(repo.findById(21L)).thenReturn(java.util.Optional.of(notDue));
        org.mockito.Mockito.when(repo.findById(22L)).thenReturn(java.util.Optional.of(sDisabled));
        org.mockito.Mockito.when(repo.findById(23L)).thenReturn(java.util.Optional.of(sUnverified));
        org.mockito.Mockito.when(repo.findById(24L)).thenReturn(java.util.Optional.of(sZero));
        org.mockito.Mockito.when(repo.findById(25L)).thenReturn(java.util.Optional.of(sUnopenedYoung));
        org.mockito.Mockito.when(repo.findById(26L)).thenReturn(java.util.Optional.of(sStopFail));

        org.mockito.Mockito.when(offerSvc.foundBetween(org.mockito.ArgumentMatchers.eq(24L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt()))
            .thenReturn(new dev.swirlit.indezy.dto.OfferPageDto(java.util.List.of(), 0, 20, 0L, 0, false, false),
                new dev.swirlit.indezy.dto.OfferPageDto(java.util.List.of(), 0, 20, 1L, 1, false, false));
        dev.swirlit.indezy.mail.Email youngMail = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.Email.class);
        dev.swirlit.indezy.mail.Email stopFailMail = org.mockito.Mockito.mock(dev.swirlit.indezy.mail.Email.class);
        org.mockito.Mockito.when(composer.digest(org.mockito.ArgumentMatchers.any())).thenReturn(youngMail);
        org.mockito.Mockito.when(composer.stopped(org.mockito.ArgumentMatchers.eq(26L), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any())).thenReturn(stopFailMail);
        org.mockito.Mockito.doThrow(new dev.swirlit.indezy.mail.MailException("down")).when(mailer).send(stopFailMail);

        assertThat(svc.sendDue()).isEqualTo(1);
        assertThat(sUnopenedYoung.getUnopenedSince()).isEqualTo(NOW.minus(Duration.ofDays(10)));
    }
}
