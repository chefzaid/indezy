package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ActivityReportDto;
import dev.swirlit.indezy.dto.ActivityReportLinkDto;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.ActivityReportEmailComposer;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.NetworkMessageEmailComposer;
import dev.swirlit.indezy.mail.NetworkNoticeEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.mail.SavedSearchEmailComposer;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkNotification;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.SavedSearchEmails;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailServicesBranchTest {

    @SuppressWarnings("unchecked")
    private static TransactionTemplate immediateTx() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        return tx;
    }

    @Test
    void networkMessageEmailCoversDescribeUnsubscribeAndSendBranches() throws Exception {
        NetworkService network = mock(NetworkService.class);
        NetworkConversations shared = mock(NetworkConversations.class);
        NetworkConversationMemberRepository participants = mock(NetworkConversationMemberRepository.class);
        NetworkConversationRepository conversations = mock(NetworkConversationRepository.class);
        NetworkMessageRepository messages = mock(NetworkMessageRepository.class);
        UserRepository users = mock(UserRepository.class);
        NetworkMessageEmailComposer composer = mock(NetworkMessageEmailComposer.class);
        FeatureFlagService flags = mock(FeatureFlagService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T12:00:00Z"), ZoneOffset.UTC);

        NetworkMessageEmailService service = new NetworkMessageEmailService(network, shared, participants, conversations,
            messages, users, composer, flags, mailer, immediateTx(), clock);

        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setFirstName("Zaid");
        user.setLanguagePreference("en");
        user.setEmailVerified(true);
        user.setMessageEmailToken("tok1");
        when(users.findByMessageEmailToken("tok1")).thenReturn(Optional.of(user));
        assertThat(service.describe("tok1").language()).isEqualTo(DocumentLanguage.EN);
        assertThat(service.unsubscribe("tok1").subscribed()).isFalse();
        assertThat(service.unsubscribeAll("tok1").subscribed()).isFalse();
        EmailUnsubscribeService unsubAll = mock(EmailUnsubscribeService.class);
        service.setUnsubscribeAllService(unsubAll);
        assertThat(service.unsubscribeAll("tok1").subscribed()).isFalse();
        verify(unsubAll).unsubscribeAll(1L);
        assertThatThrownBy(() -> service.describe("   ")).isInstanceOf(ResourceNotFoundException.class);

        user.setMessageEmails(true);
        user.setMessageEmailToken(null);
        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(participants.withUnemailedMessages(any())).thenReturn(List.of(1L));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(network.isMember(1L)).thenReturn(true);

        NetworkConversationMember muted = new NetworkConversationMember();
        muted.setMuted(true);
        NetworkConversationMember active = new NetworkConversationMember();
        active.setId(10L);
        active.setConversationId(20L);
        active.setLastReadAt(LocalDateTime.of(2026, 10, 15, 8, 0));
        active.setEmailedUntil(LocalDateTime.of(2026, 10, 15, 9, 0));
        when(participants.findByUserId(1L)).thenReturn(List.of(muted, active));
        when(messages.waitingSummary(eq(List.of(20L)), eq(1L), any(), any())).thenReturn(List.<Object[]>of(
            new Object[]{20L, 2L, LocalDateTime.of(2026, 10, 15, 10, 30)}));
        NetworkConversation conv = new NetworkConversation();
        conv.setId(20L);
        when(conversations.findAllById(java.util.Set.of(20L))).thenReturn(List.of(conv));
        NetworkConversations.Seen seen = mock(NetworkConversations.Seen.class);
        when(seen.label()).thenReturn("Alice");
        NetworkConversations.Listing listing = new NetworkConversations.Listing(
            1L, java.util.Set.of(), Map.of(), Map.of(), Map.of(), java.util.Set.of(), Map.of());
        when(shared.listing(eq(1L), any())).thenReturn(listing);
        when(shared.seen(listing, conv)).thenReturn(Optional.of(seen));
        Email mail = new Email("z@ex.com", "Unread", "txt", "<p>hi</p>", Map.of(), "k");
        when(composer.compose(any())).thenReturn(mail);

        assertThat(service.sendDue()).isEqualTo(1);
    }

    @Test
    void networkNoticeEmailCoversDescribeUnsubscribeAndMeetupIdeaPostLines() throws Exception {
        NetworkService network = mock(NetworkService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkNotificationRepository notifications = mock(NetworkNotificationRepository.class);
        NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
        NetworkPostRepository posts = mock(NetworkPostRepository.class);
        NetworkIdeaRepository ideas = mock(NetworkIdeaRepository.class);
        NetworkMeetupRepository meetups = mock(NetworkMeetupRepository.class);
        UserRepository users = mock(UserRepository.class);
        NetworkNoticeEmailComposer composer = mock(NetworkNoticeEmailComposer.class);
        FeatureFlagService flags = mock(FeatureFlagService.class);
        ResendMailer mailer = mock(ResendMailer.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T12:00:00Z"), ZoneOffset.UTC);

        NetworkNoticeEmailService service = new NetworkNoticeEmailService(network, members, notifications, restrictions,
            posts, ideas, meetups, users, composer, flags, mailer, immediateTx(), clock);

        User user = new User();
        user.setId(1L);
        user.setEmail("z@ex.com");
        user.setFirstName("Zaid");
        user.setLanguagePreference("en");
        user.setEmailVerified(true);
        user.setMessageEmailToken("ntok");
        NetworkMember member = new NetworkMember();
        member.setUserId(1L);
        member.setActive(true);
        member.setNotificationsEmailed("COMMENT,IDEA_STATUS,MEETUP_REMINDER");
        when(users.findByMessageEmailToken("ntok")).thenReturn(Optional.of(user));
        when(members.findByUserId(1L)).thenReturn(Optional.of(member));
        assertThat(service.describe("ntok").language()).isEqualTo(DocumentLanguage.EN);
        assertThat(service.unsubscribe("ntok").subscribed()).isFalse();
        assertThat(service.unsubscribeAll("ntok").subscribed()).isFalse();
        EmailUnsubscribeService unsubAll = mock(EmailUnsubscribeService.class);
        service.setUnsubscribeAllService(unsubAll);
        assertThat(service.unsubscribeAll("ntok").subscribed()).isFalse();
        verify(unsubAll).unsubscribeAll(1L);
        assertThatThrownBy(() -> service.describe("   ")).isInstanceOf(ResourceNotFoundException.class);

        member.setNotificationsEmailed("COMMENT,IDEA_STATUS,MEETUP_REMINDER");
        user.setMessageEmailToken(null);
        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(notifications.recipientsToEmail(any())).thenReturn(List.of(1L));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());

        NetworkNotification nPost = new NetworkNotification();
        nPost.setId(1L);
        nPost.setActorId(2L);
        nPost.setType(NetworkNotificationType.COMMENT);
        nPost.setPostId(10L);
        NetworkNotification nIdea = new NetworkNotification();
        nIdea.setId(2L);
        nIdea.setActorId(2L);
        nIdea.setType(NetworkNotificationType.IDEA_STATUS);
        nIdea.setIdeaId(20L);
        NetworkNotification nMeetup = new NetworkNotification();
        nMeetup.setId(3L);
        nMeetup.setActorId(2L);
        nMeetup.setType(NetworkNotificationType.MEETUP_REMINDER);
        nMeetup.setMeetupId(30L);
        when(notifications.toEmail(eq(1L), any())).thenReturn(List.of(nPost, nIdea, nMeetup));

        NetworkDtos.MemberCard card = new NetworkDtos.MemberCard("alice", "Alice", "Martin", null, "Dev",
            List.of(), "Paris", true, null, null, List.of(), false);
        when(network.activeCards(any())).thenReturn(Map.of(2L, card));
        NetworkPost post = new NetworkPost();
        post.setId(10L);
        post.setText("Long post text ".repeat(10));
        when(posts.findAllById(any())).thenReturn(List.of(post));
        NetworkIdea idea = new NetworkIdea();
        idea.setId(20L);
        idea.setTitle("Dark Mode");
        when(ideas.findAllById(any())).thenReturn(List.of(idea));
        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setId(30L);
        meetup.setTitle("Paris Java");
        when(meetups.findAllById(any())).thenReturn(List.of(meetup));

        Email mail = new Email("z@ex.com", "Notices", "txt", "<p>hi</p>", Map.of(), "k");
        when(composer.compose(any())).thenReturn(mail);
        assertThat(service.sendDue()).isEqualTo(1);
    }

    @Test
    void savedSearchAndActivityReportEmailsCoverUnsubscribeAllCoValidatorsAndMailErrors() throws Exception {
        SavedOfferSearchRepository searches = mock(SavedOfferSearchRepository.class);
        SavedOfferSearchService savedSearches = mock(SavedOfferSearchService.class);
        OfferSearchService offerSearch = mock(OfferSearchService.class);
        SavedSearchEmailComposer ssComposer = mock(SavedSearchEmailComposer.class);
        ResendMailer mailer = mock(ResendMailer.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-15T12:00:00Z"), ZoneOffset.UTC);

        SavedSearchEmailService ss = new SavedSearchEmailService(searches, savedSearches, offerSearch, ssComposer, mailer, immediateTx(), clock);
        EmailUnsubscribeService unsubAll = mock(EmailUnsubscribeService.class);
        ss.setUnsubscribeAllService(unsubAll);

        Freelance f = new Freelance();
        f.setEmail("z@ex.com");
        SavedOfferSearch search = new SavedOfferSearch();
        search.setName("Java Paris");
        search.setEmailFrequency(SavedSearchEmails.DAILY);
        search.setFreelance(f);
        when(searches.findByEmailToken("st")).thenReturn(Optional.of(search));
        assertThat(ss.unsubscribeAll("st").frequency()).isEqualTo(SavedSearchEmails.OFF);
        verify(unsubAll).unsubscribeAllByEmail("z@ex.com");
        assertThatThrownBy(() -> ss.describe("  ")).isInstanceOf(ResourceNotFoundException.class);
        assertThat(SavedSearchEmailService.isDue(search, clock.instant())).isTrue();

        ActivityReportEmailComposer arComposer = mock(ActivityReportEmailComposer.class);
        ActivityReportService reports = mock(ActivityReportService.class);
        UserRepository users = mock(UserRepository.class);
        ActivityReportEmails arEmails = new ActivityReportEmails(mailer, arComposer, reports, users);

        ActivityReportDto dto = new ActivityReportDto();
        dto.setId(5L);
        dto.setValidatorContactName("Val One");
        dto.setSecondaryValidatorContactName("Val Two");
        ActivityReportLinkDto link = new ActivityReportLinkDto("tok", Instant.parse("2026-11-01T00:00:00Z"), dto, null);

        when(mailer.configured()).thenReturn(true);
        User enUser = new User();
        enUser.setLanguagePreference("en");
        when(users.findByEmail("z@ex.com")).thenReturn(Optional.of(enUser));
        ActivityReportService.LinkNotice n1 = new ActivityReportService.LinkNotice(
            "v1@acme.fr", "Jean Val", "Jean", "Zaid", "z@ex.com", "Dev", "Acme", YearMonth.of(2026, 10),
            20.0, null, DocumentLanguage.EN);
        ActivityReportService.LinkNotice n2 = new ActivityReportService.LinkNotice(
            "v2@acme.fr", "   ", "Paul", "Zaid", "z@ex.com", "Dev", "Acme", YearMonth.of(2026, 10),
            20.0, null, null);
        when(reports.linkNotices(anyLong(), any())).thenReturn(List.of(n1, n2));
        Email mail = new Email("v@acme.fr", "CRA", "txt", "<p>cra</p>", Map.of(), "k");
        when(arComposer.validationRequest(any(), any(), any(), any(), any())).thenReturn(mail);
        assertThat(arEmails.sendLink(1L, YearMonth.of(2026, 10), link).getEmailedTo()).isEqualTo("Jean Val, Val Two");

        ActivityReportService.DecisionNotice dec = new ActivityReportService.DecisionNotice(
            5L, "z@ex.com", "Zaid", "Dev", "Acme", YearMonth.of(2026, 10), true, "Jean", null,
            DocumentLanguage.FR, List.of("v2@acme.fr"));
        when(reports.decisionNotice("tok")).thenReturn(Optional.of(dec));
        when(arComposer.decision(any(), any(), any())).thenReturn(mail);
        when(arComposer.coValidatorDecision(any(), any(), any(), any())).thenReturn(mail);
        doThrow(new MailException("down")).when(mailer).send(mail);
        arEmails.sendDecision("tok");
    }
}
