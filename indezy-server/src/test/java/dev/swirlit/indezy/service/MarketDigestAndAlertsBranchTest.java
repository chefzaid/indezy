package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.MarketReportDto;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.OfferPageDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.WeeklyDigestComposer;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DigestSection;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.Seniority;
import dev.swirlit.indezy.repository.OfferMatch;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MarketDigestAndAlertsBranchTest {

    @Test
    @SuppressWarnings("unchecked")
    void marketReportCoversQuarterValidationMidpointsDeduplicationAndThresholds() {
        EntityManager em = mock(EntityManager.class);
        TypedQuery<Object[]> query = mock(TypedQuery.class);
        when(em.createQuery(anyString(), eq(Object[].class))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);

        List<Object[]> rows = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            rows.add(new Object[] {(long) i, null, "Java", "11", Seniority.SENIOR, 600 + i * 10, 700 + i * 10});
        }
        rows.add(new Object[] {100L, 50L, "Java", "11", Seniority.SENIOR, 650, null});
        rows.add(new Object[] {101L, 50L, "Java", "11", Seniority.SENIOR, null, 700});
        rows.add(new Object[] {102L, null, "   ", "84", null, 0, 0});
        rows.add(new Object[] {103L, null, null, null, null, null, 600});
        when(query.getResultList()).thenReturn(rows, rows);

        Clock clock = Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC);
        MarketReportService service = new MarketReportService(em, clock);

        MarketReportDto dto = service.report("   ");
        assertThat(dto.quarter()).isEqualTo("2026-Q3");
        assertThat(dto.skills()).hasSize(1);
        assertThat(dto.regions()).hasSize(1);

        assertThatThrownBy(() -> service.report("2020-Q1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MarketReportService.start("bad")).isInstanceOf(IllegalArgumentException.class);
        assertThat(MarketReportService.midpointRate(null, null)).isNull();
        assertThat(MarketReportService.midpointRate(600, null)).isEqualTo(600);
        assertThat(MarketReportService.midpointRate(null, 700)).isEqualTo(700);
        assertThat(MarketReportService.midpointRate(600, 700)).isEqualTo(650);
    }

    @Test
    void networkMissionAlertsCoversPrivateAuthorPrivateCommunityAndRemoteMatching() {
        NetworkService network = mock(NetworkService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkNotificationService notices = mock(NetworkNotificationService.class);
        NetworkFollowRepository follows = mock(NetworkFollowRepository.class);
        NetworkCommunityRepository communities = mock(NetworkCommunityRepository.class);
        NetworkCommunityMemberRepository communityMembers = mock(NetworkCommunityMemberRepository.class);

        NetworkMissionAlerts alerts = new NetworkMissionAlerts(network, members, notices);
        alerts.setPrivacyDependencies(follows, communities, communityMembers);

        NetworkPost emptyPost = new NetworkPost();
        emptyPost.setId(1L);
        emptyPost.setAuthorId(1L);
        emptyPost.setDetails(new NetworkPostDetails());
        alerts.published(emptyPost);

        NetworkPostDetails details = new NetworkPostDetails();
        details.setStack("Java");
        details.setCity("Paris");
        details.setRemoteDays(2);
        NetworkPost post = new NetworkPost();
        post.setId(2L);
        post.setAuthorId(1L);
        post.setCommunityId(10L);
        post.setDetails(details);

        NetworkMember author = new NetworkMember();
        author.setUserId(1L);
        author.setPrivateCard(true);
        NetworkMember follower = new NetworkMember();
        follower.setUserId(2L);
        NetworkMember outsider = new NetworkMember();
        outsider.setUserId(3L);
        NetworkCommunity community = new NetworkCommunity();
        community.setPrivateCommunity(true);
        NetworkCommunityMember cm = new NetworkCommunityMember();
        cm.setUserId(2L);
        cm.setPending(false);
        NetworkCommunityMember pendingCm = new NetworkCommunityMember();
        pendingCm.setUserId(3L);
        pendingCm.setPending(true);

        when(members.findByUserId(1L)).thenReturn(Optional.of(author));
        when(communities.findById(10L)).thenReturn(Optional.of(community));
        when(communityMembers.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(10L)).thenReturn(List.of(cm, pendingCm));
        when(follows.followers(1L)).thenReturn(List.of(author, follower, outsider));

        NetworkDtos.MemberCard matchCard = new NetworkDtos.MemberCard("bob", "Bob", "Dev", null, "Architect",
            List.of("Java"), "Paris", true, null, null, List.of(), false);
        when(network.liveCards(List.of(follower))).thenReturn(Map.of(2L, matchCard));

        alerts.published(post);
        verify(notices).notifyMany(List.of(2L), 1L, NetworkNotificationType.MISSION_MATCH, 2L, null);

        author.setPrivateCard(false);
        when(communityMembers.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(10L)).thenReturn(List.of(pendingCm));
        alerts.published(post);

        when(communityMembers.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(10L)).thenReturn(List.of(cm));
        when(members.findByUserIdInAndActiveTrue(Set.of(2L))).thenReturn(List.of(follower));
        alerts.published(post);

        assertThat(NetworkMissionAlerts.matches(null, matchCard)).isFalse();
        NetworkDtos.PostDetails remoteDetails = new NetworkDtos.PostDetails(null, null, null, "Lyon", 5, null, null,
            List.of("Java"));
        assertThat(NetworkMissionAlerts.matches(remoteDetails, matchCard)).isTrue();
        // Cover null details, empty stack, non-remote card with null/non-matching/matching city, missing live card, and null privacy repos
        NetworkPost nullDetailsPost = new NetworkPost();
        nullDetailsPost.setId(3L);
        nullDetailsPost.setAuthorId(1L);
        alerts.published(nullDetailsPost);
        assertThat(NetworkMissionAlerts.matches(new NetworkDtos.PostDetails(null, null, null, "Paris", 2, null, null, List.of()), matchCard)).isFalse();

        NetworkDtos.MemberCard nonRemoteNullCity = new NetworkDtos.MemberCard("c", "C", "D", null, "Dev", List.of("Java"), null, false, null, null, List.of(), false);
        NetworkDtos.MemberCard nonRemoteParis = new NetworkDtos.MemberCard("d", "D", "D", null, "Dev", List.of("Java"), "Paris 75", false, null, null, List.of(), false);
        NetworkDtos.MemberCard nonRemoteLyon = new NetworkDtos.MemberCard("e", "E", "D", null, "Dev", List.of("Java"), "Lyon", false, null, null, List.of(), false);
        NetworkDtos.PostDetails parisDetails = new NetworkDtos.PostDetails(null, null, null, "Paris", 2, null, null, List.of("Java"));
        NetworkDtos.PostDetails noCityDetails = new NetworkDtos.PostDetails(null, null, null, null, 2, null, null, List.of("Java"));
        NetworkDtos.PostDetails blankCityDetails = new NetworkDtos.PostDetails(null, null, null, "   ", 2, null, null, List.of("Java"));
        assertThat(NetworkMissionAlerts.matches(parisDetails, nonRemoteNullCity)).isFalse();
        assertThat(NetworkMissionAlerts.matches(parisDetails, nonRemoteParis)).isTrue();
        assertThat(NetworkMissionAlerts.matches(parisDetails, nonRemoteLyon)).isFalse();
        assertThat(NetworkMissionAlerts.matches(noCityDetails, nonRemoteNullCity)).isTrue();
        assertThat(NetworkMissionAlerts.matches(blankCityDetails, nonRemoteNullCity)).isTrue();
    }

    @Test
    void networkMissionAlertsCoversPublicCommunityAndMissingPrivacyRepositories() {
        NetworkService network = mock(NetworkService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkNotificationService notices = mock(NetworkNotificationService.class);
        NetworkCommunityRepository communities = mock(NetworkCommunityRepository.class);
        NetworkMember author = new NetworkMember();
        author.setUserId(1L);
        author.setPrivateCard(true);
        NetworkMember follower = new NetworkMember();
        follower.setUserId(2L);
        when(members.findByUserId(1L)).thenReturn(Optional.of(author));

        // Full-remote post without privacy dependencies + missing live card in map + private author & community with null privacy repos
        NetworkMissionAlerts bareAlerts = new NetworkMissionAlerts(network, members, notices);
        NetworkPostDetails fullRemote = new NetworkPostDetails();
        fullRemote.setStack("Java");
        fullRemote.setCity("Lyon");
        fullRemote.setRemoteDays(5);
        NetworkPost publicPost = new NetworkPost();
        publicPost.setId(4L);
        publicPost.setAuthorId(1L);
        publicPost.setCommunityId(10L);
        publicPost.setDetails(fullRemote);
        when(members.findByActiveTrue()).thenReturn(List.of(follower));
        when(network.liveCards(List.of(follower))).thenReturn(Map.of());
        bareAlerts.published(publicPost);

        // Public community (isPrivate == false) and private community with null communityMembers repo
        NetworkCommunity pubComm = new NetworkCommunity();
        pubComm.setPrivateCommunity(false);
        NetworkCommunity privComm = new NetworkCommunity();
        privComm.setPrivateCommunity(true);
        when(communities.findById(20L)).thenReturn(Optional.of(pubComm));
        when(communities.findById(10L)).thenReturn(Optional.of(privComm));
        NetworkMissionAlerts noCmAlerts = new NetworkMissionAlerts(network, members, notices);
        noCmAlerts.setPrivacyDependencies(null, communities, null);
        publicPost.setCommunityId(20L);
        noCmAlerts.published(publicPost);
        publicPost.setCommunityId(10L);
        noCmAlerts.published(publicPost);
    }

    @Test
    @SuppressWarnings("unchecked")
    void weeklyDigestCoversDescribeUnsubscribeSendTestAndErrorPaths() throws Exception {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        DashboardStatsService dashboard = mock(DashboardStatsService.class);
        OfferSearchService offers = mock(OfferSearchService.class);
        WeeklyDigestComposer composer = mock(WeeklyDigestComposer.class);
        NetworkTagService tags = mock(NetworkTagService.class);
        NetworkDigestService networkDigest = mock(NetworkDigestService.class);
        FeatureFlagService flags = mock(FeatureFlagService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        Clock clock = Clock.fixed(Instant.parse("2026-10-12T09:00:00Z"), ZoneOffset.UTC);

        WeeklyDigestService service = new WeeklyDigestService(users, freelances, dashboard, offers, composer, tags,
            networkDigest, flags, mailer, tx, clock);
        EmailUnsubscribeService unsubAll = mock(EmailUnsubscribeService.class);

        User enUser = new User();
        enUser.setId(1L);
        enUser.setEmail("z@ex.com");
        enUser.setFirstName("Zaid");
        enUser.setLanguagePreference("en");
        enUser.setWeeklyReports(true);
        enUser.setEmailVerified(true);
        enUser.setWeeklyDigestToken("tok-1");
        enUser.setWeeklyDigestSections(Set.of(DigestSection.OFFERS, DigestSection.NETWORK_TAGS));
        when(users.findByWeeklyDigestToken("tok-1")).thenReturn(Optional.of(enUser));
        assertThat(service.describe("tok-1").language()).isEqualTo(DocumentLanguage.EN);
        assertThat(service.unsubscribe("tok-1").subscribed()).isFalse();
        assertThat(service.unsubscribeAll("tok-1").subscribed()).isFalse();
        service.setUnsubscribeAllService(unsubAll);
        assertThat(service.unsubscribeAll("tok-1").subscribed()).isFalse();
        verify(unsubAll).unsubscribeAll(1L);
        assertThatThrownBy(() -> service.describe(" ")).isInstanceOf(ResourceNotFoundException.class);

        when(mailer.configured()).thenReturn(false);
        assertThatThrownBy(() -> service.sendTest(1L)).isInstanceOf(InvalidStateException.class);

        when(mailer.configured()).thenReturn(true);
        enUser.setEmailVerified(false);
        when(users.findById(1L)).thenReturn(Optional.of(enUser));
        assertThatThrownBy(() -> service.sendTest(1L)).isInstanceOf(InvalidStateException.class);

        enUser.setEmailVerified(true);
        enUser.setWeeklyDigestToken(null);
        Freelance f = new Freelance();
        f.setId(10L);
        f.setEmail("z@ex.com");
        when(freelances.findByEmail("z@ex.com")).thenReturn(Optional.of(f));
        when(offers.profile(10L)).thenReturn(OfferMatch.Profile.NONE);
        when(dashboard.getDashboardStats(10L, null)).thenReturn(new DashboardStatsDto());
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(tags.weekTop(any(), any(), anyInt())).thenReturn(List.of());
        when(networkDigest.week(any(), any(), any(), anyInt())).thenReturn(NetworkDtos.NetworkWeek.NONE);
        Email mail = new Email("z@ex.com", "Digest", "text", "<p>hi</p>", Map.of(), "k1");
        when(composer.composeTest(any(), anyString())).thenReturn(mail);

        service.sendTest(1L);
        verify(mailer).send(mail);

        doThrow(new MailException("smtp down")).when(mailer).send(mail);
        assertThatThrownBy(() -> service.sendTest(1L)).isInstanceOf(InvalidStateException.class);
        assertThat(new OfferPageDto(List.of(), 0, 0, 0, 0, false, false).content()).isEmpty();
    }
}
