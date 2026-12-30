package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.model.NetworkBookmark;
import dev.swirlit.indezy.model.NetworkComment;
import dev.swirlit.indezy.model.NetworkLike;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import org.springframework.data.domain.Page;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Batch-hydrates {@link NetworkPost} pages and single-post snapshots (author cards, reactions, visible comments,
 * bookmarks, repost originals/counts, polls, mission takes, files, and community labels) for {@link NetworkPostService}.
 */
final class NetworkPostPageAssembler {

    /** What a post shows its reader beyond itself: the comments they see, whether they saved it, its original and reposts. */
    record Seen(int comments, boolean bookmarked, NetworkDtos.Original original, int reposts, NetworkDtos.Poll poll,
                NetworkDtos.Taken taken, List<NetworkFileDtos.File> files, NetworkDtos.CommunityRef community) {

        static final Seen NOTHING = new Seen(0, false, null, 0, null, null, List.of(), null);
    }

    private final NetworkPostService owner;

    NetworkPostPageAssembler(NetworkPostService owner) {
        this.owner = owner;
    }

    NetworkDtos.Posts page(Page<NetworkPost> found, Long readerId) {
        if (found.getContent().isEmpty()) {
            return new NetworkDtos.Posts(List.of(), found.getNumber(), found.hasNext());
        }
        Map<Long, Optional<NetworkDtos.MemberCard>> cards = owner.authorCards(
            found.getContent().stream().map(NetworkPost::getAuthorId).toList());
        List<Long> ids = found.getContent().stream().map(NetworkPost::getId).toList();
        Map<Long, List<NetworkLike>> liked = owner.likesRepo().findByPostIdIn(ids).stream()
            .collect(Collectors.groupingBy(NetworkLike::getPostId));
        Map<Long, List<NetworkComment>> commented = owner.commentsRepo().findByPostIdIn(ids).stream()
            .collect(Collectors.groupingBy(NetworkComment::getPostId));
        Set<Long> blocked = Set.copyOf(owner.restrictionsRepo().blockedEitherWay(readerId));
        Set<Long> saved = owner.bookmarksRepo().findByUserIdAndPostIdIn(readerId, ids).stream()
            .map(NetworkBookmark::getPostId).collect(Collectors.toSet());
        Set<Long> unseen = new HashSet<>(blocked);
        unseen.addAll(owner.followsService().locked(readerId));
        Set<Long> closed = owner.closedCommunities(readerId);
        Map<Long, NetworkDtos.Original> originals = originals(found.getContent(), unseen, closed);
        Map<Long, Integer> reposts = repostCounts(ids);
        Map<Long, NetworkDtos.Poll> pollViews = owner.pollsHelper().views(found.getContent(), readerId);
        Map<Long, NetworkDtos.Taken> taken = owner.missionTakesHelper().views(found.getContent(), readerId);
        Map<Long, List<NetworkFileDtos.File>> carried = owner.filesService().forPosts(ids);
        Set<Long> communityIds = found.getContent().stream()
            .map(NetworkPost::getCommunityId).filter(Objects::nonNull).filter(id -> !closed.contains(id))
            .collect(Collectors.toSet());
        Map<Long, NetworkDtos.CommunityRef> places = new HashMap<>();
        if (!communityIds.isEmpty()) {
            owner.communitiesRepo().findAllById(communityIds).forEach(community ->
                places.put(community.getId(), new NetworkDtos.CommunityRef(community.getSlug(), community.getName())));
        }
        List<NetworkDtos.Post> shown = found.getContent().stream()
            .filter(post -> post.getCommunityId() == null || !closed.contains(post.getCommunityId()))
            .map(post -> cards.computeIfAbsent(post.getAuthorId(), owner::authorCard)
                .map(card -> toDto(post, card, readerId, liked.getOrDefault(post.getId(), List.of()),
                    new Seen(NetworkPostService.seenComments(post, readerId, blocked, commented.getOrDefault(post.getId(), List.of())),
                        saved.contains(post.getId()), originals.get(post.getId()), reposts.getOrDefault(post.getId(), 0),
                        pollViews.get(post.getId()), taken.get(post.getId()), carried.getOrDefault(post.getId(), List.of()),
                        post.getCommunityId() == null ? null : places.get(post.getCommunityId())))))
            .flatMap(Optional::stream).toList();
        return new NetworkDtos.Posts(shown, found.getNumber(), found.hasNext());
    }

    /** A single post as the reader now reads it. */
    NetworkDtos.Post reread(NetworkPost post, Long readerId) {
        Set<Long> blocked = Set.copyOf(owner.restrictionsRepo().blockedEitherWay(readerId));
        Set<Long> unseen = new HashSet<>(blocked);
        unseen.addAll(owner.followsService().locked(readerId));
        Set<Long> closed = owner.closedCommunities(readerId);
        return toDto(post, owner.authorCard(post.getAuthorId()).orElseThrow(), readerId,
            owner.likesRepo().findByPostIdIn(List.of(post.getId())),
            new Seen(NetworkPostService.seenComments(post, readerId, blocked, owner.commentsRepo().findByPostIdIn(List.of(post.getId()))),
                owner.bookmarksRepo().findByUserIdAndPostId(readerId, post.getId()).isPresent(),
                originals(List.of(post), unseen, closed).get(post.getId()),
                repostCounts(List.of(post.getId())).getOrDefault(post.getId(), 0),
                owner.pollsHelper().views(List.of(post), readerId).get(post.getId()),
                owner.missionTakesHelper().views(List.of(post), readerId).get(post.getId()),
                owner.filesService().forPosts(List.of(post.getId())).getOrDefault(post.getId(), List.of()),
                communityRef(post.getCommunityId())));
    }

