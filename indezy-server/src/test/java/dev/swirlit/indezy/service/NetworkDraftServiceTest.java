package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkFileDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.NetworkDraft;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.NetworkDraftRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkDraftServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");

    @Mock
    private NetworkService network;
    @Mock
    private NetworkPostService posts;
    @Mock
    private NetworkDraftRepository drafts;
    @Mock
    private TransactionTemplate transaction;
    @Mock
    private NetworkFileService files;

    private NetworkDraftService service;

    @BeforeEach
    void setUp() {
        service = new NetworkDraftService(network, posts, drafts, transaction, Clock.fixed(NOW, ZoneOffset.UTC));
        service.setFiles(files);
        lenient().when(files.forDrafts(any())).thenReturn(Map.of());
        lenient().when(drafts.save(any())).thenAnswer(inv -> {
            NetworkDraft d = inv.getArgument(0);
            if (d.getId() == null) {
                d.setId(10L);
            }
            return d;
        });
        lenient().doAnswer(inv -> {
            Consumer<TransactionStatus> cb = inv.getArgument(0);
            cb.accept(mock(TransactionStatus.class));
            return null;
        }).when(transaction).executeWithoutResult(any());
    }

    @Test
    void crudValidationPollsScheduleLimitsAndPublish() {
        when(drafts.countByAuthorId(1L)).thenReturn((long) NetworkDraftService.MAX_DRAFTS);
        assertThatThrownBy(() -> service.create(1L, new NetworkDtos.DraftRequest("Hi", null, null, null, null, null)))
            .isInstanceOf(InvalidStateException.class);
        when(drafts.countByAuthorId(1L)).thenReturn(0L);

        // Invalid schedule (too soon / too far), missing poll, duplicate poll choices
        assertThatThrownBy(() -> service.create(1L, new NetworkDtos.DraftRequest(
            "Hi", NOW.plusSeconds(10), null, null, null, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkDtos.DraftRequest(
            "Hi", NOW.plus(Duration.ofDays(31)), null, null, null, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkDtos.DraftRequest(
            "Poll?", null, NetworkPostKind.POLL, null, null, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new NetworkDtos.DraftRequest(
            "Poll?", null, NetworkPostKind.POLL, null, new NetworkDtos.NewPoll(List.of("A", "A"), 3), null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Create valid poll draft with files
        var refs = List.of(new NetworkFileDtos.Ref(1L, "alt"));
        NetworkDtos.Draft created = service.create(1L, new NetworkDtos.DraftRequest(
            "  Best stack?  ", NOW.plus(Duration.ofHours(2)), NetworkPostKind.POLL, null,
            new NetworkDtos.NewPoll(List.of("Java", "Kotlin"), 5), refs));
        assertThat(created.poll().choices()).containsExactly("Java", "Kotlin");
        verify(files).attachToDraft(1L, refs, 10L);

        // Update, list, export, publish, delete
        NetworkDraft stored = new NetworkDraft();
        stored.setId(10L);
        stored.setAuthorId(1L);
        stored.setText("Draft");
        stored.setKind(NetworkPostKind.POST);
        stored.setScheduledAt(NOW.plus(Duration.ofHours(1)));
        NetworkDraft unscheduled = new NetworkDraft();
        unscheduled.setId(11L);
        unscheduled.setAuthorId(1L);
        unscheduled.setText("Manual");
        unscheduled.setKind(NetworkPostKind.POST);

        when(drafts.findByIdAndAuthorId(10L, 1L)).thenReturn(Optional.of(stored));
        when(drafts.findByAuthorIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(unscheduled, stored));
        assertThat(service.list(1L)).extracting(NetworkDtos.Draft::id).containsExactly(10L, 11L);
        assertThat(service.export(1L)).hasSize(2);

        service.update(1L, 10L, new NetworkDtos.DraftRequest("Updated", null, NetworkPostKind.POST, null, null, List.of()));
        verify(files).syncDraftFiles(1L, List.of(), 10L);

        when(files.detachForDraft(10L)).thenReturn(refs);
        when(posts.post(eq(1L), any())).thenReturn(Optional.empty());
        assertThat(service.publish(1L, 10L)).isEmpty();
        verify(drafts).delete(stored);

        service.delete(1L, 10L);
        verify(files).deleteForDraft(10L);
    }

    @Test
    void publishDueHandlesDisabledTerminalBackoffAndMaxAttempts() {
        ReflectionTestUtils.setField(service, "publishing", false);
        service.publishDue();
        ReflectionTestUtils.setField(service, "publishing", true);

        NetworkDraft gone = new NetworkDraft();
        gone.setId(1L);
        gone.setAuthorId(1L);
        NetworkDraft terminal = new NetworkDraft();
        terminal.setId(2L);
        terminal.setAuthorId(1L);
        terminal.setScheduledAt(NOW);
        NetworkDraft transientFirst = new NetworkDraft();
        transientFirst.setId(3L);
        transientFirst.setAuthorId(1L);
        transientFirst.setScheduledAt(NOW);
        NetworkDraft transientMax = new NetworkDraft();
        transientMax.setId(4L);
        transientMax.setAuthorId(1L);
        transientMax.setScheduledAt(NOW);
        transientMax.setPublishAttempts(NetworkDraftService.MAX_ATTEMPTS - 1);

        when(drafts.findDue(eq(NOW), any())).thenReturn(List.of(gone, terminal, transientFirst, transientMax));
        when(drafts.findByIdAndAuthorId(1L, 1L)).thenReturn(Optional.empty());
        when(drafts.findByIdAndAuthorId(2L, 1L)).thenReturn(Optional.of(terminal));
        when(drafts.findByIdAndAuthorId(3L, 1L)).thenReturn(Optional.of(transientFirst));
        when(drafts.findByIdAndAuthorId(4L, 1L)).thenReturn(Optional.of(transientMax));
        when(drafts.findById(2L)).thenReturn(Optional.of(terminal));
        when(drafts.findById(3L)).thenReturn(Optional.of(transientFirst));
        when(drafts.findById(4L)).thenReturn(Optional.of(transientMax));

        when(posts.post(eq(1L), any()))
            .thenThrow(new InvalidStateException("suspended"))
            .thenThrow(new RuntimeException("rate limit"))
            .thenThrow(new RuntimeException("rate limit"));

        service.publishDue();

        assertThat(terminal.getScheduledAt()).isNull();
        assertThat(transientFirst.getPublishAttempts()).isEqualTo(1);
        assertThat(transientFirst.getNextAttemptAt()).isAfter(NOW);
        assertThat(transientMax.getScheduledAt()).isNull();
        assertThat(transientMax.getPublishAttempts()).isZero();
    }
}
