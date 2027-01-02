package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkCommunityDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * The member network's communities (see docs/features.md#member-network): any member creates one, joined at will, with its
 * own feed; its creator moderates it and names co-moderators, who remove posts and members; the administrators moderate
 * every community, keeping the last word (decided on 2026-11-20, TODO.md **Member network audience**).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkCommunityService {

    static final String NOT_FOUND = "No such community";
    /** How many communities a member creates at most. */
    static final int CREATED_MAX = 10;

    final NetworkService network;
    final NetworkPostService postService;
    final NetworkFeedService feed;
    final NetworkCommunityRepository communities;
    final NetworkCommunityMemberRepository memberships;
    final NetworkMemberRepository members;
    final NetworkPostRepository posts;
    final AdminService admin;
    final NetworkNotificationService notices;
    private NetworkLimits limits;
    dev.swirlit.indezy.repository.NetworkNotificationRepository notificationRepository;
    dev.swirlit.indezy.repository.NetworkHeldRepository held;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLimits(NetworkLimits networkLimits) {
        this.limits = networkLimits;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNotificationRepository(dev.swirlit.indezy.repository.NetworkNotificationRepository repo) {
        this.notificationRepository = repo;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setHeld(dev.swirlit.indezy.repository.NetworkHeldRepository repo) {
        this.held = repo;
    }

    /** The communities, those the reader is in first, then the largest; those whose name holds what was typed when asked. */
    @Transactional(readOnly = true)
    public List<NetworkCommunityDtos.Community> list(Long userId, String typed) {
        return NetworkCommunityQueryHelper.list(this, userId, typed);
    }

    /**
     * Creates a community, its creator in it as its moderator; tried once more when another community took the same
     * address at the same moment, the next free one then taken.
     */
    @RetriedOnRace
    @Transactional
    public NetworkCommunityDtos.Community create(Long userId, NetworkCommunityDtos.NewCommunity request) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        if (communities.countByCreatorId(userId) >= CREATED_MAX) {
            throw new InvalidStateException("A member creates " + CREATED_MAX + " communities at most");
        }
        NetworkCommunity community = new NetworkCommunity();
        community.setName(request.name().strip());
        community.setDescription(blankToNull(request.description()));
        community.setSlug(freeSlug(community.getName()));
        community.setPrivateCommunity(Boolean.TRUE.equals(request.privateCommunity()));
        community.setCreatorId(userId);
        communities.save(community);
        NetworkCommunityMember creator = membership(community.getId(), userId);
        creator.setModerator(true);
        memberships.save(creator);
        log.info("Member {} created community {}", userId, community.getId());
        return view(community, 1, creator);
    }

    /** A community's page: the community, its moderators, and whether the reader created it (or administers the network). */
    @Transactional(readOnly = true)
    public NetworkCommunityDtos.Page page(Long userId, String slug) {
        return NetworkCommunityQueryHelper.page(this, userId, slug);
    }

    /** Changes a community's name and description: its moderators. */
    @Transactional
    public NetworkCommunityDtos.Page update(Long userId, String slug, NetworkCommunityDtos.NewCommunity request) {
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkCommunity community = moderated(userId, slug);
        OptimisticLocks.check(community, request.version());
        community.setName(request.name().strip());
        community.setDescription(blankToNull(request.description()));
        if (request.privateCommunity() != null) {
            community.setPrivateCommunity(request.privateCommunity());
            if (!request.privateCommunity()) {
                // Opened: every request waiting is let in as one batch.
                List<NetworkCommunityMember> waiting = pending(community.getId());
                if (!waiting.isEmpty()) {
                    waiting.forEach(member -> member.setPending(false));
                    memberships.saveAllAndFlush(waiting);
                    notices.notifyMany(
                        waiting.stream().map(NetworkCommunityMember::getUserId).toList(),
                        userId, NetworkNotificationType.COMMUNITY_ACCEPTED, null, community.getId());
                }
            }
        }
        communities.saveAndFlush(community);
        return page(userId, slug);
    }

    /**
     * Joins a community, or asks to join a private one; one its moderators removed the member from refuses them (409).
     * Joined at the same moment by another of the member's requests (a double click), it is tried once more and kept once.
     */
    @RetriedOnRace
    @Transactional
    public NetworkCommunityDtos.Page join(Long userId, String slug) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkCommunity community = community(slug);
        Optional<NetworkCommunityMember> known = memberships.findByCommunityIdAndUserId(community.getId(), userId);
        if (known.filter(NetworkCommunityMember::isRemoved).isPresent()) {
            throw new InvalidStateException("The moderators removed this member from the community");
        }
        if (known.isEmpty()) {
            NetworkCommunityMember joining = membership(community.getId(), userId);
            if (community.isPrivate()) {
                // A private community: a request, told to its moderators.
                joining.setPending(true);
                List<Long> moderatorIds = in(community.getId()).stream()
                    .filter(NetworkCommunityMember::isModerator)
                    .map(NetworkCommunityMember::getUserId)
                    .toList();
                if (!moderatorIds.isEmpty()) {
                    notices.notifyMany(moderatorIds, userId, NetworkNotificationType.COMMUNITY_REQUEST, null, community.getId());
                }
            }
            memberships.saveAndFlush(joining);
        }
        return page(userId, slug);
    }

    /** Leaves a community, or withdraws a request to join it; when its last moderator leaves, its earliest member moderates it. */
    @Transactional
    public NetworkCommunityDtos.Page leave(Long userId, String slug) {
        network.requireMember(userId);
        requireNotSuspended(userId);
        NetworkCommunity community = community(slug);
        memberships.findByCommunityIdAndUserId(community.getId(), userId).filter(membership -> !membership.isRemoved())
            .ifPresent(memberships::delete);
        memberships.flush();
        List<NetworkCommunityMember> left = in(community.getId());
        if (!left.isEmpty() && left.stream().noneMatch(NetworkCommunityMember::isModerator)) {
            left.getFirst().setModerator(true);
            memberships.saveAndFlush(left.getFirst());
        }
        return page(userId, slug);
    }

    /**
     * A community's posts, the newest first, 20 a page: an open community's to every member, a private one's to its members
     * (and the administrators), those muted or blocked either way aside. Optionally filtered by {@code q}; on page 0 with
     * no query, any pinned post is surfaced first.
     */
    @Transactional(readOnly = true)
    public NetworkDtos.Posts posts(Long userId, String slug, int page) {
        return posts(userId, slug, page, "");
    }

    @Transactional(readOnly = true)
    public NetworkDtos.Posts posts(Long userId, String slug, int page, String q) {
        return NetworkCommunityQueryHelper.posts(this, userId, slug, page, q);
    }

    /** Posts in a community, for its members, supporting full feed composer features (files, polls, kinds, mentions). */
    @Transactional
    public Optional<NetworkDtos.Post> post(Long userId, String slug, NetworkCommunityDtos.NewCommunityPost request) {
        return post(userId, slug, new NetworkDtos.NewPost(request.text()));
    }

    /** Posts in a community with full composer parity (files, polls, post kinds, @mentions, details). */
    @Transactional
    public Optional<NetworkDtos.Post> post(Long userId, String slug, NetworkDtos.NewPost request) {
        network.requireMember(userId);
        NetworkCommunity community = community(slug);
        memberships.findByCommunityIdAndUserId(community.getId(), userId).filter(membership -> !membership.isRemoved() && !membership.isPending())
            .orElseThrow(() -> new AccessDeniedException("Only its members post in a community"));
        Optional<NetworkDtos.Post> posted = postService.post(userId, request, community.getId());
        posted.ifPresent(post ->
            // Its members are told, as they choose in Profile → Network.
            notices.notifyMany(in(community.getId()).stream().map(NetworkCommunityMember::getUserId).toList(),
                userId, NetworkNotificationType.COMMUNITY_POST, post.id(), community.getId()));
        return posted;
    }

    /** Pins or unpins a post in a community (moderators or admins only). */
    @Transactional
    public NetworkCommunityDtos.Page pinPost(Long userId, String slug, Long postId) {
        return pinPost(userId, slug, postId, null);
    }

    /** Pins or unpins a post in a community, enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkCommunityDtos.Page pinPost(Long userId, String slug, Long postId, Long version) {
        return NetworkCommunityModerationHelper.pinPost(this, userId, slug, postId, version);
    }

    /** Lists members banned/removed from a community (moderators or admins only). */
    @Transactional(readOnly = true)
    public List<NetworkDtos.MemberCard> banned(Long userId, String slug) {
        return NetworkCommunityModerationHelper.banned(this, userId, slug);
    }

    /** Unbans a previously removed member so they can rejoin the community (moderators or admins only). */
    @Transactional
    public List<NetworkDtos.MemberCard> unban(Long userId, String slug, String handle) {
        return NetworkCommunityModerationHelper.unban(this, userId, slug, handle);
    }

    /** The members of a community, its moderators first; empty for non-members of a private community. */
    @Transactional(readOnly = true)
    public List<NetworkCommunityDtos.CommunityMember> members(Long userId, String slug) {
        return NetworkCommunityQueryHelper.members(this, userId, slug);
    }

    /** Removes a post from a community, deleting it: its moderators or the administrators. */
    @Transactional
    public void removePost(Long userId, String slug, Long postId) {
        NetworkCommunityModerationHelper.removePost(this, userId, slug, postId);
    }

    /** Removes a member from a community, who cannot join it again; never its creator, and a moderator only by the creator. */
    @Transactional
    public void removeMember(Long userId, String slug, String handle) {
        removeMember(userId, slug, handle, null);
    }

    /** Removes a member from a community, enforcing an optional optimistic-lock version on the target membership. */
    @Transactional
    public void removeMember(Long userId, String slug, String handle, Long version) {
        NetworkCommunityModerationHelper.removeMember(this, userId, slug, handle, version);
    }

    /** Names a member a co-moderator, or no longer: the creator or the administrators. */
    @Transactional
    public List<NetworkCommunityDtos.CommunityMember> setModerator(Long userId, String slug, String handle, boolean moderator) {
        return setModerator(userId, slug, handle, moderator, null);
    }

    /** Names a member a co-moderator, enforcing an optional optimistic-lock version on the membership row. */
    @Transactional
    public List<NetworkCommunityDtos.CommunityMember> setModerator(Long userId, String slug, String handle, boolean moderator, Long version) {
        network.requireMember(userId);
        return NetworkCommunityModerationHelper.setModerator(this, userId, slug, handle, moderator, version);
    }

    /** Deletes a community: its creator or the administrators; its posts stay, as plain posts, and its members go. */
    @Transactional
    public void delete(Long userId, String slug) {
        delete(userId, slug, null);
    }

    /** Deletes a community with optional optimistic-lock version check. */
    @Transactional
    public void delete(Long userId, String slug, Long version) {
        network.requireMember(userId);
        NetworkCommunityModerationHelper.delete(this, userId, slug, version);
    }

    NetworkCommunity community(String slug) {
        return communities.findBySlug(Optional.ofNullable(slug).orElse("")).orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
    }

    /** The community, when the reader moderates it (or is an administrator); otherwise refused. */
    NetworkCommunity moderated(Long userId, String slug) {
        network.requireMember(userId);
        NetworkCommunity community = community(slug);
        boolean moderator = memberships.findByCommunityIdAndUserId(community.getId(), userId)
            .filter(membership -> membership.isModerator() && !membership.isRemoved()).isPresent();
        if (!moderator && !admin.isAdmin(userId)) {
            throw new AccessDeniedException("Only its moderators moderate a community");
        }
        return community;
    }

    NetworkCommunityMember target(NetworkCommunity community, String handle) {
        NetworkMember member = members.findByHandle(Optional.ofNullable(handle).orElse(""))
            .orElseThrow(() -> new ResourceNotFoundException(NetworkService.NOT_FOUND));
        return memberships.findByCommunityIdAndUserId(community.getId(), member.getUserId())
            .filter(membership -> !membership.isRemoved() && !membership.isPending())
            .orElseThrow(() -> new ResourceNotFoundException(NetworkService.NOT_FOUND));
    }

    /** The members in a community: neither removed nor waiting for an answer, the earliest first. */
    List<NetworkCommunityMember> in(Long communityId) {
        return memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(communityId).stream().filter(membership -> !membership.isPending())
            .toList();
    }

    /** The requests to join a community waiting for an answer, the earliest first. */
    List<NetworkCommunityMember> pending(Long communityId) {
        return memberships.findByCommunityIdAndRemovedFalseOrderByCreatedAtAsc(communityId).stream().filter(NetworkCommunityMember::isPending)
            .toList();
    }

    /** The members waiting to join a private community: its moderators. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.MemberCard> requests(Long userId, String slug) {
        return NetworkCommunityModerationHelper.requests(this, userId, slug);
    }

    /** Lets a member into a private community, who is told, or declines (untold): its moderators. */
    @Transactional
    public List<NetworkDtos.MemberCard> answer(Long userId, String slug, String handle, boolean accepted) {
        return answer(userId, slug, handle, accepted, null);
    }

    /** Lets a member into a private community or declines, enforcing an optional optimistic-lock version. */
    @Transactional
    public List<NetworkDtos.MemberCard> answer(Long userId, String slug, String handle, boolean accepted, Long version) {
        return NetworkCommunityModerationHelper.answer(this, userId, slug, handle, accepted, version);
    }

    void requireNotSuspended(Long userId) {
        if (limits != null && !admin.isAdmin(userId)) {
            limits.notSuspended(userId);
        }
    }

    private NetworkCommunityMember membership(Long communityId, Long userId) {
        NetworkCommunityMember membership = new NetworkCommunityMember();
        membership.setCommunityId(communityId);
        membership.setUserId(userId);
        return membership;
    }

    private static NetworkCommunityDtos.Community view(NetworkCommunity community, int size, NetworkCommunityMember mine) {
        return NetworkCommunityQueryHelper.view(community, size, mine);
    }

    /** A slug from the name ("Kafka à Lyon" reads "kafka-a-lyon"), made unique with a number when taken. */
    private String freeSlug(String name) {
        return NetworkCommunityQueryHelper.freeSlug(this, name);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
