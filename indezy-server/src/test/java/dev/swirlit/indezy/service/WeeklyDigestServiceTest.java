package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.WeeklyDigestComposer;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WeeklyDigestServiceTest {

    @Test
    void isDueFromMondayEightOClockParisTimeForTheWholeWeek() {
        // Monday 26 October 2026, Paris in winter time (UTC+1).
        assertThat(WeeklyDigestService.dueWeek(Instant.parse("2026-10-26T06:59:00Z"))).isNull();
        assertThat(WeeklyDigestService.dueWeek(Instant.parse("2026-10-26T07:00:00Z"))).isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(WeeklyDigestService.dueWeek(Instant.parse("2026-11-01T22:59:00Z"))).isEqualTo(LocalDate.of(2026, 10, 26));
        // Sunday 23:30 UTC is already Monday in Paris, before eight.
        assertThat(WeeklyDigestService.dueWeek(Instant.parse("2026-11-01T23:30:00Z"))).isNull();
        // Summer time (UTC+2).
        assertThat(WeeklyDigestService.dueWeek(Instant.parse("2026-06-01T06:00:00Z"))).isEqualTo(LocalDate.of(2026, 6, 1));
    }

    @Test
    void givesATokenOnceWhenTheDigestIsTurnedOn() {
        User user = new User();
        WeeklyDigestService.prepare(user);
        assertThat(user.getWeeklyDigestToken()).isNull();

        user.setWeeklyReports(true);
        WeeklyDigestService.prepare(user);
        String token = user.getWeeklyDigestToken();
        assertThat(token).hasSize(43);
        WeeklyDigestService.prepare(user);
        assertThat(user.getWeeklyDigestToken()).isEqualTo(token);
    }

    @Test
    void sendsTheWeeksDigestsFromMondayEightOClockEachAccountOnItsOwn() throws InterruptedException {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DashboardStatsService dashboard = mock(DashboardStatsService.class);
        OfferSearchService offers = mock(OfferSearchService.class);
        WeeklyDigestComposer composer = mock(WeeklyDigestComposer.class);
        NetworkDigestService network = mock(NetworkDigestService.class);
        FeatureFlagService flags = mock(FeatureFlagService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        LocalDate monday = LocalDate.of(2026, 10, 26);
        // Monday 26 October 2026 at 9:00 in Paris.
        WeeklyDigestService digests = new WeeklyDigestService(users, freelances, dashboard, offers, composer, mock(NetworkTagService.class),
            network, flags, mailer, new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.fixed(Instant.parse("2026-10-26T08:00:00Z"), ZoneOffset.UTC));
        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(false);
        // Alice is claimed by another replica, Bob has no workspace, Carol has one and no skills, Dan fails.
        when(users.findIdsDueForWeeklyDigest(monday)).thenReturn(List.of(1L, 2L, 3L, 4L));
        when(users.findById(1L)).thenThrow(new OptimisticLockingFailureException("claimed elsewhere"));
        when(users.findById(2L)).thenReturn(Optional.of(subscriber(2, "bob@example.com")));
        User carol = subscriber(3, "carol@example.com");
        when(users.findById(3L)).thenReturn(Optional.of(carol));
        when(users.findById(4L)).thenThrow(new IllegalStateException("database away"));
        Freelance workspace = new Freelance();
        workspace.setId(30L);
        when(freelances.findByEmail("carol@example.com")).thenReturn(Optional.of(workspace));
        DashboardStatsDto stats = new DashboardStatsDto();
        stats.setProjectsByStatus(Map.of("INTERVIEW", 2L));
        when(dashboard.getDashboardStats(30L, null)).thenReturn(stats);
        OfferMatch.Profile profile = mock(OfferMatch.Profile.class);
        when(profile.skills()).thenReturn(List.of());
        when(offers.profile(30L)).thenReturn(profile);
        Email email = new Email("carol@example.com", "Votre semaine", "<p>2</p>", "2", Map.of(), "weekly-digest-3", null, null, List.of());
        when(composer.compose(any())).thenReturn(email);

        assertThat(digests.sendDue()).isEqualTo(1);
        verify(mailer).send(email);
        assertThat(carol.getWeeklyDigestSentOn()).isEqualTo(monday);
        assertThat(carol.getWeeklyDigestToken()).isNotNull();
        // Without skills, no offer is searched for; without the network, no network week is read.
        verify(offers, never()).foundBetween(any(), any(), any(), any(), anyInt());
        verify(network, never()).week(any(), any(), any(), anyInt());

        // Earlier that Monday, nothing is due yet.
        WeeklyDigestService early = new WeeklyDigestService(users, freelances, dashboard, offers, composer, mock(NetworkTagService.class),
            network, flags, mailer, new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.fixed(Instant.parse("2026-10-26T06:30:00Z"), ZoneOffset.UTC));
        assertThat(early.sendDue()).isZero();
        verify(users, times(1)).findIdsDueForWeeklyDigest(any());
    }

    private static User subscriber(long id, String email) {
        User user = new User();
        user.setId(id);
        user.setEmail(email);
        user.setFirstName("Carol");
        user.setWeeklyReports(true);
        return user;
    }

    @Test
    void coversDescribeUnsubscribeUnsubscribeAllSendTestAndClaimEdgeBranches() throws Exception {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DashboardStatsService dashboard = mock(DashboardStatsService.class);
        OfferSearchService offers = mock(OfferSearchService.class);
        WeeklyDigestComposer composer = mock(WeeklyDigestComposer.class);
        NetworkTagService tags = mock(NetworkTagService.class);
        NetworkDigestService network = mock(NetworkDigestService.class);
        FeatureFlagService flags = mock(FeatureFlagService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        LocalDate monday = LocalDate.of(2026, 10, 26);
        WeeklyDigestService digests = new WeeklyDigestService(users, freelances, dashboard, offers, composer, tags,
            network, flags, mailer, new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.fixed(Instant.parse("2026-10-26T08:00:00Z"), ZoneOffset.UTC));

        // Invalid tokens
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.describe(null))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.describe("   "))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.describe("x".repeat(65)))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        when(users.findByWeeklyDigestToken("missing")).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.describe("missing"))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // describe / unsubscribe / unsubscribeAll in EN & FR, with and without unsubscribeAllService
        User en = subscriber(10L, "en@example.com");
        en.setLanguagePreference("en");
        en.setWeeklyDigestToken("tok-en");
        User fr = subscriber(11L, "fr@example.com");
        fr.setLanguagePreference("fr");
        fr.setWeeklyDigestToken("tok-fr");
        when(users.findByWeeklyDigestToken("tok-en")).thenReturn(Optional.of(en));
        when(users.findByWeeklyDigestToken("tok-fr")).thenReturn(Optional.of(fr));

        assertThat(digests.describe(" tok-en "))
            .isEqualTo(new WeeklyDigestService.UnsubscribeStatus(true, dev.swirlit.indezy.model.enums.DocumentLanguage.EN));
        assertThat(digests.describe("tok-fr"))
            .isEqualTo(new WeeklyDigestService.UnsubscribeStatus(true, dev.swirlit.indezy.model.enums.DocumentLanguage.FR));
        assertThat(digests.unsubscribe("tok-en").language()).isEqualTo(dev.swirlit.indezy.model.enums.DocumentLanguage.EN);
        assertThat(en.getWeeklyReports()).isFalse();
        assertThat(digests.unsubscribe("tok-fr").language()).isEqualTo(dev.swirlit.indezy.model.enums.DocumentLanguage.FR);
        assertThat(digests.unsubscribeAll("tok-en").language()).isEqualTo(dev.swirlit.indezy.model.enums.DocumentLanguage.EN);
        EmailUnsubscribeService unsubAll = mock(EmailUnsubscribeService.class);
        digests.setUnsubscribeAllService(unsubAll);
        assertThat(digests.unsubscribeAll("tok-fr").language()).isEqualTo(dev.swirlit.indezy.model.enums.DocumentLanguage.FR);
        verify(unsubAll).unsubscribeAll(11L);

        // sendTest guards: unconfigured mailer, missing user, unverified user, missing workspace
        when(mailer.configured()).thenReturn(false);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.sendTest(10L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        assertThat(digests.send(monday)).isZero();

        when(mailer.configured()).thenReturn(true);
        when(users.findById(99L)).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.sendTest(99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
        User unverified = subscriber(12L, "unv@example.com");
        unverified.setEmailVerified(false);
        when(users.findById(12L)).thenReturn(Optional.of(unverified));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.sendTest(12L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        en.setEmailVerified(true);
        en.setWeeklyDigestToken(null);
        when(users.findById(10L)).thenReturn(Optional.of(en));
        when(freelances.findByEmail("en@example.com")).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.sendTest(10L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }

    @Test
    void coversSendTestSuccessAndMailErrorPlusClaimSkipsAndNetworkSections() throws Exception {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DashboardStatsService dashboard = mock(DashboardStatsService.class);
        OfferSearchService offers = mock(OfferSearchService.class);
        WeeklyDigestComposer composer = mock(WeeklyDigestComposer.class);
        NetworkTagService tags = mock(NetworkTagService.class);
        NetworkDigestService network = mock(NetworkDigestService.class);
        FeatureFlagService flags = mock(FeatureFlagService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        LocalDate monday = LocalDate.of(2026, 10, 26);
        WeeklyDigestService digests = new WeeklyDigestService(users, freelances, dashboard, offers, composer, tags,
            network, flags, mailer, new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.fixed(Instant.parse("2026-10-26T08:00:00Z"), ZoneOffset.UTC));

        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);

        User en = subscriber(10L, "en@example.com");
        en.setLanguagePreference("en");
        en.setEmailVerified(true);
        Freelance fl = new Freelance();
        fl.setId(50L);
        when(users.findById(10L)).thenReturn(Optional.of(en));
        when(freelances.findByEmail("en@example.com")).thenReturn(Optional.of(fl));
        DashboardStatsDto stats = new DashboardStatsDto();
        stats.setProjectsByStatus(Map.of("INTERVIEW", 1L));
        when(dashboard.getDashboardStats(50L, null)).thenReturn(stats);
        OfferMatch.Profile profile = mock(OfferMatch.Profile.class);
        when(profile.skills()).thenReturn(List.of("Java"));
        when(offers.profile(50L)).thenReturn(profile);
        when(offers.foundBetween(any(), any(), any(), any(), anyInt()))
            .thenReturn(new dev.swirlit.indezy.dto.OfferPageDto(List.of(), 0, 5, 0, 0, false, false));
        when(tags.weekTop(any(), any(), anyInt())).thenReturn(List.of());
        when(network.week(any(), any(), any(), anyInt())).thenReturn(dev.swirlit.indezy.dto.NetworkDtos.NetworkWeek.NONE);

        Email testMail = new Email("en@example.com", "Test", "<p/>", "t", Map.of(), "k-test");
        when(composer.composeTest(any(), any())).thenReturn(testMail, (Email) null, testMail);
        digests.sendTest(10L);
        verify(mailer).send(testMail);
        // Null email from composer skips mailer.send; MailException wraps in InvalidStateException
        digests.sendTest(10L);
        org.mockito.Mockito.doThrow(new dev.swirlit.indezy.mail.MailException("500")).when(mailer).send(testMail);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> digests.sendTest(10L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        // Claim skips: null user, opted out, disabled, unverified, already sent this week, empty digest; MailException rolls back sentOn
        User optedOut = subscriber(21L, "o@e.com");
        optedOut.setWeeklyReports(false);
        User disabled = subscriber(22L, "d@e.com");
        disabled.setDisabledAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        User unv = subscriber(23L, "u@e.com");
        unv.setEmailVerified(false);
        User alreadySent = subscriber(24L, "a@e.com");
        alreadySent.setWeeklyDigestSentOn(monday);
        User emptyWeek = subscriber(25L, "e@e.com");
        emptyWeek.setWeeklyDigestSections(java.util.Set.of()); // no OFFERS or NETWORK_TAGS
        Freelance flEmpty = new Freelance();
        flEmpty.setId(51L);

        when(users.findIdsDueForWeeklyDigest(monday)).thenReturn(List.of(20L, 21L, 22L, 23L, 24L, 25L, 10L));
        when(users.findById(20L)).thenReturn(Optional.empty());
        when(users.findById(21L)).thenReturn(Optional.of(optedOut));
        when(users.findById(22L)).thenReturn(Optional.of(disabled));
        when(users.findById(23L)).thenReturn(Optional.of(unv));
        when(users.findById(24L)).thenReturn(Optional.of(alreadySent));
        when(users.findById(25L)).thenReturn(Optional.of(emptyWeek));
        when(freelances.findByEmail("e@e.com")).thenReturn(Optional.of(flEmpty));
        when(dashboard.getDashboardStats(51L, null)).thenReturn(new DashboardStatsDto());
        when(composer.compose(any())).thenReturn(testMail);

        // user 10L fails mailer.send -> rolls back weeklyDigestSentOn to previous (null)
        assertThat(digests.send(monday)).isZero();
        assertThat(en.getWeeklyDigestSentOn()).isNull();
    }

    @Test
    void coversFrenchLanguageAndOffersExcludedInSendTestAndClaim() throws Exception {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DashboardStatsService dashboard = mock(DashboardStatsService.class);
        OfferSearchService offers = mock(OfferSearchService.class);
        WeeklyDigestComposer composer = mock(WeeklyDigestComposer.class);
        NetworkTagService tags = mock(NetworkTagService.class);
        NetworkDigestService network = mock(NetworkDigestService.class);
        FeatureFlagService flags = mock(FeatureFlagService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        LocalDate monday = LocalDate.of(2026, 10, 26);
        WeeklyDigestService digests = new WeeklyDigestService(users, freelances, dashboard, offers, composer, tags,
            network, flags, mailer, new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.fixed(Instant.parse("2026-10-26T08:00:00Z"), ZoneOffset.UTC));

        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(false);

        User fr = subscriber(30L, "fr@example.com");
        fr.setLanguagePreference("fr");
        fr.setEmailVerified(true);
        fr.setWeeklyDigestSections(java.util.Set.of(dev.swirlit.indezy.model.enums.DigestSection.PIPELINE));
        Freelance fl = new Freelance();
        fl.setId(60L);
        when(users.findById(30L)).thenReturn(Optional.of(fr));
        when(users.findIdsDueForWeeklyDigest(monday)).thenReturn(List.of(30L));
        when(freelances.findByEmail("fr@example.com")).thenReturn(Optional.of(fl));
        DashboardStatsDto stats = new DashboardStatsDto();
        stats.setProjectsByStatus(Map.of("INTERVIEW", 1L));
        when(dashboard.getDashboardStats(60L, null)).thenReturn(stats);
        Email frMail = new Email("fr@example.com", "Votre semaine", "<p/>", "t", Map.of(), "k-fr");
        when(composer.composeTest(any(), any())).thenReturn(frMail);
        when(composer.compose(any())).thenReturn(frMail);

        digests.sendTest(30L);
        assertThat(digests.send(monday)).isEqualTo(1);
        verify(mailer, times(2)).send(frMail);
        verify(offers, never()).profile(any());
    }
}
