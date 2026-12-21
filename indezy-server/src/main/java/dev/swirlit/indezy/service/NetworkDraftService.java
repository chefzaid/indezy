package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkDraft;
import dev.swirlit.indezy.repository.NetworkDraftRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A member's drafts (see docs/features.md#member-network): kept to publish by hand, or scheduled, then published on their
 * own within a minute of their time. Publishing makes an ordinary post, the draft going.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkDraftService {

    static final int MAX_DRAFTS = 50;
    static final Duration EARLIEST = Duration.ofMinutes(1);
    static final Duration LATEST = Duration.ofDays(30);
    static final int MAX_ATTEMPTS = 5;
    static final Duration RETRY_BACKOFF = Duration.ofMinutes(15);
    private static final int BATCH = 20;

    private final NetworkService network;
    private final NetworkPostService posts;
    private final NetworkDraftRepository drafts;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Value("${indezy.network.drafts-publishing:true}")
    private boolean publishing = true;

    /** The account's drafts, for its data export: whether or not it is still in the network. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.Draft> export(Long userId) {
        return drafts.findByAuthorIdOrderByCreatedAtDescIdDesc(userId).stream().map(NetworkDraftService::toDto).toList();
    }

    /** The member's drafts, the scheduled ones first by their time, then the others, the latest written first. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.Draft> list(Long userId) {
        network.requireMember(userId);
        return drafts.findByAuthorIdOrderByCreatedAtDescIdDesc(userId).stream()
            .sorted(Comparator.comparing((NetworkDraft draft) -> draft.getScheduledAt() == null)
                .thenComparing(draft -> draft.getScheduledAt() == null ? Instant.MIN : draft.getScheduledAt()))
            .map(NetworkDraftService::toDto).toList();
    }

    @Transactional
    public NetworkDtos.Draft create(Long userId, NetworkDtos.DraftRequest request) {
        network.requireMember(userId);
        if (drafts.countByAuthorId(userId) >= MAX_DRAFTS) {
            throw new InvalidStateException("A member keeps " + MAX_DRAFTS + " drafts at most");
        }
        NetworkDraft draft = new NetworkDraft();
        draft.setAuthorId(userId);
        write(draft, request);
        return toDto(drafts.save(draft));
    }

    @Transactional
    public NetworkDtos.Draft update(Long userId, Long id, NetworkDtos.DraftRequest request) {
        network.requireMember(userId);
        NetworkDraft draft = own(userId, id);
        write(draft, request);
        return toDto(draft);
    }

    @Transactional
    public void delete(Long userId, Long id) {
        network.requireMember(userId);
        drafts.delete(own(userId, id));
    }

    /** Publishes a draft now, as an ordinary post; none when the spam score holds it for review. */
    @Transactional
    public Optional<NetworkDtos.Post> publish(Long userId, Long id) {
        NetworkDraft draft = own(userId, id);
        Optional<NetworkDtos.Post> post = posts.post(userId, new NetworkDtos.NewPost(draft.getText()));
        drafts.delete(draft);
        return post;
    }

    /**
     * Publishes, every minute, the scheduled drafts whose time came. Terminal failures (left the network, suspended,
     * inactive account) clear the schedule while keeping the draft text; transient failures (such as the hourly post
     * limit) back off and stop after {@value #MAX_ATTEMPTS} attempts so they never head-of-line block other members.
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
    public void publishDue() {
        if (!publishing) {
            return;
        }
        for (NetworkDraft due : drafts.findDue(clock.instant(), PageRequest.of(0, BATCH))) {
            try {
                transaction.executeWithoutResult(status -> publish(due.getAuthorId(), due.getId()));
            } catch (ResourceNotFoundException e) {
                // Already published or deleted concurrently by the member or another replica.
                log.debug("Scheduled draft {} already gone", due.getId());
            } catch (InvalidStateException e) {
                // Terminal state (left the network, suspended, disabled/deleted account): unschedule so the queue keeps moving.
                log.debug("Unscheduling draft {} after terminal failure: {}", due.getId(), e.getMessage());
                transaction.executeWithoutResult(status -> unschedule(due.getId()));
            } catch (RuntimeException e) {
                // Transient failure (hourly rate limit, etc.): back off, then unschedule after MAX_ATTEMPTS.
                log.debug("Scheduled draft {} deferred: {}", due.getId(), e.getClass().getSimpleName());
                transaction.executeWithoutResult(status -> backoffOrUnschedule(due.getId()));
            }
        }
    }

    private void unschedule(Long draftId) {
        drafts.findById(draftId).ifPresent(draft -> {
            draft.setScheduledAt(null);
            draft.setNextAttemptAt(null);
            draft.setPublishAttempts(0);
        });
    }

    private void backoffOrUnschedule(Long draftId) {
        drafts.findById(draftId).ifPresent(draft -> {
            int attempts = (draft.getPublishAttempts() == null ? 0 : draft.getPublishAttempts()) + 1;
            if (attempts >= MAX_ATTEMPTS) {
                draft.setScheduledAt(null);
                draft.setNextAttemptAt(null);
                draft.setPublishAttempts(0);
            } else {
                draft.setPublishAttempts(attempts);
                draft.setNextAttemptAt(clock.instant().plus(RETRY_BACKOFF.multipliedBy(attempts)));
            }
        });
    }

    private void write(NetworkDraft draft, NetworkDtos.DraftRequest request) {
        Instant at = request.scheduledAt();
        Instant now = clock.instant();
        if (at != null && (at.isBefore(now.plus(EARLIEST)) || at.isAfter(now.plus(LATEST)))) {
            throw new IllegalArgumentException("A post is scheduled from a minute to 30 days ahead");
        }
        draft.setText(request.text().strip());
        draft.setScheduledAt(at);
        draft.setPublishAttempts(0);
        draft.setNextAttemptAt(null);
    }

    private NetworkDraft own(Long userId, Long id) {
        return drafts.findByIdAndAuthorId(id, userId).orElseThrow(() -> new ResourceNotFoundException("No such draft"));
    }

    private static NetworkDtos.Draft toDto(NetworkDraft draft) {
        return new NetworkDtos.Draft(draft.getId(), draft.getText(), draft.getScheduledAt(), draft.getUpdatedAt());
    }
}
