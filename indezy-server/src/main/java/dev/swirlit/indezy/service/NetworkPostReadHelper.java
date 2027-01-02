package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkComment;
import dev.swirlit.indezy.model.NetworkPost;
import org.springframework.data.domain.Page;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Read, visibility, saved-items, version-history and activity query facade extracted from {@link NetworkPostService}.
 */
final class NetworkPostReadHelper {

    private final NetworkPostService service;

    NetworkPostReadHelper(NetworkPostService service) {
        this.service = service;
    }

    NetworkDtos.Posts memberPosts(Long viewerId, String handle, int page) {
        return NetworkPostQueryHelper.memberPosts(service, viewerId, handle, page);
    }

    List<NetworkDtos.Post> export(Long userId) {
        return NetworkPostQueryHelper.export(service, userId);
    }

    NetworkDtos.Activity activity(Long userId) {
        return NetworkPostQueryHelper.activity(service, userId);
    }

    NetworkDtos.Posts page(Page<NetworkPost> found, Long readerId) {
        return service.assembler.page(found, readerId);
    }

    NetworkDtos.Post reread(NetworkPost post, Long readerId) {
        return service.assembler.reread(post, readerId);
    }

    Optional<NetworkDtos.MemberCard> authorCard(Long authorId) {
        return NetworkPostQueryHelper.authorCard(service, authorId);
    }

    Map<Long, Optional<NetworkDtos.MemberCard>> authorCards(Collection<Long> authorIds) {
        return NetworkPostQueryHelper.authorCards(service, authorIds);
    }

    Set<Long> closedCommunities(Long readerId) {
        return NetworkPostQueryHelper.closedCommunities(service, readerId);
    }

    NetworkDtos.SavedPosts saved(Long userId, String tag, int page) {
        return service.engagement.saved(userId, tag, page);
    }

    NetworkDtos.SavedDocuments savedDocuments(Long userId, int page) {
        return service.engagement.savedDocuments(userId, page);
    }

    List<NetworkDtos.PostVersion> versions(Long userId, Long postId) {
        return service.engagement.versions(userId, postId);
    }

    List<NetworkDtos.Liker> likers(Long userId, Long postId) {
        return service.engagement.likers(userId, postId);
    }

    NetworkDtos.Post one(Long userId, Long postId) {
        return reread(readable(userId, postId), userId);
    }

    NetworkPost readable(Long userId, Long postId) {
        return NetworkPostQueryHelper.readable(service, userId, postId);
    }

    /** How many of the comments the reader sees: not hidden (but to the post's author), nor written by a member blocked either way. */
    static int seenComments(NetworkPost post, Long readerId, Set<Long> blocked, List<NetworkComment> postComments) {
        return (int) postComments.stream().filter(comment -> visible(post, comment, readerId, blocked)).count();
    }

    /** Whether the reader sees the comment: not hidden, unless they wrote the post, and not by a member blocked either way. */
    static boolean visible(NetworkPost post, NetworkComment comment, Long readerId, Set<Long> blocked) {
        return !blocked.contains(comment.getAuthorId()) && (!comment.isHidden() || post.getAuthorId().equals(readerId));
    }
}
