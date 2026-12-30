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
        when(members.findByHandleInAndActiveTrue(any())).thenReturn(List.of(outsider, pending, nonFollower, allowed, adminRecip));

        NetworkCommunityMember pendMem = new NetworkCommunityMember();
        pendMem.setUserId(3L);
        pendMem.setPending(true);
        NetworkCommunityMember activeMem4 = new NetworkCommunityMember();
        activeMem4.setUserId(4L);
        NetworkCommunityMember activeMem5 = new NetworkCommunityMember();
        activeMem5.setUserId(5L);
        when(communityMembers.findByCommunityIdAndUserIdIn(org.mockito.ArgumentMatchers.eq(90L), any()))
            .thenReturn(List.of(pendMem, activeMem4, activeMem5));
        when(admin.isAdmin(any())).thenAnswer(inv -> Long.valueOf(6L).equals(inv.getArgument(0)));

        NetworkFollow fol5 = new NetworkFollow();
        fol5.setFollowerId(5L);
        fol5.setFollowedId(1L);
        NetworkFollow fol6 = new NetworkFollow();
        fol6.setFollowerId(6L);
        fol6.setFollowedId(1L);
        when(followRepository.findByFollowerIdInAndFollowedId(any(), org.mockito.ArgumentMatchers.eq(1L)))
            .thenReturn(List.of(fol5, fol6));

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
        when(communities.findAllById(any())).thenReturn(List.of(closedComm));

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
        when(ideas.findAllById(any())).thenReturn(List.of(idea));
        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setId(61L);
        meetup.setTitle("Paris Java");
        meetup.setStartsAt(LocalDateTime.of(2026, 12, 20, 18, 0));
        when(meetups.findAllById(any())).thenReturn(List.of(meetup));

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

    @Test
    void coversNullPrivacyDepsRemovedPrivateMemberSelfMentionAndLockedAuthorBranches() {
        // system() with missing recipient -> no-op; mentions() with no handles -> no-op
        when(members.findByUserId(999L)).thenReturn(Optional.empty());
        service.idea(999L, 1L);
        service.mentions("plain text without handles", 1L, 10L);

        // Private community with null adminService and removed member; private author mentioning self
        service.setPrivacyDependencies(communityMembers, followRepository, null);
        NetworkCommunity priv = new NetworkCommunity();
        priv.setId(90L);
        priv.setPrivateCommunity(true);
        when(communities.findById(90L)).thenReturn(Optional.of(priv));
        NetworkMember author = activeMember(1L, "author", null, null, true);
        NetworkMember removed = activeMember(2L, "rem_u", null, null, false);
        when(members.findByUserId(1L)).thenReturn(Optional.of(author));
        when(members.findByHandleInAndActiveTrue(any())).thenReturn(List.of(author, removed));
        NetworkCommunityMember remMem = new NetworkCommunityMember();
        remMem.setUserId(2L);
        remMem.setRemoved(true);
        NetworkCommunityMember selfMem = new NetworkCommunityMember();
        selfMem.setUserId(1L);
        when(communityMembers.findByCommunityIdAndUserIdIn(org.mockito.ArgumentMatchers.eq(90L), any()))
            .thenReturn(List.of(remMem, selfMem));
        service.mentions("Hello @rem_u @author", 1L, 77L, 90L);
        verify(events, never()).notice(any());

        // Null privacy dependencies (cmRepo == null, fRepo == null) skip checks cleanly in mentions() and list()
        service.setPrivacyDependencies(null, null, null);
        NetworkMember target = activeMember(5L, "tar_u", "LIKE, ,COMMENT", null, false);
        when(members.findByHandleInAndActiveTrue(any())).thenReturn(List.of(target));
        when(members.findByUserId(5L)).thenReturn(Optional.of(target));
        service.mentions("Hi @tar_u", 1L, 77L, 90L);
        verify(events).notice(5L);
    }

    @Test
    void coversListBlockedAuthorFollowedPrivateAndClosedCommunityEdgeBranches() {
        NetworkCommunity priv = new NetworkCommunity();
        priv.setId(90L);
        priv.setPrivateCommunity(true);
        NetworkMember target = activeMember(5L, "tar_u", "LIKE, ,COMMENT", null, false);

        // list() with empty posts, blocked post author, own post only, non-private author, followed private author, and admin viewer
        when(notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(any(), any())).thenReturn(List.of());
        when(posts.findAllById(any())).thenReturn(List.of());
        when(network.activeCards(any())).thenReturn(Map.of());
        assertThat(service.list(1L)).isEmpty();

        service.setPrivacyDependencies(communityMembers, followRepository, admin);
        when(admin.isAdmin(1L)).thenReturn(true);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(99L));
        NetworkPost ownPost = new NetworkPost();
        ownPost.setId(201L);
        ownPost.setAuthorId(1L);
        ownPost.setText("Own");
        NetworkPost blockedPost = new NetworkPost();
        blockedPost.setId(202L);
        blockedPost.setAuthorId(99L);
        blockedPost.setText("Blocked");
        NetworkPost pubPost = new NetworkPost();
        pubPost.setId(203L);
        pubPost.setAuthorId(5L);
        pubPost.setText("Public");
        NetworkPost followedPrivPost = new NetworkPost();
        followedPrivPost.setId(204L);
        followedPrivPost.setAuthorId(6L);
        followedPrivPost.setText("Followed private");

        NetworkNotification n1 = notif(10L, NetworkNotificationType.LIKE, 201L, null, null, null);
        NetworkNotification n2 = notif(10L, NetworkNotificationType.COMMENT, 202L, null, null, null);
        NetworkNotification n3 = notif(10L, NetworkNotificationType.REPOST, 203L, null, null, null);
        NetworkNotification n4 = notif(10L, NetworkNotificationType.MENTION, 204L, null, null, null);
        when(notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(any(), any())).thenReturn(List.of(n1, n2, n3, n4));
        when(network.activeCards(any())).thenReturn(Map.of(10L, card("ten")));
        when(posts.findAllById(any())).thenReturn(List.of(ownPost, blockedPost, pubPost, followedPrivPost));
        NetworkMember privFollowed = activeMember(6L, "pf", null, null, true);
        when(members.findByUserIdInAndActiveTrue(any())).thenReturn(List.of(target, privFollowed));
        NetworkFollow follow = new NetworkFollow();
        follow.setFollowedId(6L);
        when(followRepository.findByFollowerIdAndFollowedIdIn(1L, List.of(6L))).thenReturn(List.of(follow));

        List<NetworkDtos.NotificationGroup> groups = service.list(1L);
        assertThat(groups).hasSize(4);
        assertThat(groups.get(1).postExcerpt()).isNull(); // blocked author hidden
        assertThat(groups.get(3).postExcerpt()).isEqualTo("Followed private");

        // closedCommunities: non-admin with empty private list vs active & pending memberships; lockedAuthors with own-only & non-private-only
        when(admin.isAdmin(1L)).thenReturn(false);
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of());
        when(posts.findAllById(any())).thenReturn(List.of(ownPost));
        assertThat(service.list(1L)).hasSize(4);

        NetworkCommunityMember activeM = new NetworkCommunityMember();
        activeM.setCommunityId(90L);
        NetworkCommunityMember pendingM = new NetworkCommunityMember();
        pendingM.setCommunityId(91L);
        pendingM.setPending(true);
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of(priv));
        when(communityMembers.findByUserIdAndRemovedFalse(1L)).thenReturn(List.of(activeM, pendingM));
        when(posts.findAllById(any())).thenReturn(List.of(pubPost));
        when(members.findByUserIdInAndActiveTrue(any())).thenReturn(List.of(target));
        assertThat(service.list(1L)).hasSize(4);

        // Public community mention (communityId != null, isPrivate == false) + post with null authorId + null adminService in closedCommunities
        NetworkCommunity publicComm = new NetworkCommunity();
        publicComm.setId(95L);
        publicComm.setPrivateCommunity(false);
        when(communities.findById(95L)).thenReturn(Optional.of(publicComm));
        when(members.findByUserId(1L)).thenReturn(Optional.empty());
        when(members.findByHandleInAndActiveTrue(any())).thenReturn(List.of(target));
        when(members.findByUserId(5L)).thenReturn(Optional.of(target));
        service.mentions("Hello @tar_u", 1L, 77L, 95L);

        service.setPrivacyDependencies(communityMembers, followRepository, null);
        when(posts.findAllById(any())).thenReturn(List.of(pubPost));
        assertThat(service.list(1L)).hasSize(4);

        // cmRepo == null with adminService != null and non-empty posts with fRepo == null
        service.setPrivacyDependencies(null, null, admin);
        when(posts.findAllById(any())).thenReturn(List.of(pubPost));
        assertThat(service.list(1L)).hasSize(4);
    }

    @Test
    void notifyManyAndSystemManyRespectEmptySelfBlockedOptOutAndOnceDeduplication() {
        // Null, empty, and self-only lists are no-ops
        service.notifyMany(null, 1L, NetworkNotificationType.COMMUNITY_POST, 10L, 5L);
        service.notifyMany(List.of(), 1L, NetworkNotificationType.COMMUNITY_POST, 10L, 5L);
        service.notifyMany(List.of(1L), 1L, NetworkNotificationType.COMMUNITY_POST, 10L, 5L);
        service.ideas(null, 50L);
        service.ideas(List.of(), 50L);
        service.ideas(java.util.Arrays.asList((Long) null), 50L);
        verify(notifications, never()).saveAll(any());

        // notifyMany: filters blocked, opted-out, ONCE-deduplicated (null & non-null postId), saves remaining in batch
        NetworkMember blocked = activeMember(2L, "blk", null, null, false);
        NetworkMember muted = activeMember(3L, "mut", "FOLLOW_ACCEPTED", null, false);
        NetworkMember dupOnceNull = activeMember(4L, "dup0", null, null, false);
        NetworkMember ok = activeMember(5L, "ok", null, null, false);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        when(members.findByUserIdInAndActiveTrue(List.of(2L, 3L, 4L, 5L))).thenReturn(List.of(blocked, muted, dupOnceNull, ok));
        when(notifications.existsByRecipientIdAndActorIdAndTypeAndPostIdIsNull(4L, 1L, NetworkNotificationType.FOLLOW_ACCEPTED))
            .thenReturn(true);
        when(notifications.existsByRecipientIdAndActorIdAndTypeAndPostIdIsNull(5L, 1L, NetworkNotificationType.FOLLOW_ACCEPTED))
            .thenReturn(false);

        service.notifyMany(List.of(1L, 2L, 3L, 4L, 5L, 5L), 1L, NetworkNotificationType.FOLLOW_ACCEPTED, null, null);
        verify(notifications).saveAll(any());
        verify(events).notice(5L);
        verify(events, never()).notice(2L);
        verify(events, never()).notice(3L);
        verify(events, never()).notice(4L);

        // ONCE deduplication with non-null postId (REPOST) and null actorId
        when(members.findByUserIdInAndActiveTrue(List.of(4L))).thenReturn(List.of(dupOnceNull));
        when(notifications.existsByRecipientIdAndActorIdAndTypeAndPostId(4L, null, NetworkNotificationType.REPOST, 99L))
            .thenReturn(true);
        service.notifyMany(List.of(4L), null, NetworkNotificationType.REPOST, 99L, null);

        // systemMany via ideas()/meetups()/watchedCompanyReviews() skips opted-out and notifies active
        NetworkMember ideaMuted = activeMember(6L, "im", "IDEA_STATUS", null, false);
        NetworkMember ideaOk = activeMember(7L, "iok", null, null, false);
        when(members.findByUserIdInAndActiveTrue(List.of(6L, 7L))).thenReturn(List.of(ideaMuted, ideaOk));
        service.ideas(List.of(6L, 7L, 7L), 42L);
        verify(events).notice(7L);
        verify(events, never()).notice(6L);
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
