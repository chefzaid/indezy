package dev.swirlit.indezy.service;

import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.NetworkPollVote;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkPollServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");

    @Mock
    private NetworkPostService posts;
    @Mock
    private NetworkPollVoteRepository votes;

    private NetworkPollService service;

    @BeforeEach
    void setUp() {
        service = new NetworkPollService(posts, votes, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void coversVoteRetractAndCloseEarlyAcrossAllValidAndInvalidStates() {
        NetworkPost nonPoll = new NetworkPost();
        nonPoll.setId(1L);
        nonPoll.setKind(NetworkPostKind.POST);
        when(posts.readable(10L, 1L)).thenReturn(nonPoll);
        when(posts.ownPost(10L, 1L)).thenReturn(nonPoll);

        assertThatThrownBy(() -> service.vote(10L, 1L, 0)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.retractVote(10L, 1L)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.closeEarly(10L, 1L)).isInstanceOf(InvalidStateException.class);

        NetworkPost closed = new NetworkPost();
        closed.setId(2L);
        closed.setKind(NetworkPostKind.POLL);
        closed.setPollChoices("Yes\nNo");
        closed.setPollEndsAt(NOW.minusSeconds(1));
        when(posts.readable(10L, 2L)).thenReturn(closed);
        when(posts.ownPost(10L, 2L)).thenReturn(closed);

        assertThatThrownBy(() -> service.vote(10L, 2L, 0)).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.retractVote(10L, 2L)).isInstanceOf(InvalidStateException.class);
        service.closeEarly(10L, 2L);
        assertThat(closed.getPollEndsAt()).isEqualTo(NOW.minusSeconds(1));

        NetworkPost nullEnd = new NetworkPost();
        nullEnd.setId(3L);
        nullEnd.setKind(NetworkPostKind.POLL);
        nullEnd.setPollEndsAt(null);
        when(posts.ownPost(10L, 3L)).thenReturn(nullEnd);
        service.closeEarly(10L, 3L);
        assertThat(nullEnd.getPollEndsAt()).isNull();

        NetworkPost open = new NetworkPost();
        open.setId(4L);
        open.setKind(NetworkPostKind.POLL);
        open.setPollChoices("Java\nKotlin");
        open.setPollEndsAt(NOW.plusSeconds(3600));
        when(posts.readable(10L, 4L)).thenReturn(open);
        when(posts.ownPost(10L, 4L)).thenReturn(open);

        // Out-of-range choices rejected
        assertThatThrownBy(() -> service.vote(10L, 4L, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.vote(10L, 4L, 2)).isInstanceOf(IllegalArgumentException.class);

        // New vote saved, existing vote updated
        when(votes.findByPostIdAndUserId(4L, 10L)).thenReturn(Optional.empty());
        service.vote(10L, 4L, 0);
        verify(votes).saveAndFlush(any(NetworkPollVote.class));

        NetworkPollVote existing = new NetworkPollVote();
        existing.setPostId(4L);
        existing.setUserId(10L);
        existing.setChoice(0);
        when(votes.findByPostIdAndUserId(4L, 10L)).thenReturn(Optional.of(existing));
        service.vote(10L, 4L, 1);
        assertThat(existing.getChoice()).isEqualTo(1);

        // Retract vote: present deletes, absent is a no-op
        service.retractVote(10L, 4L);
        verify(votes).delete(existing);
        when(votes.findByPostIdAndUserId(4L, 10L)).thenReturn(Optional.empty());
        service.retractVote(10L, 4L);
        verify(votes, never()).deleteById(any());

        // Close open poll early sets pollEndsAt to now
        service.closeEarly(10L, 4L);
        assertThat(open.getPollEndsAt()).isEqualTo(NOW);
    }
}
