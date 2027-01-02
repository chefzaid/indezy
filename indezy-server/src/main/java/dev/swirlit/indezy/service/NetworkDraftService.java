package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkDraft;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.NetworkDraftRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A member's drafts (see docs/features.md#member-network): kept to publish by hand, or scheduled, then published on their
 * own within a minute of their time. Publishing preserves kind, structured details, poll and attached files.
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
    private NetworkFileService files;

    @Autowired(required = false)
    void setFiles(NetworkFileService fileService) {
        this.files = fileService;
    }

    @Value("${indezy.network.drafts-publishing:true}")
    private boolean publishing = true;

    /** The account's drafts, for its data export: whether or not it is still in the network. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.Draft> export(Long userId) {
        List<NetworkDraft> found = drafts.findByAuthorIdOrderByCreatedAtDescIdDesc(userId);
        return toDtos(found);
    }

    /** The member's drafts, the scheduled ones first by their time, then the others, the latest written first. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.Draft> list(Long userId) {
        network.requireMember(userId);
        List<NetworkDraft> found = drafts.findByAuthorIdOrderByCreatedAtDescIdDesc(userId).stream()
            .sorted(Comparator.comparing((NetworkDraft draft) -> draft.getScheduledAt() == null)
                .thenComparing(draft -> draft.getScheduledAt() == null ? Instant.MIN : draft.getScheduledAt()))
            .toList();
        return toDtos(found);
    }

    private NetworkLimits limits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLimits(NetworkLimits limits) {
        this.limits = limits;
    }

    @Transactional
    public NetworkDtos.Draft create(Long userId, NetworkDtos.DraftRequest request) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        if (drafts.countByAuthorId(userId) >= MAX_DRAFTS) {
            throw new InvalidStateException("A member keeps " + MAX_DRAFTS + " drafts at most");
        }
        NetworkDraft draft = new NetworkDraft();
        draft.setAuthorId(userId);
        write(draft, request);
        NetworkDraft saved = drafts.saveAndFlush(draft);
        if (files != null && request.files() != null && !request.files().isEmpty()) {
            files.attachToDraft(userId, request.files(), saved.getId());
        }
        return toDto(saved, filesFor(saved.getId()));
    }

    @Transactional
    public NetworkDtos.Draft update(Long userId, Long id, NetworkDtos.DraftRequest request) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkDraft draft = own(userId, id);
        OptimisticLocks.check(draft, request.version());
        write(draft, request);
        NetworkDraft saved = drafts.saveAndFlush(draft);
        if (files != null && request.files() != null) {
            files.syncDraftFiles(userId, request.files(), saved.getId());
        }
        return toDto(saved, filesFor(saved.getId()));
    }

    @Transactional
    public void delete(Long userId, Long id) {
        delete(userId, id, null);
    }

    @Transactional
    public void delete(Long userId, Long id, Long version) {
        network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        NetworkDraft draft = own(userId, id);
        OptimisticLocks.check(draft, version);
        if (files != null) {
            files.deleteForDraft(draft.getId());
        }
        drafts.delete(draft);
    }

    /** Publishes a draft now, preserving its kind, details, poll and files; none when the spam score holds it for review. */
    @Transactional
    public Optional<NetworkDtos.Post> publish(Long userId, Long id) {
        return publish(userId, id, null);
    }

    /** Publishes a draft now with optional optimistic-lock version check. */
    @Transactional
    public Optional<NetworkDtos.Post> publish(Long userId, Long id, Long version) {
        NetworkDraft draft = own(userId, id);
        OptimisticLocks.check(draft, version);
        List<NetworkFileDtos.Ref> attached = files == null ? null : files.detachForDraft(draft.getId());
        NetworkDtos.NewPost newPost = new NetworkDtos.NewPost(draft.getText(), draft.getKind(),
            NetworkPostKinds.toDto(draft.getDetails()), pollOf(draft), attached);
        Optional<NetworkDtos.Post> post = posts.post(userId, newPost);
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
            } catch (ResourceNotFoundException | org.springframework.dao.OptimisticLockingFailureException e) {
                // Already published, edited, or deleted concurrently by the member or another replica.
                log.debug("Scheduled draft {} handled concurrently: {}", due.getId(), e.getClass().getSimpleName());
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
        NetworkPostKind kind = request.kind() == null ? NetworkPostKind.POST : request.kind();
        draft.setText(request.text().strip());
        draft.setKind(kind);
        draft.setDetails(NetworkPostKinds.details(kind, request.details()));
        if (kind == NetworkPostKind.POLL) {
            NetworkDtos.NewPoll poll = request.poll();
            if (poll == null) {
                throw new IllegalArgumentException("A poll has two to four choices");
            }
            List<String> choices = poll.choices().stream().map(choice -> choice.replaceAll("\\s+", " ").strip()).toList();
            if (choices.stream().distinct().count() < choices.size()) {
                throw new IllegalArgumentException("A poll's choices differ");
            }
            draft.setPollChoices(String.join("\n", choices));
            draft.setPollDays(poll.days());
        } else {
            draft.setPollChoices(null);
            draft.setPollDays(null);
        }
        draft.setScheduledAt(at);
        draft.setPublishAttempts(0);
        draft.setNextAttemptAt(null);
    }

    private NetworkDraft own(Long userId, Long id) {
        return drafts.findByIdAndAuthorId(id, userId).orElseThrow(() -> new ResourceNotFoundException("No such draft"));
    }

    private List<NetworkFileDtos.File> filesFor(Long draftId) {
        if (files == null || draftId == null) {
            return List.of();
        }
        return files.forDrafts(List.of(draftId)).getOrDefault(draftId, List.of());
    }

    private List<NetworkDtos.Draft> toDtos(List<NetworkDraft> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<Long, List<NetworkFileDtos.File>> attached = files == null ? Map.of() :
            files.forDrafts(found.stream().map(NetworkDraft::getId).toList());
        return found.stream().map(draft -> toDto(draft, attached.getOrDefault(draft.getId(), List.of()))).toList();
    }

    private static NetworkDtos.NewPoll pollOf(NetworkDraft draft) {
        if (draft.getKind() != NetworkPostKind.POLL || draft.getPollChoices() == null || draft.getPollChoices().isBlank()) {
            return null;
        }
        List<String> choices = Arrays.asList(draft.getPollChoices().split("\n"));
        int days = draft.getPollDays() == null ? 3 : draft.getPollDays();
        return new NetworkDtos.NewPoll(choices, days);
    }

    private static NetworkDtos.Draft toDto(NetworkDraft draft, List<NetworkFileDtos.File> attached) {
        return new NetworkDtos.Draft(draft.getId(), draft.getText(), draft.getScheduledAt(), draft.getUpdatedAt(),
            draft.getKind(), NetworkPostKinds.toDto(draft.getDetails()), pollOf(draft), attached, draft.getVersion());
    }
}
