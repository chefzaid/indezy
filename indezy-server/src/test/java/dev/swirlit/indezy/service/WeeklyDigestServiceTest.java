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
}
