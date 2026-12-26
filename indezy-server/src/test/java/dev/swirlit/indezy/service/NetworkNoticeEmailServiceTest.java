package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.NetworkNoticeEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkNotification;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkNoticeEmailServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");

    @Mock
    private NetworkService network;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private NetworkNotificationRepository notifications;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkPostRepository posts;
    @Mock
    private NetworkIdeaRepository ideas;
    @Mock
    private NetworkMeetupRepository meetups;
    @Mock
    private UserRepository users;
    @Mock
    private NetworkNoticeEmailComposer composer;
    @Mock
    private FeatureFlagService flags;
    @Mock
    private ResendMailer mailer;
    @Mock
    private TransactionTemplate transactions;

    private NetworkNoticeEmailService service;

    @BeforeEach
    void setUp() {
        service = new NetworkNoticeEmailService(network, members, notifications, restrictions, posts, ideas, meetups,
            users, composer, flags, mailer, transactions, Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(transactions.execute(any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            TransactionCallback<Object> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(TransactionStatus.class));
        });
        lenient().doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Consumer<TransactionStatus> cb = inv.getArgument(0);
            cb.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
    }

    private static User user(Long id, String lang, boolean verified, boolean active, String token) {
        User u = new User();
        u.setId(id);
        u.setFirstName("Zaid");
        u.setEmail("u" + id + "@example.com");
        u.setLanguagePreference(lang);
        u.setEmailVerified(verified);
        u.setDisabledAt(active ? null : LocalDateTime.of(2026, 1, 1, 0, 0));
        u.setMessageEmailToken(token);
        return u;
    }

    private static NetworkMember member(Long userId, boolean active, String emailed, Instant lastSent) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setHandle("u_" + userId);
        m.setActive(active);
        m.setNotificationsEmailed(emailed);
        m.setNotificationEmailSentAt(lastSent);
        return m;
    }

    private static NetworkNotification notif(Long id, Long actorId, NetworkNotificationType type,
                                             Long postId, Long ideaId, Long meetupId) {
        NetworkNotification n = new NetworkNotification();
        n.setId(id);
        n.setActorId(actorId);
        n.setType(type);
        n.setPostId(postId);
        n.setIdeaId(ideaId);
        n.setMeetupId(meetupId);
        return n;
    }

    private static NetworkDtos.MemberCard card(String handle, String first, String last) {
        return new NetworkDtos.MemberCard(handle, first, last, null, null, List.of(), null, false, null, null, List.of(), false);
    }

    @Test
    void sendDueRespectsGuardsCooldownsEligibilityAndOptimisticLock() throws Exception {
        // Mailer not configured -> 0
        when(mailer.configured()).thenReturn(false);
        assertThat(service.sendDue()).isZero();

        // Flag off -> 0
        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(false);
        assertThat(service.sendDue()).isZero();

        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(notifications.recipientsToEmail(any())).thenReturn(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L));

        // 1: missing user, 2: missing/inactive member, 3: disabled user, 4: unverified email, 5: cooldown active, 6: no emailed types, 7: no lines
        when(users.findById(1L)).thenReturn(Optional.empty());
        when(members.findByUserId(1L)).thenReturn(Optional.empty());
        when(users.findById(2L)).thenReturn(Optional.of(user(2L, "fr", true, true, "t2")));
        when(members.findByUserId(2L)).thenReturn(Optional.of(member(2L, false, "LIKE", null)));
        when(users.findById(3L)).thenReturn(Optional.of(user(3L, "fr", true, false, "t3")));
        when(members.findByUserId(3L)).thenReturn(Optional.of(member(3L, true, "LIKE", null)));
        when(users.findById(4L)).thenReturn(Optional.of(user(4L, "fr", false, true, "t4")));
        when(members.findByUserId(4L)).thenReturn(Optional.of(member(4L, true, "LIKE", null)));
        when(users.findById(5L)).thenReturn(Optional.of(user(5L, "fr", true, true, "t5")));
        when(members.findByUserId(5L)).thenReturn(Optional.of(member(5L, true, "LIKE", NOW.minusSeconds(3600))));
        when(users.findById(6L)).thenReturn(Optional.of(user(6L, "fr", true, true, "t6")));
        when(members.findByUserId(6L)).thenReturn(Optional.of(member(6L, true, "", NOW.minusSeconds(20000))));
        when(users.findById(7L)).thenReturn(Optional.of(user(7L, "fr", true, true, "t7")));
        when(members.findByUserId(7L)).thenReturn(Optional.of(member(7L, true, "LIKE", null)));
        when(restrictions.blockedEitherWay(7L)).thenReturn(List.of(90L));
        when(notifications.toEmail(any(), any())).thenReturn(List.of(
            notif(10L, 90L, NetworkNotificationType.LIKE, 100L, null, null), // blocked actor
            notif(11L, 91L, NetworkNotificationType.COMMENT, 100L, null, null), // type not emailed
            notif(12L, 92L, NetworkNotificationType.LIKE, 100L, null, null))); // actor left network
        when(members.findByUserId(92L)).thenReturn(Optional.empty());
        // 8: OptimisticLockingFailureException caught cleanly
        when(users.findById(8L)).thenThrow(new OptimisticLockingFailureException("race"));

        assertThat(service.sendDue()).isZero();
    }

    @Test
    void sendComposesAllLineTypesTruncatesLongPostAndGivesBackOnMailFailure() throws Exception {
        when(mailer.configured()).thenReturn(true);
        when(flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)).thenReturn(true);
        when(notifications.recipientsToEmail(any())).thenReturn(List.of(10L, 11L));

        User u10 = user(10L, "en", true, true, null); // null token -> generated
        Instant prevSent = NOW.minusSeconds(15000);
        NetworkMember m10 = member(10L, true, "LIKE,FOLLOW,IDEA_STATUS,MEETUP_REMINDER", prevSent);
        User u11 = user(11L, "fr", true, true, "existing-tok");
        NetworkMember m11 = member(11L, true, "LIKE", null);

        when(users.findById(10L)).thenReturn(Optional.of(u10));
        when(members.findByUserId(10L)).thenReturn(Optional.of(m10));
        when(users.findById(11L)).thenReturn(Optional.of(u11));
        when(members.findByUserId(11L)).thenReturn(Optional.of(m11));
        when(restrictions.blockedEitherWay(any())).thenReturn(List.of());

        NetworkMember actor1 = member(20L, true, null, null);
        when(members.findByUserId(20L)).thenReturn(Optional.of(actor1));
        when(network.liveCard(actor1)).thenReturn(Optional.of(card("a1", "Alice", "Dupont")));

        NetworkPost longPost = new NetworkPost();
        longPost.setText("A very long post body that easily exceeds sixty characters   with spaces inside it");
        NetworkPost shortPost = new NetworkPost();
        shortPost.setText("Short post");
        when(posts.findById(300L)).thenReturn(Optional.of(longPost));
        when(posts.findById(301L)).thenReturn(Optional.of(shortPost));
        NetworkIdea idea = new NetworkIdea();
        idea.setTitle("Dark mode");
        when(ideas.findById(400L)).thenReturn(Optional.of(idea));
        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setTitle("Paris Java");
        when(meetups.findById(500L)).thenReturn(Optional.of(meetup));

        NetworkNotification nLong = notif(1L, 20L, NetworkNotificationType.LIKE, 300L, null, null);
        NetworkNotification nLong2 = notif(2L, 21L, NetworkNotificationType.LIKE, 300L, null, null);
        NetworkNotification nFollow = notif(3L, 20L, NetworkNotificationType.FOLLOW, null, null, null);
        NetworkNotification nIdea = notif(4L, 20L, NetworkNotificationType.IDEA_STATUS, null, 400L, null);
        NetworkNotification nMeetup = notif(5L, 20L, NetworkNotificationType.MEETUP_REMINDER, null, null, 500L);
        NetworkNotification nShort = notif(6L, 20L, NetworkNotificationType.LIKE, 301L, null, null);
        when(notifications.toEmail(org.mockito.ArgumentMatchers.eq(10L), any()))
            .thenReturn(List.of(nLong, nLong2, nFollow, nIdea, nMeetup));
        when(notifications.toEmail(org.mockito.ArgumentMatchers.eq(11L), any())).thenReturn(List.of(nShort));

        Email mail10 = new Email("u10@example.com", "News", "<p/>", "t", Map.of(), "k10");
        Email mail11 = new Email("u11@example.com", "Nouveau", "<p/>", "t", Map.of(), "k11");
        ArgumentCaptor<NetworkNoticeEmailComposer.Notices> cap = ArgumentCaptor.forClass(NetworkNoticeEmailComposer.Notices.class);
        when(composer.compose(cap.capture())).thenReturn(mail10, mail11);

        doReturn("id10").when(mailer).send(mail10);
        doThrow(new MailException("Resend 500")).when(mailer).send(mail11);
        when(notifications.findAllById(List.of(6L))).thenReturn(List.of(nShort));

        assertThat(service.send(NOW)).isEqualTo(1);
        assertThat(u10.getMessageEmailToken()).isNotBlank();
        assertThat(cap.getAllValues().getFirst().language()).isEqualTo(DocumentLanguage.EN);
        assertThat(cap.getAllValues().getFirst().lines()).hasSize(4);
        assertThat(cap.getAllValues().getFirst().lines().getFirst().others()).isEqualTo(1);
        assertThat(cap.getAllValues().getFirst().lines().getFirst().excerpt()).endsWith("…");
        assertThat(cap.getAllValues().get(1).language()).isEqualTo(DocumentLanguage.FR);
        assertThat(cap.getAllValues().get(1).lines().getFirst().excerpt()).isEqualTo("Short post");
        // Failed send gave back claim
        assertThat(m11.getNotificationEmailSentAt()).isNull();
        assertThat(nShort.getEmailed()).isNull();
    }

    @Test
    void describeUnsubscribeAndUnsubscribeAllValidateTokenAndHonorLanguage() {
        assertThatThrownBy(() -> service.describe(null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.describe("   ")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.describe("x".repeat(65))).isInstanceOf(ResourceNotFoundException.class);
        when(users.findByMessageEmailToken("unknown")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.describe("unknown")).isInstanceOf(ResourceNotFoundException.class);

        User enUser = user(1L, "en", true, true, "tok-en");
        User frUser = user(2L, "fr", true, true, "tok-fr");
        NetworkMember m1 = member(1L, true, "LIKE", null);
        when(users.findByMessageEmailToken("tok-en")).thenReturn(Optional.of(enUser));
        when(users.findByMessageEmailToken("tok-fr")).thenReturn(Optional.of(frUser));
        when(members.findByUserId(1L)).thenReturn(Optional.of(m1));
        when(members.findByUserId(2L)).thenReturn(Optional.empty());

        assertThat(service.describe(" tok-en ")).isEqualTo(new NetworkNoticeEmailService.UnsubscribeStatus(true, DocumentLanguage.EN));
        assertThat(service.describe("tok-fr")).isEqualTo(new NetworkNoticeEmailService.UnsubscribeStatus(false, DocumentLanguage.FR));

        assertThat(service.unsubscribe("tok-en")).isEqualTo(new NetworkNoticeEmailService.UnsubscribeStatus(false, DocumentLanguage.EN));
        assertThat(m1.getNotificationsEmailed()).isNull();
        assertThat(service.unsubscribe("tok-fr")).isEqualTo(new NetworkNoticeEmailService.UnsubscribeStatus(false, DocumentLanguage.FR));

        // unsubscribeAll fallback when unsubscribeAllService is null
        m1.setNotificationsEmailed("COMMENT");
        assertThat(service.unsubscribeAll("tok-en")).isEqualTo(new NetworkNoticeEmailService.UnsubscribeStatus(false, DocumentLanguage.EN));
        assertThat(m1.getNotificationsEmailed()).isNull();

        // unsubscribeAll delegates when wired
        EmailUnsubscribeService unsubAll = mock(EmailUnsubscribeService.class);
        service.setUnsubscribeAllService(unsubAll);
        assertThat(service.unsubscribeAll("tok-fr")).isEqualTo(new NetworkNoticeEmailService.UnsubscribeStatus(false, DocumentLanguage.FR));
        verify(unsubAll).unsubscribeAll(2L);
    }
}
