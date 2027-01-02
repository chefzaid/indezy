package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.NetworkPollVote;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/** Votes in polls (see docs/features.md#member-network): once a member, who may change their choice while the poll is open. */
@Service
@RequiredArgsConstructor
public class NetworkPollService {

    private final NetworkPostService posts;
    private final NetworkPollVoteRepository votes;
    private final Clock clock;
    private NetworkLimits limits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLimits(NetworkLimits networkLimits) {
        this.limits = networkLimits;
    }

    /** Votes for a choice of a poll the reader can read, or changes their vote, while it is open. */
    @RetriedOnRace
    @Transactional
    public NetworkDtos.Post vote(Long userId, Long postId, int choice) {
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkPost post = posts.readable(userId, postId);
        if (post.getKind() != NetworkPostKind.POLL) {
            throw new InvalidStateException("Only a poll takes votes");
        }
        if (!clock.instant().isBefore(post.getPollEndsAt())) {
            throw new InvalidStateException("This poll is closed");
        }
        if (choice < 0 || choice >= NetworkPolls.choices(post).size()) {
            throw new IllegalArgumentException("No such choice");
        }
        NetworkPollVote vote = votes.findByPostIdAndUserId(postId, userId).orElseGet(NetworkPollVote::new);
        vote.setPostId(postId);
        vote.setUserId(userId);
        vote.setChoice(choice);
        votes.saveAndFlush(vote);
        return posts.reread(post, userId);
    }

    /** Retracts the reader's vote in a poll while it is still open. */
    @Transactional
    public NetworkDtos.Post retractVote(Long userId, Long postId) {
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkPost post = posts.readable(userId, postId);
        if (post.getKind() != NetworkPostKind.POLL) {
            throw new InvalidStateException("Only a poll takes votes");
        }
        if (!clock.instant().isBefore(post.getPollEndsAt())) {
            throw new InvalidStateException("This poll is closed");
        }
        votes.findByPostIdAndUserId(postId, userId).ifPresent(votes::delete);
        return posts.reread(post, userId);
    }

    /** Closes the author's own poll early so results become final immediately. */
    @Transactional
    public NetworkDtos.Post closeEarly(Long userId, Long postId) {
        return closeEarly(userId, postId, null);
    }

    /** Closes the author's own poll early, enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkDtos.Post closeEarly(Long userId, Long postId, Long version) {
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkPost post = posts.ownPost(userId, postId);
        OptimisticLocks.check(NetworkPost.class, postId, version, post.getVersion());
        if (post.getKind() != NetworkPostKind.POLL) {
            throw new InvalidStateException("Only a poll can be closed");
        }
        if (post.getPollEndsAt() != null && clock.instant().isBefore(post.getPollEndsAt())) {
            post.setPollEndsAt(clock.instant());
            posts.flushPost(post);
        }
        return posts.reread(post, userId);
    }
}