    NetworkDtos.CommunityRef communityRef(Long communityId) {
        return communityId == null ? null : owner.communitiesRepo().findById(communityId)
            .map(community -> new NetworkDtos.CommunityRef(community.getSlug(), community.getName())).orElse(null);
    }

    static NetworkDtos.Post toDto(NetworkPost post, NetworkDtos.MemberCard author, Long readerId, List<NetworkLike> postLikes,
                                  Seen seen) {
        return new NetworkDtos.Post(post.getId(), author, post.getText(), List.copyOf(post.getTags()), post.getCreatedAt(),
            post.getAuthorId().equals(readerId), postLikes.size(), postLikes.stream().anyMatch(like -> like.getUserId().equals(readerId)),
            seen.comments(), post.isCommentsClosed(), post.getEditedAt() != null, seen.bookmarked(), seen.original(), seen.reposts(),
            post.isRepostsOff(), post.getKind(), NetworkPostKinds.toDto(post.getDetails()), post.getAnswerCommentId(), seen.poll(),
            seen.taken(), reactions(postLikes), postLikes.stream().filter(like -> like.getUserId().equals(readerId))
            .map(NetworkLike::reactionOrLike).findFirst().orElse(null), NetworkLinkPreviews.view(post.getPreview()), seen.files(),
            seen.community(), post.getVersion());
    }

    /** How many members reacted each way, the most frequent first. */
    private static List<NetworkDtos.ReactionCount> reactions(List<NetworkLike> postLikes) {
        Map<NetworkReaction, Long> counted = postLikes.stream()
            .collect(Collectors.groupingBy(NetworkLike::reactionOrLike, () -> new EnumMap<>(NetworkReaction.class), Collectors.counting()));
        return counted.entrySet().stream().sorted(Map.Entry.<NetworkReaction, Long>comparingByValue().reversed())
            .map(entry -> new NetworkDtos.ReactionCount(entry.getKey(), entry.getValue().intValue())).toList();
    }

    /** The originals of the reposts among these posts, as the reader can read them, by the reposts' ids. */
    private Map<Long, NetworkDtos.Original> originals(List<NetworkPost> shown, Set<Long> hiddenAuthors, Set<Long> closedCommunities) {
        Set<Long> ids = shown.stream().map(NetworkPost::getRepostOfId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, NetworkPost> found = owner.postsRepo().findAllById(ids).stream()
            .collect(Collectors.toMap(NetworkPost::getId, post -> post));
        List<Long> readableOriginalIds = found.values().stream()
            .filter(post -> !hiddenAuthors.contains(post.getAuthorId()) &&
                (post.getCommunityId() == null || !closedCommunities.contains(post.getCommunityId())))
            .map(NetworkPost::getId).toList();
        Map<Long, List<NetworkFileDtos.File>> originalFiles = readableOriginalIds.isEmpty() ? Map.of() :
            owner.filesService().forPosts(readableOriginalIds);
        Map<Long, Optional<NetworkDtos.MemberCard>> authors = owner.authorCards(found.values().stream()
            .filter(post -> post.getCommunityId() == null || !closedCommunities.contains(post.getCommunityId()))
            .map(NetworkPost::getAuthorId)
            .filter(authorId -> !hiddenAuthors.contains(authorId)).toList());
        Map<Long, NetworkDtos.Original> originals = new HashMap<>();
        for (NetworkPost post : shown) {
            if (post.getRepostOfId() != null) {
                NetworkPost original = found.get(post.getRepostOfId());
                boolean inaccessible = original == null ||
                    hiddenAuthors.contains(original.getAuthorId()) ||
                    (original.getCommunityId() != null && closedCommunities.contains(original.getCommunityId()));
                Optional<NetworkDtos.MemberCard> author = inaccessible ? Optional.empty() :
                    authors.getOrDefault(original.getAuthorId(), Optional.empty());
                List<NetworkFileDtos.File> attached = original == null ? List.of() : originalFiles.getOrDefault(original.getId(), List.of());
                List<String> fileNames = attached.stream().map(NetworkFileDtos.File::name).toList();
                originals.put(post.getId(), author.map(card -> new NetworkDtos.Original(original.getId(), card, original.getText(),
                    original.getCreatedAt(), true, original.getKind(), attached.size(), fileNames))
                    .orElseGet(() -> new NetworkDtos.Original(post.getRepostOfId(), null, null, null, false)));
            }
        }
        return originals;
    }

    /** How many reposts each of these posts has. */
    private Map<Long, Integer> repostCounts(Collection<Long> ids) {
        return owner.postsRepo().findByRepostOfIdIn(ids).stream()
            .collect(Collectors.groupingBy(NetworkPost::getRepostOfId, Collectors.summingInt(post -> 1)));
    }
}
