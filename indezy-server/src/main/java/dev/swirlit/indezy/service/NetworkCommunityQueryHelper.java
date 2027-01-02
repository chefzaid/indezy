package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkCommunityDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkPost;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Read-side queries (listing, community page, feed with pinned post, member roster, slug generation) extracted from
 * {@link NetworkCommunityService}.
 */
final class NetworkCommunityQueryHelper {

    private NetworkCommunityQueryHelper() {
    }

    static List<NetworkCommunityDtos.Community> list(NetworkCommunityService service, Long userId, String typed) {
        service.network.requireMember(userId);
        String query = Optional.ofNullable(NetworkPost.fold(typed)).orElse("");
        Map<Long, Integer> sizes = sizes(service);
        Map<Long, NetworkCommunityMember> mine = service.memberships.findByUserIdAndRemovedFalse(userId).stream()
            .collect(Collectors.toMap(NetworkCommunityMember::getCommunityId, membership -> membership));
        return service.communities.findAllByOrderByNameAsc().stream()
            .filter(community -> query.isEmpty() || NetworkPost.fold(community.getName()).contains(query) || community.getSlug().contains(query))
            .map(community -> view(community, sizes.getOrDefault(community.getId(), 0), mine.get(community.getId())))
            .sorted(Comparator.comparing((NetworkCommunityDtos.Community community) -> !community.joined())
                .thenComparing(Comparator.comparingInt(NetworkCommunityDtos.Community::members).reversed()))
            .toList();
    }

    static NetworkCommunityDtos.Page page(NetworkCommunityService service, Long userId, String slug) {
        service.network.requireMember(userId);
        NetworkCommunity community = service.community(slug);
        List<NetworkCommunityMember> in = service.in(community.getId());
        NetworkCommunityMember mine = service.memberships.findByCommunityIdAndUserId(community.getId(), userId).orElse(null);
        List<NetworkCommunityMember> moderating = in.stream().filter(NetworkCommunityMember::isModerator).toList();
        Map<Long, NetworkDtos.MemberCard> moderatorCards = service.network.activeCards(
            moderating.stream().map(NetworkCommunityMember::getUserId).toList());
        List<NetworkDtos.MemberCard> moderators = moderating.stream().map(membership -> moderatorCards.get(membership.getUserId()))
            .filter(Objects::nonNull).toList();
        NetworkCommunityDtos.Community summary = view(community, in.size(), mine);
        boolean administrator = service.admin.isAdmin(userId);
        return new NetworkCommunityDtos.Page(new NetworkCommunityDtos.Community(summary.slug(), summary.name(), summary.description(),
            summary.members(), summary.joined(), summary.moderator() || administrator, summary.privateCommunity(), summary.requested(),
            summary.version()), moderators, Objects.equals(community.getCreatorId(), userId) || administrator, community.getPinnedPostId());
    }

    static NetworkDtos.Posts posts(NetworkCommunityService service, Long userId, String slug, int page, String q) {
        service.network.requireMember(userId);
        NetworkCommunity community = service.community(slug);
        if (!canRead(service, userId, community)) {
            return new NetworkDtos.Posts(List.of(), Math.max(0, page), false);
        }
        List<Long> excluded = new ArrayList<>(service.feed.excluded(userId));
        if (excluded.isEmpty()) {
            excluded.add(-1L);
        }
        String folded = Optional.ofNullable(NetworkPost.fold(q)).orElse("").strip();
        int pageNum = Math.max(0, page);
        if (!folded.isEmpty()) {
            String pattern = "%" + folded.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            return service.postService.page(service.posts.inCommunitySearch(community.getId(), pattern, excluded,
                PageRequest.of(pageNum, NetworkPostService.PAGE_SIZE)), userId);
        }
        NetworkDtos.Posts result = service.postService.page(service.posts.inCommunity(community.getId(), excluded,
            PageRequest.of(pageNum, NetworkPostService.PAGE_SIZE)), userId);
        Long pinnedId = community.getPinnedPostId();
        if (pageNum == 0 && pinnedId != null) {
            Optional<NetworkPost> pinned = service.posts.findById(pinnedId)
                .filter(p -> community.getId().equals(p.getCommunityId()) && !excluded.contains(p.getAuthorId()));
            if (pinned.isPresent()) {
                List<NetworkDtos.Post> pinnedPosts = service.postService.page(new PageImpl<>(List.of(pinned.get())), userId).posts();
                if (!pinnedPosts.isEmpty()) {
                    List<NetworkDtos.Post> reordered = new ArrayList<>();
                    reordered.add(pinnedPosts.getFirst());
                    result.posts().stream().filter(p -> !p.id().equals(pinnedId)).forEach(reordered::add);
                    return new NetworkDtos.Posts(reordered, result.page(), result.more());
                }
            }
        }
        return result;
    }

    static List<NetworkCommunityDtos.CommunityMember> members(NetworkCommunityService service, Long userId, String slug) {
        service.network.requireMember(userId);
        NetworkCommunity community = service.community(slug);
        if (!canRead(service, userId, community)) {
            return List.of();
        }
        Set<Long> blocked = Set.copyOf(service.feed.excluded(userId));
        List<NetworkCommunityMember> listed = service.in(community.getId()).stream()
            .filter(membership -> !blocked.contains(membership.getUserId()))
            .sorted(Comparator.comparing((NetworkCommunityMember membership) -> !membership.isModerator())).toList();
        Map<Long, NetworkDtos.MemberCard> cards = service.network.activeCards(
            listed.stream().map(NetworkCommunityMember::getUserId).toList());
        return listed.stream().filter(membership -> cards.containsKey(membership.getUserId()))
            .map(membership -> new NetworkCommunityDtos.CommunityMember(
                cards.get(membership.getUserId()), membership.isModerator(), membership.getVersion())).toList();
    }

    static boolean canRead(NetworkCommunityService service, Long userId, NetworkCommunity community) {
        if (!community.isPrivate() || service.admin.isAdmin(userId)) {
            return true;
        }
        return service.memberships.findByCommunityIdAndUserId(community.getId(), userId)
            .filter(membership -> !membership.isRemoved() && !membership.isPending())
            .isPresent();
    }

    static Map<Long, Integer> sizes(NetworkCommunityService service) {
        Map<Long, Integer> sizes = new HashMap<>();
        service.memberships.sizes().forEach(row -> sizes.put((Long) row[0], ((Number) row[1]).intValue()));
        return sizes;
    }

    static NetworkCommunityDtos.Community view(NetworkCommunity community, int size, NetworkCommunityMember mine) {
        boolean joined = mine != null && !mine.isRemoved() && !mine.isPending();
        return new NetworkCommunityDtos.Community(community.getSlug(), community.getName(), community.getDescription(), size, joined,
            joined && mine.isModerator(), community.isPrivate(), mine != null && mine.isPending(), community.getVersion());
    }

    static String freeSlug(NetworkCommunityService service, String name) {
        String base = String.join("-", Arrays.stream(Optional.ofNullable(NetworkPost.fold(name)).orElse("").split("[^a-z0-9]++"))
            .filter(word -> !word.isEmpty()).toList());
        base = base.isEmpty() ? "communaute" : base.substring(0, Math.min(40, base.length()));
        base = base.endsWith("-") ? base.substring(0, base.length() - 1) : base;
        String slug = base;
        for (int suffix = 2; service.communities.existsBySlug(slug); suffix++) {
            slug = base + "-" + suffix;
        }
        return slug;
    }
}
