package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.model.NetworkPostVersion;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkPostVersionRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Package-private helpers for post editing, versioning, tag extraction, and repost building. */
final class NetworkPostLifecycleHelper {

    private NetworkPostLifecycleHelper() {
    }

    record EditDeps(Duration editWindow, Clock clock, NetworkPostVersionRepository versions,
                    NetworkLinkPreviews previews, NetworkNotificationService notices,
                    NetworkPostRepository posts) {
    }

    static void applyEdit(NetworkPost post, Long userId, NetworkDtos.NewPost request, EditDeps deps) {
        OptimisticLocks.check(post, request.version());
        if (post.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().plus(deps.editWindow()).isBefore(deps.clock().instant())) {
            throw new InvalidStateException("A post can only be edited in the 15 minutes after it is posted");
        }
        String previousText = post.getText();
        String text = request.text().strip();
        boolean textChanged = !text.equals(previousText);
        boolean detailsChanged = false;
        NetworkPostDetails updatedDetails = null;
        if (request.details() != null && (post.getKind() == NetworkPostKind.MISSION || post.getKind() == NetworkPostKind.AVAILABLE)) {
            updatedDetails = NetworkPostKinds.details(post.getKind(), request.details());
            detailsChanged = !Objects.equals(NetworkPostKinds.toDto(post.getDetails()), NetworkPostKinds.toDto(updatedDetails));
        }
        if (textChanged || detailsChanged) {
            if (textChanged) {
                NetworkPostVersion version = new NetworkPostVersion();
                version.setPostId(post.getId());
                version.setText(previousText);
                deps.versions().save(version);
                boolean linkChanged = !NetworkLinkPreviews.firstLink(previousText).equals(NetworkLinkPreviews.firstLink(text));
                post.setText(text);
                post.setTags(tags(text, NetworkPostService.TAG, NetworkPostService.MAX_TAGS));
                if (linkChanged) {
                    post.setPreviewDismissed(false);
                }
                deps.previews().refresh(post);
                deps.notices().newMentions(previousText, text, userId, post.getId(), post.getCommunityId());
            }
            if (detailsChanged) {
                post.setDetails(updatedDetails);
            }
            post.setEditedAt(deps.clock().instant());
            deps.posts().saveAndFlush(post);
        }
    }

    static Set<String> tags(String text, Pattern tagPattern, int maxTags) {
        Set<String> tags = new LinkedHashSet<>();
        Matcher matcher = tagPattern.matcher(text);
        while (matcher.find() && tags.size() < maxTags) {
            tags.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
        return tags;
    }
}
