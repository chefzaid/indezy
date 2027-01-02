package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkIdeaDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkIdeaVote;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkIdeaVoteRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkIdeaServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-15T10:00:00Z");

    @Mock private NetworkService network;
    @Mock private NetworkIdeaRepository ideas;
    @Mock private NetworkIdeaVoteRepository votes;
    @Mock private NetworkMemberRepository members;
    @Mock private NetworkNotificationRepository notifications;
    @Mock private NetworkNotificationService notices;
    @Mock private AdminService admin;

    private NetworkIdeaService service;
    private NetworkDtos.MemberCard aliceCard;

    @BeforeEach
    void setUp() {
        service = new NetworkIdeaService(network, ideas, votes, members, notifications, notices, admin,
            Clock.fixed(NOW, ZoneOffset.UTC));
        aliceCard = new NetworkDtos.MemberCard("alice", "Alice", null, null, null, List.of(), null, false, null, null, List.of(), false);
        lenient().when(admin.isAdmin(any())).thenReturn(false);
        lenient().when(ideas.save(any())).thenAnswer(inv -> {
            NetworkIdea i = inv.getArgument(0);
            if (i.getId() == null) {
                i.setId(100L);
            }
            return i;
        });
        lenient().when(ideas.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static NetworkIdea idea(Long id, Long authorId, String title, String desc, NetworkIdeaStatus status, LocalDateTime at) {
        NetworkIdea i = new NetworkIdea();
        i.setId(id);
        i.setAuthorId(authorId);
        i.setTitle(title);
        i.setDescription(desc);
        i.setStatus(status);
        i.setCreatedAt(at);
        return i;
    }

    private static NetworkIdeaVote voteEntity(Long ideaId, Long userId) {
        NetworkIdeaVote v = new NetworkIdeaVote();
        v.setIdeaId(ideaId);
        v.setUserId(userId);
        return v;
    }

    @Test
    void listGetCreateUpdateDeleteAndVoteCoverAllBranches() {
        NetworkIdea i1 = idea(1L, 1L, "Dark Mode", "Better eyes", NetworkIdeaStatus.OPEN, LocalDateTime.of(2026, 11, 1, 10, 0));
        NetworkIdea i2 = idea(2L, null, "CSV Export", null, NetworkIdeaStatus.PLANNED, LocalDateTime.of(2026, 11, 2, 10, 0));
        when(ideas.findTop2000ByStatusNotOrderByCreatedAtDescIdDesc(NetworkIdeaStatus.MERGED)).thenReturn(List.of(i2, i1));
        when(votes.counts()).thenReturn(List.of(new Object[] {1L, 5L}, new Object[] {2L, 1L}));
        when(votes.ideasOf(1L)).thenReturn(List.of(1L));
        when(network.activeCards(anyList())).thenReturn(Map.of(1L, aliceCard));

        // TOP order vs NEW order, status filter, query filter, and pagination
        NetworkIdeaDtos.Ideas top = service.list(1L, NetworkIdeaService.Order.TOP, null, null, 0);
        assertThat(top.ideas()).extracting(NetworkIdeaDtos.Idea::id).containsExactly(1L, 2L);
        assertThat(top.ideas().get(1).author()).isNull();

        NetworkIdeaDtos.Ideas newest = service.list(1L, NetworkIdeaService.Order.NEW, NetworkIdeaStatus.PLANNED, "export", -1);
        assertThat(newest.ideas()).extracting(NetworkIdeaDtos.Idea::id).containsExactly(2L);
        assertThat(newest.more()).isFalse();

        // get() with merged target & missing idea
        when(ideas.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(1L, 404L)).isInstanceOf(ResourceNotFoundException.class);
        i2.setMergedIntoId(1L);
        when(ideas.findById(2L)).thenReturn(Optional.of(i2));
        when(ideas.findById(1L)).thenReturn(Optional.of(i1));
        NetworkMember m1 = new NetworkMember();
        m1.setUserId(1L);
        m1.setActive(true);
        when(members.findByUserId(1L)).thenReturn(Optional.of(m1));
        when(network.liveCard(m1)).thenReturn(Optional.of(aliceCard));
        assertThat(service.get(1L, 2L).mergedInto().id()).isEqualTo(1L);
        assertThat(service.get(1L, 1L).author()).isEqualTo(aliceCard);

        // create: daily limit enforced & happy path
        when(ideas.countByAuthorIdAndCreatedAtAfter(eq(1L), any())).thenReturn((long) NetworkIdeaService.DAILY_MAX);
        assertThatThrownBy(() -> service.create(1L, new NetworkIdeaDtos.NewIdea("Too many", "desc")))
            .isInstanceOf(InvalidStateException.class);
        when(ideas.countByAuthorIdAndCreatedAtAfter(eq(1L), any())).thenReturn(0L);
        NetworkIdeaDtos.Idea created = service.create(1L, new NetworkIdeaDtos.NewIdea("  New Idea  ", "   "));
        assertThat(created.title()).isEqualTo("New Idea");
        assertThat(created.description()).isNull();

        // update: non-author, non-open, and valid update
        assertThatThrownBy(() -> service.update(2L, 1L, new NetworkIdeaDtos.NewIdea("Nope", null)))
            .isInstanceOf(AccessDeniedException.class);
        i1.setStatus(NetworkIdeaStatus.PLANNED);
        assertThatThrownBy(() -> service.update(1L, 1L, new NetworkIdeaDtos.NewIdea("Late", null)))
            .isInstanceOf(InvalidStateException.class);
        i1.setStatus(NetworkIdeaStatus.OPEN);
        assertThat(service.update(1L, 1L, new NetworkIdeaDtos.NewIdea("Updated", " Desc ")).description()).isEqualTo("Desc");

        // delete: non-author refused, answered refused, other voter refused, author alone succeeds, admin overrides
        assertThatThrownBy(() -> service.delete(2L, 1L)).isInstanceOf(AccessDeniedException.class);
        i1.setStatus(NetworkIdeaStatus.PLANNED);
        assertThatThrownBy(() -> service.delete(1L, 1L)).isInstanceOf(InvalidStateException.class);
        i1.setStatus(NetworkIdeaStatus.OPEN);
        when(votes.findByIdeaId(1L)).thenReturn(List.of(voteEntity(1L, 1L), voteEntity(1L, 2L)));
        assertThatThrownBy(() -> service.delete(1L, 1L)).isInstanceOf(InvalidStateException.class);
        when(votes.findByIdeaId(1L)).thenReturn(List.of(voteEntity(1L, 1L)));
        service.delete(1L, 1L);
        verify(ideas).delete(i1);

        when(admin.isAdmin(99L)).thenReturn(true);
        service.delete(99L, 2L);
        verify(notifications).deleteByIdeaId(2L);

        // vote: on when not voted (valid & closed status), on when already voted (no-op), off when voted & not voted
        i1.setStatus(NetworkIdeaStatus.DONE);
        when(votes.findByIdeaIdAndUserId(1L, 2L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.vote(2L, 1L, true)).isInstanceOf(InvalidStateException.class);
        i1.setStatus(NetworkIdeaStatus.OPEN);
        service.vote(2L, 1L, true);
        NetworkIdeaVote existing = voteEntity(1L, 2L);
        when(votes.findByIdeaIdAndUserId(1L, 2L)).thenReturn(Optional.of(existing));
        service.vote(2L, 1L, true);
        service.vote(2L, 1L, false);
        verify(votes).delete(existing);
        when(votes.findByIdeaIdAndUserId(1L, 3L)).thenReturn(Optional.empty());
        service.vote(3L, 1L, false);
    }

    @Test
    void statusAndMergeCoverAdminGuardsSameStatusNotificationsAndDuplicates() {
        NetworkIdea dup = idea(10L, 1L, "Dup", null, NetworkIdeaStatus.OPEN, LocalDateTime.of(2026, 11, 1, 10, 0));
        NetworkIdea kept = idea(20L, 2L, "Kept", null, NetworkIdeaStatus.OPEN, LocalDateTime.of(2026, 11, 2, 10, 0));
        when(ideas.findById(10L)).thenReturn(Optional.of(dup));
        when(ideas.findById(20L)).thenReturn(Optional.of(kept));

        // Non-admin refused
        assertThatThrownBy(() -> service.status(1L, 10L, new NetworkIdeaDtos.StatusChange(NetworkIdeaStatus.PLANNED, "ok")))
            .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.merge(1L, 10L, 20L)).isInstanceOf(AccessDeniedException.class);

        when(admin.isAdmin(99L)).thenReturn(true);

        // status: MERGED rejected, already-MERGED rejected, same-status skips notice, moved notifies voters
        assertThatThrownBy(() -> service.status(99L, 10L, new NetworkIdeaDtos.StatusChange(NetworkIdeaStatus.MERGED, null)))
            .isInstanceOf(InvalidStateException.class);
        dup.setStatus(NetworkIdeaStatus.MERGED);
        assertThatThrownBy(() -> service.status(99L, 10L, new NetworkIdeaDtos.StatusChange(NetworkIdeaStatus.PLANNED, null)))
            .isInstanceOf(InvalidStateException.class);
        dup.setStatus(NetworkIdeaStatus.OPEN);

        service.status(99L, 10L, new NetworkIdeaDtos.StatusChange(NetworkIdeaStatus.OPEN, "Noted"));
        verify(notices, never()).idea(any(), any());
        assertThat(dup.getStatusChangedAt()).isNull();

        when(votes.findByIdeaId(10L)).thenReturn(List.of(voteEntity(10L, 1L), voteEntity(10L, 3L)));
        service.status(99L, 10L, new NetworkIdeaDtos.StatusChange(NetworkIdeaStatus.IN_PROGRESS, "Building"));
        verify(notices).ideas(List.of(1L, 3L), 10L);

        // merge: self rejected, duplicate merged rejected, target merged rejected, valid merge moves only unique votes
        assertThatThrownBy(() -> service.merge(99L, 10L, 10L)).isInstanceOf(InvalidStateException.class);
        dup.setStatus(NetworkIdeaStatus.MERGED);
        assertThatThrownBy(() -> service.merge(99L, 10L, 20L)).isInstanceOf(InvalidStateException.class);
        dup.setStatus(NetworkIdeaStatus.OPEN);
        kept.setStatus(NetworkIdeaStatus.MERGED);
        assertThatThrownBy(() -> service.merge(99L, 10L, 20L)).isInstanceOf(InvalidStateException.class);
        kept.setStatus(NetworkIdeaStatus.OPEN);

        when(votes.findByIdeaId(20L)).thenReturn(List.of(voteEntity(20L, 1L)));
        when(votes.findByIdeaId(10L)).thenReturn(List.of(voteEntity(10L, 1L), voteEntity(10L, 3L)));
        service.merge(99L, 10L, 20L);
        assertThat(dup.getStatus()).isEqualTo(NetworkIdeaStatus.MERGED);
        assertThat(dup.getMergedIntoId()).isEqualTo(20L);
        verify(votes).saveAllAndFlush(anyList());
        verify(notices).ideas(List.of(3L), 20L);
        verify(notices, never()).idea(1L, 20L);
        verify(votes).deleteByIdeaId(10L);
    }
}
