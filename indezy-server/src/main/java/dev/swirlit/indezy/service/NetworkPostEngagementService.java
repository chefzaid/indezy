package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkBookmark;
import dev.swirlit.indezy.model.NetworkFile;
import dev.swirlit.indezy.model.NetworkLike;
import dev.swirlit.indezy.model.NetworkLinkPreview;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Handles post engagement operations (bookmarks, saved posts/documents, reactions/likers, version history,
 * and link-preview refresh/dismiss) extracted from {@link NetworkPostService}.
 */
final class NetworkPostEngagementService {

    private final NetworkPostService service;

    NetworkPostEngagementService(NetworkPostService service) {
        this.service = service;
    }

    NetworkDtos.Post bookmark(Long userId, Long postId, boolean saved) {
        if (service.limitsService() != null) {
            service.limitsService().notSuspended(userId);
        }
        NetworkPost post = service.readable(userId, postId);
        Optional<NetworkBookmark> existing = service.bookmarksRepo().findByUserIdAndPostId(userId, postId);
        if (saved && existing.isEmpty()) {
            NetworkBookmark bookmark = new NetworkBookmark();
            bookmark.setUserId(userId);
            bookmark.setPostId(postId);
            service.bookmarksRepo().save(bookmark);
        } else if (!saved) {
            existing.ifPresent(service.bookmarksRepo()::delete);
        }
        return service.reread(post, userId);
    }

    NetworkDtos.SavedPosts saved(Long userId, String tag, int page) {
        service.networkService().requireMember(userId);
        Collection<Long> hiddenFilter = hiddenAuthors(userId);
        Collection<Long> closedFilter = closedFilter(userId);
        List<String> tags = service.bookmarksRepo().findReadableSavedTags(userId, hiddenFilter, closedFilter);
        String wanted = tag == null || tag.isBlank() ? null : tag.strip().toLowerCase(Locale.ROOT).replaceFirst("^#", "");
        PageRequest asked = PageRequest.of(Math.max(0, page), NetworkPostService.PAGE_SIZE);
        Page<NetworkPost> found = wanted == null ?
            service.bookmarksRepo().findReadableSavedPosts(userId, hiddenFilter, closedFilter, asked) :
            service.bookmarksRepo().findReadableSavedPostsByTag(userId, wanted, hiddenFilter, closedFilter, asked);
        return new NetworkDtos.SavedPosts(service.page(found, userId), tags);
    }

    NetworkDtos.SavedDocuments savedDocuments(Long userId, int page) {
        service.networkService().requireMember(userId);
        Collection<Long> hiddenFilter = hiddenAuthors(userId);
        Collection<Long> closedFilter = closedFilter(userId);
        PageRequest asked = PageRequest.of(Math.max(0, page), NetworkPostService.PAGE_SIZE);
        Page<NetworkFile> found = service.bookmarksRepo().findReadableSavedDocuments(userId, hiddenFilter, closedFilter, asked);
        List<NetworkDtos.SavedDocument> docs = found.getContent().stream()
            .map(file -> new NetworkDtos.SavedDocument(file.getPostId(), service.filesService().view(file)))
            .toList();
        return new NetworkDtos.SavedDocuments(docs, found.getNumber(), found.hasNext());
    }

    NetworkDtos.Post dismissPreview(Long userId, Long postId, Long version) {
        if (service.limitsService() != null) {
            service.limitsService().notSuspended(userId);
        }
        NetworkPost post = service.ownPost(userId, postId);
        OptimisticLocks.check(NetworkPost.class, postId, version, post.getVersion());
        service.previewsService().dismiss(post);
        service.postsRepo().saveAndFlush(post);
        return service.reread(post, userId);
    }

    NetworkDtos.Post refreshPreview(Long userId, Long postId, Long version) {
        Optional<String> link = service.transactions().read(() -> {
            if (service.limitsService() != null) {
                service.limitsService().notSuspended(userId);
            }
            NetworkPost post = service.ownPost(userId, postId);
            OptimisticLocks.check(NetworkPost.class, postId, version, post.getVersion());
            return NetworkLinkPreviews.firstLink(post.getText());
        });
        Optional<NetworkLinkPreview> card = link.flatMap(url -> service.previewsService().fetchCard(url, postId));
        return service.transactions().write(() -> {
            if (service.limitsService() != null) {
                service.limitsService().notSuspended(userId);
            }
            NetworkPost post = service.ownPost(userId, postId);
            OptimisticLocks.check(NetworkPost.class, postId, version, post.getVersion());
            service.previewsService().applyRefreshed(post, card);
            service.postsRepo().saveAndFlush(post);
            return service.reread(post, userId);
        });
    }

    List<NetworkDtos.PostVersion> versions(Long userId, Long postId) {
        service.readable(userId, postId);
        return service.versionsRepo().findByPostIdOrderByCreatedAtDescIdDesc(postId).stream()
            .map(version -> new NetworkDtos.PostVersion(version.getText(), version.getCreatedAt())).toList();
    }

    NetworkDtos.Post like(Long userId, Long postId, NetworkReaction reaction) {
        if (service.limitsService() != null) {
            service.limitsService().notSuspended(userId);
        }
        NetworkPost post = service.readable(userId, postId);
        Optional<NetworkLike> existing = service.likesRepo().findByPostIdAndUserId(postId, userId);
        if (reaction != null && existing.isEmpty()) {
            NetworkLike like = new NetworkLike();
            like.setPostId(postId);
            like.setUserId(userId);
            like.setReaction(reaction);
            service.likesRepo().save(like);
            service.noticesService().notify(post.getAuthorId(), userId, NetworkNotificationType.LIKE, postId);
        } else if (reaction != null) {
            existing.get().setReaction(reaction);
        } else {
            existing.ifPresent(service.likesRepo()::delete);
        }
        return service.reread(post, userId);
    }

    List<NetworkDtos.Liker> likers(Long userId, Long postId) {
        service.readable(userId, postId);
        Set<Long> blocked = Set.copyOf(service.restrictionsRepo().blockedEitherWay(userId));
        List<Object[]> rows = service.likesRepo().likerRows(postId).stream()
            .filter(row -> !blocked.contains(((NetworkMember) row[1]).getUserId()))
            .toList();
        List<NetworkMember> listed = rows.stream().map(row -> (NetworkMember) row[1]).toList();
        Map<Long, NetworkDtos.MemberCard> cards = service.networkService().liveCards(listed);
        List<NetworkDtos.Liker> result = new ArrayList<>();
        for (Object[] row : rows) {
            NetworkLike like = (NetworkLike) row[0];
            NetworkMember member = (NetworkMember) row[1];
            NetworkDtos.MemberCard card = cards.get(member.getUserId());
            if (card != null) {
                result.add(NetworkDtos.Liker.of(card, like.reactionOrLike()));
            }
        }
        return result;
    }

    private Collection<Long> hiddenAuthors(Long userId) {
        Set<Long> hidden = new HashSet<>(service.restrictionsRepo().blockedEitherWay(userId));
        hidden.addAll(service.followsService().locked(userId));
        return hidden.isEmpty() ? Set.of(-1L) : hidden;
    }

    private Collection<Long> closedFilter(Long userId) {
        Set<Long> closed = service.closedCommunities(userId);
        return closed.isEmpty() ? Set.of(-1L) : closed;
    }
}
