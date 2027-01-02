package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkCommunityDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkCommunityServiceTest {

    @Mock private NetworkService network;
    @Mock private NetworkPostService postService;
    @Mock private NetworkFeedService feed;
    @Mock private NetworkCommunityRepository communities;
    @Mock private NetworkCommunityMemberRepository memberships;
    @Mock private NetworkMemberRepository members;
    @Mock private NetworkPostRepository posts;
    @Mock private AdminService admin;
    @Mock private NetworkNotificationService notices;

    private NetworkCommunityService service;
    private NetworkDtos.MemberCard aliceCard;
    private NetworkDtos.MemberCard bobCard;

    @BeforeEach
    void setUp() {
        service = new NetworkCommunityService(
            network, postService, feed, communities, memberships, members, posts, admin, notices);
        aliceCard = new NetworkDtos.MemberCard("alice", "Alice", null, null, null, List.of(), null, false, null, null, List.of(), false);
        bobCard = new NetworkDtos.MemberCard("bob", "Bob", null, null, null, List.of(), null, false, null, null, List.of(), false);

        lenient().when(admin.isAdmin(any())).thenReturn(false);
        lenient().when(feed.excluded(any())).thenReturn(Set.of());
        lenient().when(communities.save(any())).thenAnswer(inv -> {
            NetworkCommunity c = inv.getArgument(0);
            if (c.getId() == null) {
                c.setId(10L);
            }
            return c;
        });
    }

    private static NetworkCommunity community(Long id, String slug, String name, Long creatorId, boolean priv) {
        NetworkCommunity c = new NetworkCommunity();
        c.setId(id);
        c.setSlug(slug);
        c.setName(name);
        c.setCreatorId(creatorId);
        c.setPrivateCommunity(priv);
        return c;
    }

    private static NetworkCommunityMember membership(Long communityId, Long userId, boolean mod, boolean pending, boolean removed) {
        NetworkCommunityMember m = new NetworkCommunityMember();
        m.setCommunityId(communityId);
        m.setUserId(userId);
        m.setModerator(mod);
        m.setPending(pending);
        m.setRemoved(removed);
        return m;
    }

    private static NetworkDtos.Post postDto(Long id, NetworkDtos.MemberCard author) {
        return new NetworkDtos.Post(id, author, "text", List.of(), null, false, 0, false, 0, false, false, false,
            null, 0, false, null, null, null, null, null, List.of(), null, null, List.of(), null, null);
    }

    @Test
    void listCreatePageAndUpdateCoverSlugCollisionsLimitAndOpeningPrivateCommunity() {
        // list sorts joined first then largest, filters by name or slug
        NetworkCommunity c1 = community(1L, "alpha", "Alpha", 1L, false);
        NetworkCommunity c2 = community(2L, "beta-lyon", "Beta", 2L, false);
        NetworkCommunity c3 = community(3L, "gamma", "Gamma", 2L, true);
        when(communities.findAllByOrderByNameAsc()).thenReturn(List.of(c1, c2, c3));
        when(memberships.sizes()).thenReturn(List.of(new Object[] {1L, 2L}, new Object[] {2L, 10L}, new Object[] {3L, 5L}));
        when(memberships.findByUserIdAndRemovedFalse(1L)).thenReturn(List.of(membership(1L, 1L, true, false, false)));

        List<NetworkCommunityDtos.Community> all = service.list(1L, null);
        assertThat(all).extracting(NetworkCommunityDtos.Community::slug).containsExactly("alpha", "beta-lyon", "gamma");
        assertThat(service.list(1L, "lyon")).extracting(NetworkCommunityDtos.Community::slug).containsExactly("beta-lyon");

        // create enforces CREATED_MAX
        when(communities.countByCreatorId(1L)).thenReturn((long) NetworkCommunityService.CREATED_MAX);
        assertThatThrownBy(() -> service.create(1L, new NetworkCommunityDtos.NewCommunity("Too Many", " ", false)))
            .isInstanceOf(InvalidStateException.class);

        // create handles empty-folded name -> "communaute" and slug collision suffix "-2"
        when(communities.countByCreatorId(1L)).thenReturn(0L);
        when(communities.existsBySlug("communaute")).thenReturn(true);
        when(communities.existsBySlug("communaute-2")).thenReturn(false);
        NetworkCommunityDtos.Community created = service.create(1L, new NetworkCommunityDtos.NewCommunity("!!!", "   ", true));
        assertThat(created.slug()).isEqualTo("communaute-2");
        assertThat(created.description()).isNull();
        assertThat(created.privateCommunity()).isTrue();

        // create strips trailing dash at 40-char cutoff
        when(communities.existsBySlug(any())).thenReturn(false);
        String longName = "aaaaaaaaaa bbbbbbbbbb cccccccccc ddddddd eee";
        NetworkCommunityDtos.Community cut = service.create(1L, new NetworkCommunityDtos.NewCommunity(longName, "desc", false));
        assertThat(cut.slug()).doesNotEndWith("-");

        // update opening a private community accepts pending requests and notifies them
        NetworkCommunity priv = community(5L, "secret", "Secret", 1L, true);
        NetworkCommunityMember mod = membership(5L, 1L, true, false, false);
        NetworkCommunityMember waiting = membership(5L, 2L, false, true, false);
        when(communities.findBySlug("secret")).thenReturn(Optional.of(priv));
        when(memberships.findByCommunityIdAndUserId(5L, 1L)).thenReturn(Optional.of(mod));
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(5L)).thenReturn(List.of(mod, waiting));
        when(network.activeCards(anyList())).thenReturn(Map.of(1L, aliceCard));

        NetworkCommunityDtos.Page opened = service.update(1L, "secret", new NetworkCommunityDtos.NewCommunity("Open Now", "hello", false));
        assertThat(opened.community().privateCommunity()).isFalse();
        assertThat(waiting.isPending()).isFalse();
        verify(notices).notifyMany(List.of(2L), 1L, NetworkNotificationType.COMMUNITY_ACCEPTED, null, 5L);
    }

    @Test
    void joinLeavePostsAndPinnedPostSafetyCoverAllBranches() {
        NetworkCommunity priv = community(5L, "secret", "Secret", 1L, true);
        NetworkCommunityMember mod = membership(5L, 1L, true, false, false);
        when(communities.findBySlug("secret")).thenReturn(Optional.of(priv));
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(5L)).thenReturn(List.of(mod));
        when(network.activeCards(anyList())).thenReturn(Map.of(1L, aliceCard));

        // Banned member cannot rejoin
        when(memberships.findByCommunityIdAndUserId(5L, 2L)).thenReturn(Optional.of(membership(5L, 2L, false, false, true)));
        assertThatThrownBy(() -> service.join(2L, "secret")).isInstanceOf(InvalidStateException.class);

        // New joiner on private community creates pending request & notifies moderators in batch
        when(memberships.findByCommunityIdAndUserId(5L, 3L)).thenReturn(Optional.empty());
        service.join(3L, "secret");
        verify(notices).notifyMany(List.of(1L), 3L, NetworkNotificationType.COMMUNITY_REQUEST, null, 5L);

        // Leave promotes earliest remaining member when last moderator leaves
        NetworkCommunityMember bob = membership(5L, 2L, false, false, false);
        when(memberships.findByCommunityIdAndUserId(5L, 1L)).thenReturn(Optional.of(mod));
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(5L)).thenReturn(List.of(bob));
        service.leave(1L, "secret");
        assertThat(bob.isModerator()).isTrue();
        verify(memberships).delete(mod);

        // Non-member cannot read private community posts
        when(memberships.findByCommunityIdAndUserId(5L, 9L)).thenReturn(Optional.empty());
        assertThat(service.posts(9L, "secret", -1).posts()).isEmpty();

        // Admin reads private community with search query escaping wildcards
        when(admin.isAdmin(99L)).thenReturn(true);
        Page<NetworkPost> emptyPage = new PageImpl<>(List.of());
        when(posts.inCommunitySearch(eq(5L), eq("%100\\%\\_a\\\\b%"), eq(List.of(-1L)), any())).thenReturn(emptyPage);
        when(postService.page(eq(emptyPage), eq(99L))).thenReturn(new NetworkDtos.Posts(List.of(), 0, false));
        assertThat(service.posts(99L, "secret", 0, "100%_a\\b").posts()).isEmpty();

        // Pinned post surfaced first on page 0 and deduplicated from feed
        priv.setPinnedPostId(77L);
        NetworkPost pinnedPost = new NetworkPost();
        pinnedPost.setId(77L);
        pinnedPost.setCommunityId(5L);
        pinnedPost.setAuthorId(1L);
        NetworkDtos.Post dto77 = postDto(77L, aliceCard);
        NetworkDtos.Post dto78 = postDto(78L, bobCard);
        when(posts.inCommunity(eq(5L), anyList(), any())).thenReturn(emptyPage);
        when(postService.page(eq(emptyPage), eq(99L))).thenReturn(new NetworkDtos.Posts(List.of(dto78, dto77), 0, false));
        when(posts.findById(77L)).thenReturn(Optional.of(pinnedPost));
        when(postService.page(eq(new PageImpl<>(List.of(pinnedPost))), eq(99L)))
            .thenReturn(new NetworkDtos.Posts(List.of(dto77), 0, false));
        NetworkDtos.Posts withPinned = service.posts(99L, "secret", 0);
        assertThat(withPinned.posts()).extracting(NetworkDtos.Post::id).containsExactly(77L, 78L);

        // Regression: pinned post whose author left returns empty page from postService -> must NOT throw NoSuchElementException
        when(postService.page(eq(new PageImpl<>(List.of(pinnedPost))), eq(99L)))
            .thenReturn(new NetworkDtos.Posts(List.of(), 0, false));
        NetworkDtos.Posts safeFeed = service.posts(99L, "secret", 0);
        assertThat(safeFeed.posts()).extracting(NetworkDtos.Post::id).containsExactly(78L, 77L);
    }

    @Test
    void postPinBanMembersModerationRequestsAndDeleteCoverAllBranches() {
        NetworkCommunity open = community(6L, "java", "Java", 1L, false);
        NetworkCommunityMember creator = membership(6L, 1L, true, false, false);
        NetworkCommunityMember coMod = membership(6L, 2L, true, false, false);
        NetworkCommunityMember regular = membership(6L, 3L, false, false, false);
        NetworkMember bobMember = new NetworkMember();
        bobMember.setUserId(2L);
        bobMember.setHandle("bob");
        NetworkMember carolMember = new NetworkMember();
        carolMember.setUserId(3L);
        carolMember.setHandle("carol");
        NetworkMember creatorMember = new NetworkMember();
        creatorMember.setUserId(1L);
        creatorMember.setHandle("alice");

        when(communities.findBySlug("java")).thenReturn(Optional.of(open));
        when(memberships.findByCommunityIdAndUserId(6L, 1L)).thenReturn(Optional.of(creator));
        when(memberships.findByCommunityIdAndUserId(6L, 2L)).thenReturn(Optional.of(coMod));
        when(memberships.findByCommunityIdAndUserId(6L, 3L)).thenReturn(Optional.of(regular));
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(6L)).thenReturn(List.of(creator, coMod, regular));
        when(network.activeCards(anyList())).thenReturn(Map.of(1L, aliceCard, 2L, bobCard));

        // post() refuses non-members, notifies members when posted
        when(memberships.findByCommunityIdAndUserId(6L, 9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.post(9L, "java", new NetworkCommunityDtos.NewCommunityPost("hi")))
            .isInstanceOf(AccessDeniedException.class);
        when(postService.post(eq(1L), any(), eq(6L))).thenReturn(Optional.of(postDto(50L, aliceCard)));
        assertThat(service.post(1L, "java", new NetworkCommunityDtos.NewCommunityPost("hello"))).isPresent();
        verify(notices).notifyMany(List.of(1L, 2L, 3L), 1L, NetworkNotificationType.COMMUNITY_POST, 50L, 6L);

        // pinPost() validates post belongs to community, supports unpin (null), rejects non-moderator
        assertThatThrownBy(() -> service.pinPost(3L, "java", 50L)).isInstanceOf(AccessDeniedException.class);
        NetworkPost wrongPost = new NetworkPost();
        wrongPost.setId(51L);
        wrongPost.setCommunityId(99L);
        when(posts.findById(51L)).thenReturn(Optional.of(wrongPost));
        assertThatThrownBy(() -> service.pinPost(1L, "java", 51L)).isInstanceOf(ResourceNotFoundException.class);
        NetworkPost rightPost = new NetworkPost();
        rightPost.setId(50L);
        rightPost.setCommunityId(6L);
        when(posts.findById(50L)).thenReturn(Optional.of(rightPost));
        service.pinPost(1L, "java", 50L);
        assertThat(open.getPinnedPostId()).isEqualTo(50L);
        service.pinPost(1L, "java", null);
        assertThat(open.getPinnedPostId()).isNull();

        // members() filters blocked users & sorts moderators first; private non-member sees empty
        when(feed.excluded(1L)).thenReturn(Set.of(3L));
        assertThat(service.members(1L, "java")).hasSize(2);
        open.setPrivateCommunity(true);
        assertThat(service.members(9L, "java")).isEmpty();
        open.setPrivateCommunity(false);

        // removePost() delegates to postService.remove()
        service.removePost(1L, "java", 50L);
        verify(postService).remove(rightPost);

        // removeMember(): co-moderator cannot remove creator or another moderator; creator removes co-mod
        when(members.findByHandle("alice")).thenReturn(Optional.of(creatorMember));
        when(members.findByHandle("bob")).thenReturn(Optional.of(bobMember));
        when(members.findByHandle("carol")).thenReturn(Optional.of(carolMember));
        assertThatThrownBy(() -> service.removeMember(2L, "java", "alice")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.removeMember(2L, "java", "bob")).isInstanceOf(AccessDeniedException.class);
        service.removeMember(1L, "java", "bob");
        assertThat(coMod.isRemoved()).isTrue();
        assertThat(coMod.isModerator()).isFalse();

        // banned() & unban() (including null handle safety)
        when(memberships.findByCommunityIdAndRemovedTrueOrderByUpdatedAtDesc(6L)).thenReturn(List.of(coMod));
        when(members.findByHandle("")).thenReturn(Optional.empty());
        assertThat(service.banned(1L, "java")).hasSize(1);
        assertThatThrownBy(() -> service.unban(1L, "java", null)).isInstanceOf(ResourceNotFoundException.class);
        service.unban(1L, "java", "  BOB ");
        verify(memberships).delete(coMod);

        // setModerator(): non-creator refused, creator self-change refused, promote notifies, demote doesn't
        assertThatThrownBy(() -> service.setModerator(2L, "java", "carol", true)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.setModerator(1L, "java", "alice", false)).isInstanceOf(InvalidStateException.class);
        service.setModerator(1L, "java", "carol", true);
        verify(notices).notify(3L, 1L, NetworkNotificationType.COMMUNITY_MODERATOR, null, 6L);
        service.setModerator(1L, "java", "carol", false);
        assertThat(regular.isModerator()).isFalse();

        // requests() & answer(): accept notifies, decline deletes without notifying
        NetworkCommunityMember wait = membership(6L, 3L, false, true, false);
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(6L)).thenReturn(List.of(creator, wait));
        when(memberships.findByCommunityIdAndUserId(6L, 3L)).thenReturn(Optional.of(wait));
        service.answer(1L, "java", "carol", false);
        verify(memberships).delete(wait);
        verify(notices, never()).notify(eq(3L), eq(1L), eq(NetworkNotificationType.COMMUNITY_ACCEPTED), any(), any());

        // delete(): non-creator refused, creator deletes cleanly
        assertThatThrownBy(() -> service.delete(3L, "java")).isInstanceOf(AccessDeniedException.class);
        service.delete(1L, "java");
        verify(posts).clearCommunity(6L);
        verify(memberships).deleteByCommunityId(6L);
        verify(communities).delete(open);
    }

    @Test
    void coversRemainingAdminJoinLeavePinnedPostAndModerationBranches() {
        NetworkCommunity open = community(6L, "java", "Java Devs", 1L, false);
        NetworkCommunityMember creator = membership(6L, 1L, true, false, false);
        NetworkCommunityMember coMod = membership(6L, 2L, true, false, false);
        NetworkCommunityMember regular = membership(6L, 3L, false, false, false);
        NetworkCommunityMember pendingMem = membership(6L, 4L, false, true, false);
        NetworkCommunityMember removedMod = membership(6L, 5L, true, false, true);
        when(communities.findBySlug("java")).thenReturn(Optional.of(open));
        when(communities.findBySlug("")).thenReturn(Optional.empty());
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(6L))
            .thenReturn(List.of(creator, coMod, regular, pendingMem));
        when(network.activeCards(anyList())).thenReturn(Map.of(1L, aliceCard));

        // community(null) throws NOT_FOUND; list filters by name match and pending/removed views
        assertThatThrownBy(() -> service.page(1L, null)).isInstanceOf(ResourceNotFoundException.class);
        when(communities.findAllByOrderByNameAsc()).thenReturn(List.of(open));
        when(memberships.sizes()).thenReturn(List.of());
        when(memberships.findByUserIdAndRemovedFalse(4L)).thenReturn(List.of(pendingMem));
        List<NetworkCommunityDtos.Community> byName = service.list(4L, "devs");
        assertThat(byName).singleElement().satisfies(c -> {
            assertThat(c.joined()).isFalse();
            assertThat(c.requested()).isTrue();
        });
        assertThat(service.list(4L, "nomatch")).isEmpty();

        // page as admin (non-creator) grants moderator & creator flags; missing mod card filtered
        when(admin.isAdmin(99L)).thenReturn(true);
        when(memberships.findByCommunityIdAndUserId(6L, 99L)).thenReturn(Optional.empty());
        NetworkCommunityDtos.Page adminPage = service.page(99L, "java");
        assertThat(adminPage.community().moderator()).isTrue();
        assertThat(adminPage.creator()).isTrue();
        assertThat(adminPage.moderators()).containsExactly(aliceCard);

        // update with privateCommunity == null and privateCommunity == true; removed moderator refused
        when(memberships.findByCommunityIdAndUserId(6L, 5L)).thenReturn(Optional.of(removedMod));
        assertThatThrownBy(() -> service.update(5L, "java", new NetworkCommunityDtos.NewCommunity("X", null, null)))
            .isInstanceOf(AccessDeniedException.class);
        service.update(99L, "java", new NetworkCommunityDtos.NewCommunity("Java", null, null));
        assertThat(open.isPrivate()).isFalse();
        service.update(99L, "java", new NetworkCommunityDtos.NewCommunity("Java Private", "desc", true));
        assertThat(open.isPrivate()).isTrue();

        // join: open community direct join & already-member idempotent no-op
        open.setPrivateCommunity(false);
        when(memberships.findByCommunityIdAndUserId(6L, 7L)).thenReturn(Optional.empty());
        service.join(7L, "java");
        verify(memberships).saveAndFlush(any(NetworkCommunityMember.class));
        when(memberships.findByCommunityIdAndUserId(6L, 3L)).thenReturn(Optional.of(regular));
        service.join(3L, "java");

        // leave: non-member, removed member, remaining moderator still present, and empty after last leaves
        when(memberships.findByCommunityIdAndUserId(6L, 8L)).thenReturn(Optional.empty());
        service.leave(8L, "java");
        service.leave(5L, "java");
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(6L)).thenReturn(List.of());
        service.leave(3L, "java");
    }

    @Test
    void coversPrivatePinnedPostsUnbanAndAdminModerationBranches() {
        NetworkCommunity open = community(6L, "java", "Java Devs", 1L, true);
        NetworkCommunityMember coMod = membership(6L, 2L, true, false, false);
        NetworkCommunityMember regular = membership(6L, 3L, false, false, false);
        NetworkCommunityMember pendingMem = membership(6L, 4L, false, true, false);
        NetworkCommunityMember removedMod = membership(6L, 5L, true, false, true);
        when(communities.findBySlug("java")).thenReturn(Optional.of(open));
        when(admin.isAdmin(99L)).thenReturn(true);
        when(memberships.findByCommunityIdAndUserId(6L, 3L)).thenReturn(Optional.of(regular));
        when(memberships.findByCommunityIdAndUserId(6L, 5L)).thenReturn(Optional.of(removedMod));
        when(memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(6L)).thenReturn(List.of());
        // posts: private community read by active member vs pending vs removed; non-empty excluded; page 1 skips pinned; wrong/excluded pinned ignored
        open.setPinnedPostId(77L);
        when(memberships.findByCommunityIdAndUserId(6L, 4L)).thenReturn(Optional.of(pendingMem));
        assertThat(service.posts(4L, "java", 0).posts()).isEmpty();
        assertThat(service.posts(5L, "java", 0).posts()).isEmpty();
        when(feed.excluded(3L)).thenReturn(Set.of(88L));
        Page<NetworkPost> emptyPage = new PageImpl<>(List.of());
        when(posts.inCommunity(eq(6L), eq(List.of(88L)), any())).thenReturn(emptyPage);
        when(postService.page(eq(emptyPage), eq(3L))).thenReturn(new NetworkDtos.Posts(List.of(), 1, false));
        assertThat(service.posts(3L, "java", 1).posts()).isEmpty();
        NetworkPost excludedPinned = new NetworkPost();
        excludedPinned.setId(77L);
        excludedPinned.setCommunityId(6L);
        excludedPinned.setAuthorId(88L);
        when(posts.findById(77L)).thenReturn(Optional.of(excludedPinned));
        assertThat(service.posts(3L, "java", 0).posts()).isEmpty();
        NetworkPost otherCommPinned = new NetworkPost();
        otherCommPinned.setId(77L);
        otherCommPinned.setCommunityId(999L);
        otherCommPinned.setAuthorId(1L);
        when(posts.findById(77L)).thenReturn(Optional.of(otherCommPinned));
        assertThat(service.posts(3L, "java", 0).posts()).isEmpty();

        // post: pending/removed rejected, empty postService result sends no notice
        assertThatThrownBy(() -> service.post(4L, "java", new NetworkCommunityDtos.NewCommunityPost("hi")))
            .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.post(5L, "java", new NetworkCommunityDtos.NewCommunityPost("hi")))
            .isInstanceOf(AccessDeniedException.class);
        when(postService.post(eq(3L), any(), eq(6L))).thenReturn(Optional.empty());
        assertThat(service.post(3L, "java", new NetworkCommunityDtos.NewCommunityPost("hi"))).isEmpty();

        // unban non-removed member is a no-op; removePost wrong/missing post; admin removeMember/setModerator/delete; answer accept & errors
        NetworkMember regMember = new NetworkMember();
        regMember.setUserId(3L);
        regMember.setHandle("carol");
        NetworkMember modMember = new NetworkMember();
        modMember.setUserId(2L);
        modMember.setHandle("bob");
        NetworkMember pendMember = new NetworkMember();
        pendMember.setUserId(4L);
        pendMember.setHandle("dan");
        NetworkMember remMember = new NetworkMember();
        remMember.setUserId(5L);
        remMember.setHandle("eve");
        when(members.findByHandle("carol")).thenReturn(Optional.of(regMember));
        when(members.findByHandle("bob")).thenReturn(Optional.of(modMember));
        when(members.findByHandle("dan")).thenReturn(Optional.of(pendMember));
        when(members.findByHandle("eve")).thenReturn(Optional.of(remMember));
        when(members.findByHandle("")).thenReturn(Optional.empty());
        when(memberships.findByCommunityIdAndRemovedTrueOrderByUpdatedAtDesc(6L)).thenReturn(List.of());
        service.unban(99L, "java", "carol");

        when(posts.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.removePost(99L, "java", 404L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.removeMember(99L, "java", null)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.removeMember(99L, "java", "dan")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.removeMember(99L, "java", "eve")).isInstanceOf(ResourceNotFoundException.class);

        // Leading punctuation produces empty word before filtering in freeSlug()
        when(communities.existsBySlug("java-lead")).thenReturn(false);
        assertThat(service.create(1L, new NetworkCommunityDtos.NewCommunity("!Java Lead", null, false)).slug()).isEqualTo("java-lead");
        when(memberships.findByCommunityIdAndUserId(6L, 99L)).thenReturn(Optional.empty());
        when(memberships.findByCommunityIdAndUserId(6L, 2L)).thenReturn(Optional.of(coMod));
        service.removeMember(99L, "java", "bob");
        assertThat(coMod.isRemoved()).isTrue();
        service.setModerator(99L, "java", "carol", false);
        assertThatThrownBy(() -> service.answer(99L, "java", null, true)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.answer(99L, "java", "carol", true)).isInstanceOf(ResourceNotFoundException.class);
        service.answer(99L, "java", "dan", true);
        assertThat(pendingMem.isPending()).isFalse();
        verify(notices).notify(4L, 99L, NetworkNotificationType.COMMUNITY_ACCEPTED, null, 6L);
        service.delete(99L, "java");
        verify(communities).delete(open);
    }
}
