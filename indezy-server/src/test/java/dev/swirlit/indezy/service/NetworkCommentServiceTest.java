package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkComment;
import dev.swirlit.indezy.model.NetworkCommentLike;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.NetworkCommentLikeRepository;
import dev.swirlit.indezy.repository.NetworkCommentRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkCommentServiceTest {

    @Mock
    private NetworkService network;
    @Mock
    private NetworkPostService posts;
    @Mock
    private NetworkPostRepository postRepository;
    @Mock
    private NetworkCommentRepository comments;
    @Mock
    private NetworkCommentLikeRepository likes;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkLimits limits;
    @Mock
    private NetworkSpamFilter spam;
    @Mock
    private NetworkNotificationService notices;

    private NetworkCommentService service;

    @BeforeEach
    void setUp() {
        service = new NetworkCommentService(network, posts, postRepository, comments, likes, restrictions, limits, spam, notices);
    }

    private static NetworkDtos.MemberCard card(String handle) {
        return new NetworkDtos.MemberCard(handle, "A", "B", null, null, List.of(), null, false, null, null, List.of(), false);
    }

    @Test
    void coversReplyParentValidationLikeMissingAuthorBlockedLikesPinAndAnswerEdgeCases() {
        NetworkPost question = new NetworkPost();
        question.setId(10L);
        question.setAuthorId(1L);
        question.setKind(NetworkPostKind.QUESTION);
        when(posts.readable(1L, 10L)).thenReturn(question);

        // Replying to a nested reply (parentId != null) or a comment on another post fails
        NetworkComment nestedReply = new NetworkComment();
        nestedReply.setId(20L);
        nestedReply.setPostId(10L);
        nestedReply.setParentId(19L);
        when(comments.findById(20L)).thenReturn(Optional.of(nestedReply));
        assertThatThrownBy(() -> service.comment(1L, 10L, new NetworkDtos.NewComment("hi", 20L)))
            .isInstanceOf(IllegalArgumentException.class);

        NetworkComment otherPostComment = new NetworkComment();
        otherPostComment.setId(21L);
        otherPostComment.setPostId(99L);
        otherPostComment.setParentId(null);
        when(comments.findById(21L)).thenReturn(Optional.of(otherPostComment));
        assertThatThrownBy(() -> service.comment(1L, 10L, new NetworkDtos.NewComment("hi", 21L)))
            .isInstanceOf(IllegalArgumentException.class);

        // Liking a visible comment whose author left the network (authorCard empty) -> 404
        NetworkComment orphanAuthor = new NetworkComment();
        orphanAuthor.setId(22L);
        orphanAuthor.setPostId(10L);
        orphanAuthor.setAuthorId(5L);
        when(comments.findById(22L)).thenReturn(Optional.of(orphanAuthor));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(99L));
        when(posts.authorCard(5L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.like(1L, 22L, true)).isInstanceOf(ResourceNotFoundException.class);

        // list() excludes likes from blocked members while keeping reader's own likes
        NetworkComment visible = new NetworkComment();
        visible.setId(23L);
        visible.setPostId(10L);
        visible.setAuthorId(2L);
        visible.setText("Useful answer");
        when(comments.findByPostIdOrderByCreatedAtAscIdAsc(10L)).thenReturn(List.of(visible));
        when(posts.authorCards(List.of(2L))).thenReturn(Map.of(2L, Optional.of(card("bob"))));
        NetworkCommentLike blockedLike = new NetworkCommentLike();
        blockedLike.setCommentId(23L);
        blockedLike.setUserId(99L);
        NetworkCommentLike myLike = new NetworkCommentLike();
        myLike.setCommentId(23L);
        myLike.setUserId(1L);
        when(likes.findByPostId(10L)).thenReturn(List.of(blockedLike, myLike));

        List<NetworkDtos.Comment> listed = service.list(1L, 10L);
        assertThat(listed).singleElement().satisfies(c -> {
            assertThat(c.likes()).isEqualTo(1);
            assertThat(c.liked()).isTrue();
        });

        // pin() rejects a reply and a comment from another post
        when(postRepository.findByIdAndAuthorId(10L, 1L)).thenReturn(Optional.of(question));
        assertThatThrownBy(() -> service.pin(1L, 10L, 20L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.pin(1L, 10L, 21L)).isInstanceOf(IllegalArgumentException.class);

        // answer() accepts null (clears answer) and rejects reply or wrong-post comment or non-question
        service.answer(1L, 10L, null);
        assertThat(question.getAnswerCommentId()).isNull();
        assertThatThrownBy(() -> service.answer(1L, 10L, 20L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.answer(1L, 10L, 21L)).isInstanceOf(IllegalArgumentException.class);

        question.setKind(NetworkPostKind.POST);
        assertThatThrownBy(() -> service.answer(1L, 10L, 23L)).isInstanceOf(InvalidStateException.class);
    }
}
