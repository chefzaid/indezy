package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkBookmark;
import dev.swirlit.indezy.model.NetworkComment;
import dev.swirlit.indezy.model.NetworkCommentLike;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkFile;
import dev.swirlit.indezy.model.NetworkLike;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostVersion;
import dev.swirlit.indezy.model.NetworkTagFollow;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import dev.swirlit.indezy.repository.NetworkBookmarkRepository;
import dev.swirlit.indezy.repository.NetworkCommentLikeRepository;
import dev.swirlit.indezy.repository.NetworkCommentRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkLikeRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import dev.swirlit.indezy.repository.NetworkPostDismissalRepository;
import dev.swirlit.indezy.repository.NetworkPostImpressionRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkPostVersionRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkTagFollowRepository;
import dev.swirlit.indezy.scraping.FrenchDates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkPostServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");

    @Mock private NetworkService network;
    @Mock private NetworkFollowService follows;
    @Mock private NetworkPostRepository posts;
    @Mock private NetworkMemberRepository members;
    @Mock private NetworkFollowRepository followRepository;
    @Mock private NetworkRestrictionRepository restrictions;
    @Mock private NetworkLikeRepository likes;
    @Mock private NetworkCommentLikeRepository commentLikes;
    @Mock private NetworkCommentRepository comments;
    @Mock private NetworkPostVersionRepository versions;
    @Mock private NetworkBookmarkRepository bookmarks;
    @Mock private NetworkPostImpressionRepository impressions;
    @Mock private NetworkPostDismissalRepository dismissals;
    @Mock private NetworkCommunityRepository communities;
    @Mock private NetworkCommunityMemberRepository communityMembers;
    @Mock private AdminService admin;
    @Mock private NetworkMissionAlerts missionAlerts;
    @Mock private NetworkTagFollowRepository tagFollows;
    @Mock private NetworkLimits limits;
    @Mock private NetworkSpamFilter spam;
    @Mock private NetworkPolls polls;
    @Mock private NetworkMissionTakes missionTakes;
    @Mock private NetworkMissionTakeRepository takeRepository;
    @Mock private NetworkPollVoteRepository pollVotes;
    @Mock private NetworkNotificationService notices;
    @Mock private NetworkNotificationRepository notificationRepository;
    @Mock private NetworkLinkPreviews previews;
    @Mock private NetworkFileService files;

    private NetworkPostService service;
    private NetworkMember alice;
    private NetworkDtos.MemberCard aliceCard;

    @BeforeEach
    void setUp() {
        service = new NetworkPostService(
            network, follows, posts, members, followRepository, restrictions, likes, commentLikes, comments, versions,
            bookmarks, impressions, dismissals, communities, communityMembers, admin, missionAlerts, tagFollows,
            Clock.fixed(NOW, ZoneOffset.UTC), limits, spam, polls, missionTakes, takeRepository, pollVotes, notices,
            notificationRepository, previews, files);
        alice = new NetworkMember();
        alice.setUserId(1L);
        alice.setHandle("alice");
        alice.setActive(true);
        aliceCard = new NetworkDtos.MemberCard("alice", "Alice", null, null, null, List.of(), null, false, null, null, List.of(), false);

        lenient().when(network.requireMember(1L)).thenReturn(alice);
        lenient().when(network.card(alice)).thenReturn(aliceCard);
        lenient().when(network.liveCard(alice)).thenReturn(Optional.of(aliceCard));
        lenient().when(network.liveCards(any())).thenReturn(Map.of(1L, aliceCard));
        lenient().when(members.findByUserId(1L)).thenReturn(Optional.of(alice));
        lenient().when(members.findByUserIdInAndActiveTrue(any())).thenReturn(List.of(alice));
        lenient().when(restrictions.blockedEitherWay(any())).thenReturn(List.of());
        lenient().when(follows.locked(any())).thenReturn(Set.of());
        lenient().when(communities.findByPrivateCommunityTrue()).thenReturn(List.of());
        lenient().when(likes.findByPostIdIn(anyList())).thenReturn(List.of());
        lenient().when(comments.findByPostIdIn(anyList())).thenReturn(List.of());
        lenient().when(bookmarks.findByUserIdAndPostIdIn(any(), anyList())).thenReturn(List.of());
        lenient().when(posts.findByRepostOfIdIn(anyCollection())).thenReturn(List.of());
        lenient().when(polls.views(anyList(), any())).thenReturn(Map.of());
        lenient().when(missionTakes.views(anyList(), any())).thenReturn(Map.of());
        lenient().when(files.forPosts(anyList())).thenReturn(Map.of());
        lenient().when(posts.save(any())).thenAnswer(inv -> {
            NetworkPost p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(100L);
            }
            return p;
        });
    }

    private static NetworkPost postEntity(Long id, Long authorId, String text) {
        NetworkPost p = new NetworkPost();
        p.setId(id);
        p.setAuthorId(authorId);
        p.setText(text);
        p.setKind(NetworkPostKind.POST);
        p.setCreatedAt(LocalDateTime.ofInstant(NOW.minusSeconds(300), FrenchDates.PARIS));
        return p;
    }

    @Test
    void postHandlesSpamHoldPollValidationMissionAlertsAndCommunityMembership() {
        // Spam-held post returns empty and attaches files to held item
        NetworkFileDtos.Ref ref = new NetworkFileDtos.Ref(5L, "cv.pdf");
        when(spam.hold(1L, null, null, null, "spammy")).thenReturn(Optional.of(77L));
        var held = service.post(1L, new NetworkDtos.NewPost("  spammy ", null, null, null, List.of(ref)));
        assertThat(held).isEmpty();
        verify(files).attachToHeld(1L, List.of(ref), 77L);

        // Poll without choices refused
        assertThatThrownBy(() -> service.post(1L, new NetworkDtos.NewPost("vote", NetworkPostKind.POLL, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Mission post triggers missionAlerts
        when(spam.hold(eq(1L), any(), any(), any(), any())).thenReturn(Optional.empty());
        var missionDetails = new NetworkDtos.PostDetails("Lead Java", 650, 700, "Paris", 2, null, null, null);
        var mission = service.post(1L, new NetworkDtos.NewPost("Mission #Java", NetworkPostKind.MISSION, missionDetails, null, null));
        assertThat(mission).isPresent();
        verify(missionAlerts).published(any());

        // Poll post opens poll
        var pollReq = new NetworkDtos.NewPoll(List.of("A", "B"), null);
        assertThat(service.post(1L, new NetworkDtos.NewPost("Pick", NetworkPostKind.POLL, null, pollReq, null))).isPresent();
        verify(polls).open(any(), eq(pollReq));

        // Community post validates existence and active non-pending membership
        when(communities.findById(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.publish(1L, "hi", 9L)).isInstanceOf(ResourceNotFoundException.class);

        NetworkCommunity comm = new NetworkCommunity();
        comm.setId(9L);
        comm.setSlug("java");
        comm.setName("Java");
        when(communities.findById(9L)).thenReturn(Optional.of(comm));
        NetworkCommunityMember pending = new NetworkCommunityMember();
        pending.setPending(true);
        when(communityMembers.findByCommunityIdAndUserId(9L, 1L)).thenReturn(Optional.of(pending));
        assertThatThrownBy(() -> service.publish(1L, "hi", 9L)).isInstanceOf(InvalidStateException.class);

        NetworkCommunityMember active = new NetworkCommunityMember();
        when(communityMembers.findByCommunityIdAndUserId(9L, 1L)).thenReturn(Optional.of(active));
        NetworkDtos.Post inComm = service.publish(1L, "hello", 9L);
        assertThat(inComm.community().slug()).isEqualTo("java");
    }

    @Test
    void pinDeleteRemoveMemberPostsExportAndActivityCoverAllBranches() {
        NetworkPost p1 = postEntity(10L, 1L, "First");
        when(posts.findByIdAndAuthorId(10L, 1L)).thenReturn(Optional.of(p1));

        // Pin, unpin mismatch (no-op), unpin match
        service.pin(1L, 10L, true);
        assertThat(alice.getPinnedPostId()).isEqualTo(10L);
        NetworkPost p2 = postEntity(11L, 1L, "Second");
        when(posts.findByIdAndAuthorId(11L, 1L)).thenReturn(Optional.of(p2));
        service.pin(1L, 11L, false);
        assertThat(alice.getPinnedPostId()).isEqualTo(10L);
        service.pin(1L, 10L, false);
        assertThat(alice.getPinnedPostId()).isNull();

        // Delete clears both author pinnedPostId and community pinnedPostId when matching
        alice.setPinnedPostId(10L);
        NetworkCommunity pinnedComm = new NetworkCommunity();
        pinnedComm.setId(88L);
        pinnedComm.setPinnedPostId(10L);
        p1.setCommunityId(88L);
        when(communities.findById(88L)).thenReturn(Optional.of(pinnedComm));
        service.delete(1L, 10L);
        assertThat(alice.getPinnedPostId()).isNull();
        assertThat(pinnedComm.getPinnedPostId()).isNull();
        verify(communities).saveAndFlush(pinnedComm);
        verify(posts).delete(p1);

        // memberPosts: locked member -> empty; closed communities -> filtered query
        when(follows.visible(alice, "alice")).thenReturn(alice);
        when(follows.locked(1L)).thenReturn(Set.of(1L));
        assertThat(service.memberPosts(1L, "alice", -2).posts()).isEmpty();

        when(follows.locked(1L)).thenReturn(Set.of());
        NetworkCommunity priv = new NetworkCommunity();
        priv.setId(50L);
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of(priv));
        when(communityMembers.findByUserIdAndRemovedFalse(1L)).thenReturn(List.of());
        when(posts.byAuthorExcludingCommunities(eq(1L), eq(Set.of(50L)), any()))
            .thenReturn(new PageImpl<>(List.of(p1), PageRequest.of(0, 20), 1));
        assertThat(service.memberPosts(1L, "alice", 0).posts()).hasSize(1);

        // export() and activity()
        when(posts.findByAuthorIdInOrderByCreatedAtDescIdDesc(eq(List.of(1L)), any()))
            .thenReturn(new PageImpl<>(List.of(p1)));
        assertThat(service.export(1L)).hasSize(1);

        NetworkComment c = new NetworkComment();
        c.setPostId(10L);
        c.setText("nice");
        NetworkLike lk = new NetworkLike();
        lk.setPostId(10L);
        NetworkCommentLike clk = new NetworkCommentLike();
        clk.setCommentId(20L);
        NetworkBookmark bm = new NetworkBookmark();
        bm.setPostId(10L);
        NetworkTagFollow tf = new NetworkTagFollow();
        tf.setTag("java");
        when(comments.findByAuthorIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(c));
        when(likes.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(lk));
        when(commentLikes.findByUserIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(clk));
        when(bookmarks.findByUserIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(bm));
        when(followRepository.following(1L)).thenReturn(List.of(alice));
        when(tagFollows.findByUserIdOrderByTagAsc(1L)).thenReturn(List.of(tf));
        NetworkDtos.Activity act = service.activity(1L);
        assertThat(act.comments()).hasSize(1);
        assertThat(act.following()).containsExactly("alice");
        assertThat(act.tags()).containsExactly("java");
    }

    @Test
    void editHandlesWindowTextLinkChangeMissionDetailsAndNoOp() {
        NetworkPost p = postEntity(10L, 1L, "Check https://a.test now");
        p.setKind(NetworkPostKind.MISSION);
        p.setPreviewDismissed(true);
        when(posts.findByIdAndAuthorId(10L, 1L)).thenReturn(Optional.of(p));

        // No-op edit (unchanged text, null details) leaves editedAt null
        service.edit(1L, 10L, new NetworkDtos.NewPost("  Check https://a.test now ", null, null, null, null));
        assertThat(p.getEditedAt()).isNull();
        verify(versions, never()).save(any());

        // Text change with changed link resets previewDismissed, saves version, updates details
        NetworkDtos.PostDetails detailsDto = new NetworkDtos.PostDetails("Senior Java", 650, 700, "Paris", 2, null, null, null);
        service.edit(1L, 10L, new NetworkDtos.NewPost("See https://b.test #java", null, detailsDto, null, null));
        assertThat(p.isPreviewDismissed()).isFalse();
        assertThat(p.getEditedAt()).isEqualTo(NOW);
        verify(versions).save(any(NetworkPostVersion.class));
        verify(notices).newMentions("Check https://a.test now", "See https://b.test #java", 1L, 10L, null);

        // Details-only change on MISSION updates editedAt without saving text version
        p.setEditedAt(null);
        NetworkDtos.PostDetails updatedDetails = new NetworkDtos.PostDetails("Lead Java", 700, 750, "Lyon", 3, null, null, null);
        service.edit(1L, 10L, new NetworkDtos.NewPost("See https://b.test #java", null, updatedDetails, null, null));
        assertThat(p.getEditedAt()).isEqualTo(NOW);

        // Expired edit window (> 15 min) rejected
        p.setCreatedAt(LocalDateTime.ofInstant(NOW.minusSeconds(1200), FrenchDates.PARIS));
        assertThatThrownBy(() -> service.edit(1L, 10L, new NetworkDtos.NewPost("late", null, null, null, null)))
            .isInstanceOf(InvalidStateException.class);

        // Preview dismiss/refresh and versions
        service.dismissPreview(1L, 10L);
        service.refreshPreview(1L, 10L);
        verify(previews).dismiss(p);
        verify(previews).fetchCard("https://b.test", 10L);
        verify(previews).applyRefreshed(eq(p), any());

        when(posts.findById(10L)).thenReturn(Optional.of(p));
        NetworkPostVersion v = new NetworkPostVersion();
        v.setText("old");
        when(versions.findByPostIdOrderByCreatedAtDescIdDesc(10L)).thenReturn(List.of(v));
        assertThat(service.versions(1L, 10L)).hasSize(1);
    }

    @Test
    void repostLikeBookmarkSavedDocumentsAndReadableCoverAllBranches() {
        NetworkPost orig = postEntity(10L, 1L, "Original");
        NetworkPost reposted = postEntity(11L, 1L, "Quote");
        reposted.setRepostOfId(10L);
        when(posts.findById(10L)).thenReturn(Optional.of(orig));
        when(posts.findById(11L)).thenReturn(Optional.of(reposted));
        when(posts.findAllById(Set.of(10L))).thenReturn(List.of(orig));

        // Repost of a repost resolves to original
        NetworkDtos.Post r = service.repost(1L, 11L, new NetworkDtos.NewRepost(null));
        assertThat(r.repostOf().id()).isEqualTo(10L);
        assertThat(r.repostOf().available()).isTrue();
        verify(notices).notify(1L, 1L, NetworkNotificationType.REPOST, 10L);

        // Reposts turned off refuses repost
        when(posts.findByIdAndAuthorId(10L, 1L)).thenReturn(Optional.of(orig));
        service.repostsOff(1L, 10L, true);
        assertThatThrownBy(() -> service.repost(1L, 10L, new NetworkDtos.NewRepost("hi")))
            .isInstanceOf(InvalidStateException.class);

        // Repost whose original is in a closed community becomes unavailable, while an open community stays available
        NetworkCommunity priv = new NetworkCommunity();
        priv.setId(50L);
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of(priv));
        orig.setCommunityId(50L);
        var pageWithInaccessibleOrig = service.page(new PageImpl<>(List.of(reposted), PageRequest.of(0, 20), 1), 1L);
        assertThat(pageWithInaccessibleOrig.posts().getFirst().repostOf().available()).isFalse();
        orig.setCommunityId(51L);
        var pageWithOpenCommOrig = service.page(new PageImpl<>(List.of(reposted), PageRequest.of(0, 20), 1), 1L);
        assertThat(pageWithOpenCommOrig.posts().getFirst().repostOf().available()).isTrue();
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of());
        orig.setCommunityId(null);

        // Like: create, update reaction, remove
        when(likes.findByPostIdAndUserId(10L, 1L)).thenReturn(Optional.empty());
        service.like(1L, 10L, NetworkReaction.LIKE);
        verify(likes).save(any(NetworkLike.class));
        NetworkLike existingLike = new NetworkLike();
        existingLike.setPostId(10L);
        existingLike.setUserId(1L);
        existingLike.setReaction(NetworkReaction.LIKE);
        when(likes.findByPostIdAndUserId(10L, 1L)).thenReturn(Optional.of(existingLike));
        service.like(1L, 10L, NetworkReaction.BRAVO);
        assertThat(existingLike.getReaction()).isEqualTo(NetworkReaction.BRAVO);
        service.like(1L, 10L, null);
        verify(likes).delete(existingLike);

        // likers filters blocked members
        NetworkMember blocked = new NetworkMember();
        blocked.setUserId(2L);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        when(likes.likerRows(10L)).thenReturn(List.of(new Object[] {existingLike, alice}, new Object[] {existingLike, blocked}));
        assertThat(service.likers(1L, 10L)).hasSize(1);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());

        // Bookmark save & remove, saved() with/without tag, savedDocuments()
        when(bookmarks.findByUserIdAndPostId(1L, 10L)).thenReturn(Optional.empty());
        service.bookmark(1L, 10L, true);
        verify(bookmarks).save(any(NetworkBookmark.class));
        NetworkBookmark bm = new NetworkBookmark();
        when(bookmarks.findByUserIdAndPostId(1L, 10L)).thenReturn(Optional.of(bm));
        service.bookmark(1L, 10L, false);
        verify(bookmarks).delete(bm);

        when(bookmarks.findReadableSavedTags(eq(1L), anyCollection(), anyCollection())).thenReturn(List.of("java"));
        when(bookmarks.findReadableSavedPosts(eq(1L), anyCollection(), anyCollection(), any()))
            .thenReturn(new PageImpl<>(List.of(orig)));
        assertThat(service.saved(1L, " ", 0).page().posts()).hasSize(1);
        when(bookmarks.findReadableSavedPostsByTag(eq(1L), eq("java"), anyCollection(), anyCollection(), any()))
            .thenReturn(new PageImpl<>(List.of(orig)));
        assertThat(service.saved(1L, "#Java", 0).tags()).containsExactly("java");

        NetworkFile nf = new NetworkFile();
        nf.setPostId(10L);
        when(bookmarks.findReadableSavedDocuments(eq(1L), anyCollection(), anyCollection(), any()))
            .thenReturn(new PageImpl<>(List.of(nf)));
        when(files.view(nf)).thenReturn(new NetworkFileDtos.File(
            1L, dev.swirlit.indezy.model.enums.NetworkFileKind.DOCUMENT, "doc.pdf", "application/pdf", 100L,
            null, null, null, 2, "/f/1", "/p/1"));
        assertThat(service.savedDocuments(1L, 0).documents()).hasSize(1);

        // Admin sees all private communities; readable() rejects closed community / blocked / hidden comments
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of(priv));
        when(admin.isAdmin(1L)).thenReturn(true);
        assertThat(service.closedCommunities(1L)).isEmpty();

        when(admin.isAdmin(1L)).thenReturn(false);
        orig.setCommunityId(50L);
        assertThatThrownBy(() -> service.one(1L, 10L)).isInstanceOf(ResourceNotFoundException.class);
        assertThat(NetworkPostService.tags("#1 #2 #3 #4 #5 #6 #7 #8 #9 #10 #11")).hasSize(NetworkPostService.MAX_TAGS);

        NetworkComment hidden = new NetworkComment();
        hidden.setAuthorId(2L);
        hidden.setHidden(true);
        assertThat(NetworkPostService.visible(orig, hidden, 1L, Set.of())).isTrue();
        assertThat(NetworkPostService.visible(orig, hidden, 3L, Set.of())).isFalse();
        assertThat(NetworkPostService.visible(orig, hidden, 1L, Set.of(2L))).isFalse();
    }

    @Test
    void coversPublishTwoArgRepostOriginalsEditAvailableSavedFiltersAndReadableErrors() {
        // 2-arg publish(userId, text) & community removed member rejection
        assertThat(service.publish(1L, "Released text").text()).isEqualTo("Released text");
        NetworkCommunity comm = new NetworkCommunity();
        comm.setId(9L);
        when(communities.findById(9L)).thenReturn(Optional.of(comm));
        NetworkCommunityMember removed = new NetworkCommunityMember();
        removed.setRemoved(true);
        when(communityMembers.findByCommunityIdAndUserId(9L, 1L)).thenReturn(Optional.of(removed));
        assertThatThrownBy(() -> service.publish(1L, "hi", 9L)).isInstanceOf(InvalidStateException.class);

        // originals(): repost of deleted original, repost of hidden author, and page() hiding closed-community post
        NetworkPost repMissing = postEntity(201L, 1L, "rep1");
        repMissing.setRepostOfId(901L);
        NetworkPost repBlocked = postEntity(202L, 1L, "rep2");
        repBlocked.setRepostOfId(902L);
        NetworkPost blockedOrig = postEntity(902L, 2L, "secret");
        NetworkPost inClosed = postEntity(203L, 1L, "closed");
        inClosed.setCommunityId(50L);
        NetworkCommunity priv = new NetworkCommunity();
        priv.setId(50L);
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of(priv));
        NetworkCommunityMember pendM = new NetworkCommunityMember();
        pendM.setCommunityId(50L);
        pendM.setPending(true);
        when(communityMembers.findByUserIdAndRemovedFalse(1L)).thenReturn(List.of(pendM));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        when(posts.findAllById(Set.of(901L, 902L))).thenReturn(List.of(blockedOrig));
        var paged = service.page(new PageImpl<>(List.of(repMissing, repBlocked, inClosed), PageRequest.of(0, 20), 3), 1L);
        assertThat(paged.posts()).hasSize(2);
        assertThat(paged.posts().get(0).repostOf().available()).isFalse();
        assertThat(paged.posts().get(1).repostOf().available()).isFalse();

        // saved() & savedDocuments() with non-empty hidden & closed filters and null tag
        when(bookmarks.findReadableSavedTags(eq(1L), eq(Set.of(2L)), eq(Set.of(50L)))).thenReturn(List.of());
        when(bookmarks.findReadableSavedPosts(eq(1L), eq(Set.of(2L)), eq(Set.of(50L)), any())).thenReturn(new PageImpl<>(List.of()));
        assertThat(service.saved(1L, null, 0).page().posts()).isEmpty();
        when(bookmarks.findReadableSavedDocuments(eq(1L), eq(Set.of(2L)), eq(Set.of(50L)), any())).thenReturn(new PageImpl<>(List.of()));
        assertThat(service.savedDocuments(1L, 0).documents()).isEmpty();

        // bookmark idempotent when already saved and when removing non-existent; edit AVAILABLE same link & POST with details ignored
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());
        when(communities.findByPrivateCommunityTrue()).thenReturn(List.of());
        NetworkPost avail = postEntity(300L, 1L, "Dispo https://a.test");
        avail.setKind(NetworkPostKind.AVAILABLE);
        avail.setPreviewDismissed(true);
        when(posts.findById(300L)).thenReturn(Optional.of(avail));
        when(posts.findByIdAndAuthorId(300L, 1L)).thenReturn(Optional.of(avail));
        when(bookmarks.findByUserIdAndPostId(1L, 300L)).thenReturn(Optional.of(new NetworkBookmark()));
        service.bookmark(1L, 300L, true);
        when(bookmarks.findByUserIdAndPostId(1L, 300L)).thenReturn(Optional.empty());
        service.bookmark(1L, 300L, false);

        NetworkDtos.PostDetails availDet = new NetworkDtos.PostDetails("Dev", 600, null, "Paris", 2, java.time.LocalDate.of(2026, 11, 1), null, null);
        service.edit(1L, 300L, new NetworkDtos.NewPost("Dispo vite https://a.test", null, availDet, null, null));
        assertThat(avail.isPreviewDismissed()).isTrue();
        // Same details & same text -> no-op
        avail.setEditedAt(null);
        service.edit(1L, 300L, new NetworkDtos.NewPost("Dispo vite https://a.test", null, availDet, null, null));
        assertThat(avail.getEditedAt()).isNull();
        // Plain POST ignores details
        NetworkPost plain = postEntity(301L, 1L, "Plain");
        when(posts.findByIdAndAuthorId(301L, 1L)).thenReturn(Optional.of(plain));
        service.edit(1L, 301L, new NetworkDtos.NewPost("Plain", null, availDet, null, null));
        assertThat(plain.getEditedAt()).isNull();

        // likers skips member whose liveCard is absent; readable rejects inactive author, blocked author, locked author
        NetworkLike lk = new NetworkLike();
        lk.setPostId(300L);
        NetworkMember ghost = new NetworkMember();
        ghost.setUserId(99L);
        when(likes.likerRows(300L)).thenReturn(List.<Object[]>of(new Object[] {lk, ghost}));
        assertThat(service.likers(1L, 300L)).isEmpty();

        NetworkPost byGhost = postEntity(302L, 99L, "Ghost");
        when(posts.findById(302L)).thenReturn(Optional.of(byGhost));
        when(members.findByUserId(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.one(1L, 302L)).isInstanceOf(ResourceNotFoundException.class);
        when(follows.locked(1L)).thenReturn(Set.of(1L));
        assertThatThrownBy(() -> service.one(1L, 300L)).isInstanceOf(ResourceNotFoundException.class);
    }
}
