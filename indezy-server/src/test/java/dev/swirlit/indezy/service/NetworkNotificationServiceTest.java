package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkNotification;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkNotificationServiceTest {

    @Mock
    private NetworkCommunityRepository communities;
    @Mock
    private NetworkIdeaRepository ideas;
    @Mock
    private NetworkMeetupRepository meetups;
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
    private NetworkEvents events;
    @Mock
    private NetworkCommunityMemberRepository communityMembers;
    @Mock
    private NetworkFollowRepository followRepository;
    @Mock
    private AdminService admin;

    private NetworkNotificationService service;

    @BeforeEach
    void setUp() {
        service = new NetworkNotificationService(communities, ideas, meetups, network, members, notifications,
            restrictions, posts, events);
        service.setPrivacyDependencies(communityMembers, followRepository, admin);
        lenient().when(restrictions.blockedEitherWay(any())).thenReturn(List.of());
    }

    private static NetworkMember activeMember(long userId, String handle, String off, String emailed, boolean priv) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setHandle(handle);
        m.setActive(true);
        m.setNotificationsOff(off);
        m.setNotificationsEmailed(emailed);
        m.setPrivateCard(priv);
        return m;
    }

    private static NetworkDtos.MemberCard card(String handle) {
        return new NetworkDtos.MemberCard(handle, "A", "B", null, null, List.of(), null,
            false, null, null, List.of(), false);
    }

    @Test
    void notifyAndSystemRespectGuardsDeduplicationAndModeration() {
        // Null recipient or self-notify -> no-op
        service.notify(null, 1L, NetworkNotificationType.LIKE, 10L);
        service.notify(1L, 1L, NetworkNotificationType.LIKE, 10L);

        // Inactive recipient, turned-off kind, blocked actor -> no-op
        NetworkMember inactive = activeMember(2L, "off_u", null, null, false);
        inactive.setActive(false);
        when(members.findByUserId(2L)).thenReturn(Optional.of(inactive));
        service.notify(2L, 1L, NetworkNotificationType.LIKE, 10L);

        NetworkMember optedOut = activeMember(3L, "mute_u", "LIKE,IDEA_STATUS", null, false);
        when(members.findByUserId(3L)).thenReturn(Optional.of(optedOut));
        service.notify(3L, 1L, NetworkNotificationType.LIKE, 10L);
        service.idea(3L, 50L);

        NetworkMember blockedRecip = activeMember(4L, "blk_u", null, null, false);
        when(members.findByUserId(4L)).thenReturn(Optional.of(blockedRecip));
        when(restrictions.blockedEitherWay(4L)).thenReturn(List.of(1L));
        service.notify(4L, 1L, NetworkNotificationType.COMMENT, 10L);

        // ONCE deduplication: with null postId (FOLLOW) and non-null postId (LIKE)
        NetworkMember ok = activeMember(5L, "ok_u", null, null, false);
        when(members.findByUserId(5L)).thenReturn(Optional.of(ok));
        when(notifications.existsByRecipientIdAndActorIdAndTypeAndPostIdIsNull(5L, 1L, NetworkNotificationType.FOLLOW))
            .thenReturn(true);
        when(notifications.existsByRecipientIdAndActorIdAndTypeAndPostId(5L, 1L, NetworkNotificationType.LIKE, 10L))
            .thenReturn(true);
        service.notify(5L, 1L, NetworkNotificationType.FOLLOW, null);
        service.notify(5L, 1L, NetworkNotificationType.LIKE, 10L);
        verify(notifications, never()).save(any());

        // Succeeds for new notification, meetup system notice, and moderation notice
        when(notifications.existsByRecipientIdAndActorIdAndTypeAndPostId(5L, 1L, NetworkNotificationType.LIKE, 11L))
            .thenReturn(false);
        service.notify(5L, 1L, NetworkNotificationType.LIKE, 11L);
        service.meetup(5L, NetworkNotificationType.MEETUP_REMINDER, 7L);
        service.moderation(5L, NetworkNotificationType.WARNED);
        verify(events, org.mockito.Mockito.times(3)).notice(5L);
    }

    @Test
    void mentionsAndNewMentionsEnforcePrivateCommunityAndPrivateAuthorVisibility() {
        assertThat(NetworkNotificationService.extractMentions(null)).isEmpty();
        assertThat(NetworkNotificationService.extractMentions("   ")).isEmpty();
        assertThat(NetworkNotificationService.extractMentions("email@foo.com @alice @bob @alice"))
            .containsExactly("alice", "bob");
        // Cap at MAX_MENTIONS (10)
        assertThat(NetworkNotificationService.extractMentions(
            "@aaa @bbb @ccc @ddd @eee @fff @ggg @hhh @iii @jjj @kkk @lll"))
            .hasSize(NetworkNotificationService.MAX_MENTIONS);

        // Private community + private author
        NetworkCommunity privComm = new NetworkCommunity();
        privComm.setId(90L);
        privComm.setPrivateCommunity(true);
        when(communities.findById(90L)).thenReturn(Optional.of(privComm));

        NetworkMember author = activeMember(1L, "author", null, null, true);
        NetworkMember outsider = activeMember(2L, "outsider", null, null, false);
        NetworkMember pending = activeMember(3L, "pending_u", null, null, false);
        NetworkMember nonFollower = activeMember(4L, "non_fol", null, null, false);
        NetworkMember allowed = activeMember(5L, "allowed_u", null, null, false);
        NetworkMember adminRecip = activeMember(6L, "admin_u", null, null, false);

        when(members.findByUserId(1L)).thenReturn(Optional.of(author));
        when(members.findByUserId(5L)).thenReturn(Optional.of(allowed));
        when(members.findByUserId(6L)).thenReturn(Optional.of(adminRecip));
        when(members.findByHandle("outsider")).thenReturn(Optional.of(outsider));
        when(members.findByHandle("pending_u")).thenReturn(Optional.of(pending));
        when(members.findByHandle("non_fol")).thenReturn(Optional.of(nonFollower));
        when(members.findByHandle("allowed_u")).thenReturn(Optional.of(allowed));
        when(members.findByHandle("admin_u")).thenReturn(Optional.of(adminRecip));

        when(communityMembers.findByCommunityIdAndUserId(90L, 2L)).thenReturn(Optional.empty());
        NetworkCommunityMember pendMem = new NetworkCommunityMember();
        pendMem.setPending(true);
        when(communityMembers.findByCommunityIdAndUserId(90L, 3L)).thenReturn(Optional.of(pendMem));
        NetworkCommunityMember activeMem = new NetworkCommunityMember();
        when(communityMembers.findByCommunityIdAndUserId(90L, 4L)).thenReturn(Optional.of(activeMem));
        when(communityMembers.findByCommunityIdAndUserId(90L, 5L)).thenReturn(Optional.of(activeMem));
        when(admin.isAdmin(any())).thenAnswer(inv -> Long.valueOf(6L).equals(inv.getArgument(0)));

        when(followRepository.findByFollowerIdAndFollowedId(4L, 1L)).thenReturn(Optional.empty());
        when(followRepository.findByFollowerIdAndFollowedId(5L, 1L)).thenReturn(Optional.of(new NetworkFollow()));
        when(followRepository.findByFollowerIdAndFollowedId(6L, 1L)).thenReturn(Optional.of(new NetworkFollow()));

        // newMentions ignores @already from previousText and notifies only newly added permitted handles
        service.newMentions("Hi @already", "Hi @already @outsider @pending_u @non_fol @allowed_u @admin_u", 1L, 77L, 90L);
        verify(events).notice(5L);
        verify(events).notice(6L);
        verify(events, never()).notice(2L);
        verify(events, never()).notice(3L);
        verify(events, never()).notice(4L);

        // No newly added handles -> no-op
        service.newMentions("Hi @allowed_u", "Hi @allowed_u", 1L, 77L, 90L);
        verify(events, org.mockito.Mockito.times(1)).notice(5L);
    }

    @Test
    void listGroupsHidesLockedAndClosedExcerptsAndHandlesSystemAndModerationEntries() {
        long viewer = 1L;
        when(restrictions.blockedEitherWay(viewer)).thenReturn(List.of(99L));

        // Private community 20 (closed to viewer) and 21 (viewer is active member)
        NetworkCommunity closedComm = new NetworkCommunity();
        closedComm.setId(20L);
        closedComm.setSlug("secret");
        closedComm.setName("Secret");
        closedComm.setPrivateCommunity(true);
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of(closedComm));
        when(communityMembers.findByUserIdAndRemovedFalse(viewer)).thenReturn(List.of());
        when(communities.findById(20L)).thenReturn(Optional.of(closedComm));

        // Posts referenced: 100 (long text), 101 (locked private author), 102 (closed community), 103 (null text)
        NetworkPost p100 = new NetworkPost();
        p100.setId(100L);
        p100.setAuthorId(10L);
        p100.setText("A".repeat(150));
        NetworkPost p101 = new NetworkPost();
        p101.setId(101L);
        p101.setAuthorId(11L);
        p101.setText("Private author post");
        NetworkPost p102 = new NetworkPost();
        p102.setId(102L);
        p102.setAuthorId(10L);
        p102.setCommunityId(20L);
        p102.setText("Closed community post");
        NetworkPost p103 = new NetworkPost();
        p103.setId(103L);
        p103.setAuthorId(10L);
        p103.setText(null);
        when(posts.findAllById(any())).thenReturn(List.of(p100, p101, p102, p103));

        NetworkMember privateAuthor = activeMember(11L, "priv_a", null, null, true);
        when(members.findByUserIdInAndActiveTrue(any())).thenReturn(List.of(privateAuthor));
        when(followRepository.findByFollowerIdAndFollowedIdIn(viewer, List.of(11L))).thenReturn(List.of());

        NetworkNotification nBlocked = notif(99L, NetworkNotificationType.LIKE, 100L, null, null, null);
        NetworkNotification nPostLong = notif(10L, NetworkNotificationType.LIKE, 100L, null, null, null);
        NetworkNotification nPostLocked = notif(10L, NetworkNotificationType.COMMENT, 101L, null, null, null);
        NetworkNotification nPostClosed = notif(10L, NetworkNotificationType.MENTION, 102L, 20L, null, null);
        NetworkNotification nPostNullText = notif(10L, NetworkNotificationType.REPOST, 103L, null, null, null);
        NetworkNotification nIdeaNull = notif(1L, NetworkNotificationType.IDEA_STATUS, null, null, null, null);
        NetworkNotification nIdeaFound = notif(1L, NetworkNotificationType.IDEA_STATUS, null, null, 50L, null);
        NetworkNotification nMeetupMissing = notif(1L, NetworkNotificationType.MEETUP_REMINDER, null, null, null, 60L);
        NetworkNotification nMeetupFound = notif(1L, NetworkNotificationType.MEETUP_CANCELLED, null, null, null, 61L);
        NetworkNotification nMod = notif(1L, NetworkNotificationType.WARNED, null, null, null, null);
        NetworkNotification nGoneActor = notif(88L, NetworkNotificationType.FOLLOW, null, null, null, null);

        when(notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(any(), any())).thenReturn(List.of(
            nBlocked, nPostLong, nPostLocked, nPostClosed, nPostNullText, nIdeaNull, nIdeaFound,
            nMeetupMissing, nMeetupFound, nMod, nGoneActor));
        when(network.activeCards(any())).thenReturn(Map.of(10L, card("ten")));

        NetworkIdea idea = new NetworkIdea();
        idea.setId(50L);
        idea.setTitle("Dark mode");
        idea.setStatus(NetworkIdeaStatus.PLANNED);
        when(ideas.findById(50L)).thenReturn(Optional.of(idea));
        when(meetups.findById(60L)).thenReturn(Optional.empty());
        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setId(61L);
        meetup.setTitle("Paris Java");
        meetup.setStartsAt(LocalDateTime.of(2026, 12, 20, 18, 0));
        when(meetups.findById(61L)).thenReturn(Optional.of(meetup));

        List<NetworkDtos.NotificationGroup> result = service.list(viewer);
        // Excluded: nBlocked, nIdeaNull, nMeetupMissing, nGoneActor => 7 groups kept
        assertThat(result).hasSize(7);
        assertThat(result.get(0).postExcerpt()).endsWith("…").hasSize(120);
        assertThat(result.get(1).postExcerpt()).isNull(); // locked author
        assertThat(result.get(2).postExcerpt()).isNull(); // closed community
        assertThat(result.get(2).community().slug()).isEqualTo("secret");
        assertThat(result.get(3).postExcerpt()).isNull(); // null text
        assertThat(result.get(4).idea().title()).isEqualTo("Dark mode");
        assertThat(result.get(5).meetup().title()).isEqualTo("Paris Java");
        assertThat(result.get(6).type()).isEqualTo(NetworkNotificationType.WARNED);
    }

    @Test
    void dismissUnreadMarkReadAndSaveSettingsHandleNullsAndModerationFiltering() {
        NetworkMember member = activeMember(1L, "me", "LIKE", "LIKE,COMMENT", false);
        when(network.requireMember(1L)).thenReturn(member);
        when(notifications.countByRecipientIdAndReadFalse(1L)).thenReturn(4L);

        assertThat(service.unread(1L)).isEqualTo(4L);
        service.markRead(1L);
        verify(notifications).markRead(1L);

        service.dismiss(1L, NetworkNotificationType.FOLLOW, null);
        verify(notifications).dismissWithoutPost(1L, NetworkNotificationType.FOLLOW);
        service.dismiss(1L, NetworkNotificationType.LIKE, 10L);
        verify(notifications).dismiss(1L, NetworkNotificationType.LIKE, 10L);

        // emailed() strips kinds that are turned off
        assertThat(NetworkNotificationService.emailed(member)).containsExactly(NetworkNotificationType.COMMENT);

        // saveSettings strips moderation types, handles null off/emailed safely
        NetworkDtos.NotificationSettings saved = service.saveSettings(1L, new NetworkDtos.NotificationSettings(
            List.of(NetworkNotificationType.LIKE, NetworkNotificationType.WARNED),
            List.of(NetworkNotificationType.LIKE, NetworkNotificationType.MENTION, NetworkNotificationType.SUSPENDED)));
        assertThat(saved.off()).containsExactly(NetworkNotificationType.LIKE);
        assertThat(saved.emailed()).containsExactly(NetworkNotificationType.MENTION);

        NetworkDtos.NotificationSettings nullOff = service.saveSettings(1L, new NetworkDtos.NotificationSettings(null, null));
        assertThat(nullOff.off()).isEmpty();
        assertThat(nullOff.emailed()).containsExactly(NetworkNotificationType.MENTION);
    }

    private static NetworkNotification notif(Long actorId, NetworkNotificationType type, Long postId,
                                             Long communityId, Long ideaId, Long meetupId) {
        NetworkNotification n = new NetworkNotification();
        n.setRecipientId(1L);
        n.setActorId(actorId);
        n.setType(type);
        n.setPostId(postId);
        n.setCommunityId(communityId);
        n.setIdeaId(ideaId);
        n.setMeetupId(meetupId);
        return n;
    }
}
