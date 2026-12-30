package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkGroupServiceTest {

    @Mock
    private NetworkService network;
    @Mock
    private NetworkFollowService follows;
    @Mock
    private NetworkConversationService conversationService;
    @Mock
    private NetworkMessageLimits limits;
    @Mock
    private NetworkConversationRepository conversations;
    @Mock
    private NetworkConversationMemberRepository participants;
    @Mock
    private NetworkFollowRepository followRepository;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkEvents events;

    private NetworkGroupService service;
    private NetworkMember creator;
    private NetworkMember bob;
    private NetworkMember carol;

    @BeforeEach
    void setUp() {
        service = new NetworkGroupService(network, follows, conversationService, limits, conversations,
            participants, followRepository, restrictions, events);
        creator = member(1L, "alice");
        bob = member(2L, "bob");
        carol = member(3L, "carol");

        lenient().when(network.requireMember(1L)).thenReturn(creator);
        lenient().when(network.requireMember(2L)).thenReturn(bob);
        lenient().when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());
        lenient().when(conversations.save(any())).thenAnswer(inv -> {
            NetworkConversation c = inv.getArgument(0);
            if (c.getId() == null) {
                c.setId(50L);
            }
            return c;
        });
        lenient().when(conversationService.view(any(), any())).thenReturn(mock(NetworkMessageDtos.Conversation.class));
    }

    private static NetworkMember member(long userId, String handle) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setHandle(handle);
        return m;
    }

    private static NetworkConversation group(long id, long createdBy) {
        NetworkConversation c = new NetworkConversation();
        c.setId(id);
        c.setCreatedBy(createdBy);
        c.setTitle("Team");
        return c;
    }

    private static NetworkConversationMember membership(long id, long convId, long userId, LocalDateTime createdAt) {
        NetworkConversationMember m = new NetworkConversationMember();
        m.setId(id);
        m.setConversationId(convId);
        m.setUserId(userId);
        m.setCreatedAt(createdAt);
        return m;
    }

    @Test
    void createAddRenameRemoveAndLeaveTransferOwnership() {
        when(follows.visible(creator, "bob")).thenReturn(bob);
        when(follows.visible(creator, "carol")).thenReturn(carol);
        when(follows.visible(creator, "alice")).thenReturn(creator);
        when(follows.visibleMany(eq(creator), any())).thenAnswer(inv -> {
            List<String> hs = inv.getArgument(1);
            return hs.stream().map(h -> switch (h.strip().toLowerCase(java.util.Locale.ROOT)) {
                case "bob" -> bob;
                case "carol" -> carol;
                default -> creator;
            }).toList();
        });

        NetworkFollow f1 = new NetworkFollow();
        f1.setFollowerId(1L);
        f1.setFollowedId(2L);
        NetworkFollow f2 = new NetworkFollow();
        f2.setFollowerId(3L);
        f2.setFollowedId(1L);
        when(followRepository.findByFollowerIdAndFollowedIdIn(eq(1L), anyCollection())).thenReturn(List.of(f1));
        when(followRepository.findByFollowerIdInAndFollowedId(anyCollection(), eq(1L))).thenReturn(List.of(f2));

        // Create skips already-present creator handle and adds both followed + follower
        assertThat(service.create(1L, new NetworkMessageDtos.NewGroup("  Java Squad  ", List.of("ALICE", "bob", "carol"))))
            .isNotNull();
        verify(limits).conversation(1L);

        // Add members (all already present -> candidateIds empty)
        NetworkConversation g = group(50L, 1L);
        NetworkConversationMember m1 = membership(1L, 50L, 1L, LocalDateTime.of(2026, 6, 1, 9, 0));
        NetworkConversationMember m2 = membership(2L, 50L, 2L, LocalDateTime.of(2026, 6, 1, 10, 0));
        NetworkConversationMember m3 = membership(3L, 50L, 3L, LocalDateTime.of(2026, 6, 1, 11, 0));
        when(conversations.findById(50L)).thenReturn(Optional.of(g));
        when(participants.findByConversationIdAndUserId(50L, 1L)).thenReturn(Optional.of(m1));
        when(participants.findByConversationId(50L)).thenReturn(List.of(m1, m2));
        service.addMembers(1L, 50L, new NetworkMessageDtos.NewMembers(List.of("bob")));

        // Rename
        service.rename(1L, 50L, new NetworkMessageDtos.Rename("  New Title  "));
        assertThat(g.getTitle()).isEqualTo("New Title");

        // Remove member: self rejected, non-member 404, existing member removed
        assertThatThrownBy(() -> service.removeMember(1L, 50L, "alice"))
            .isInstanceOf(InvalidStateException.class);
        when(participants.findByConversationIdAndUserId(50L, 3L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.removeMember(1L, 50L, "carol"))
            .isInstanceOf(ResourceNotFoundException.class);
        when(participants.findByConversationIdAndUserId(50L, 2L)).thenReturn(Optional.of(m2));
        service.removeMember(1L, 50L, "bob");
        verify(participants).delete(m2);

        // Leave: creator transfers ownership to earliest remaining member
        when(participants.findByConversationId(50L)).thenReturn(List.of(m3, m2));
        service.leave(1L, 50L);
        assertThat(g.getCreatedBy()).isEqualTo(2L);

        // Leave: creator leaves last (no remaining members)
        g.setCreatedBy(1L);
        when(participants.findByConversationId(50L)).thenReturn(List.of());
        service.leave(1L, 50L);
        assertThat(g.getCreatedBy()).isEqualTo(1L);

        // Leave: non-creator leaves (no ownership transfer)
        service.leave(2L, 50L);
        assertThat(g.getCreatedBy()).isEqualTo(1L);
    }

    @Test
    void enforcesOwnershipGroupKindConnectionBlocksAndMaxMembers() {
        // Non-group (direct conversation has null createdBy) -> 404 on leave & rename
        NetworkConversation dm = new NetworkConversation();
        dm.setId(60L);
        when(conversations.findById(60L)).thenReturn(Optional.of(dm));
        assertThatThrownBy(() -> service.leave(1L, 60L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.rename(1L, 60L, new NetworkMessageDtos.Rename("X")))
            .isInstanceOf(ResourceNotFoundException.class);

        // Non-creator trying to rename -> 409; non-member trying to rename/leave -> 404
        NetworkConversation other = group(61L, 2L);
        when(conversations.findById(61L)).thenReturn(Optional.of(other));
        when(participants.findByConversationIdAndUserId(61L, 1L)).thenReturn(Optional.of(membership(1L, 61L, 1L, null)));
        assertThatThrownBy(() -> service.rename(1L, 61L, new NetworkMessageDtos.Rename("X")))
            .isInstanceOf(InvalidStateException.class);
        when(participants.findByConversationIdAndUserId(61L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.rename(1L, 61L, new NetworkMessageDtos.Rename("X")))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.leave(1L, 61L))
            .isInstanceOf(ResourceNotFoundException.class);

        // Blocked or unconnected member rejected
        when(follows.visibleMany(creator, List.of("bob"))).thenReturn(List.of(bob));
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        when(followRepository.findByFollowerIdAndFollowedIdIn(eq(1L), anyCollection())).thenReturn(List.of());
        when(followRepository.findByFollowerIdInAndFollowedId(anyCollection(), eq(1L))).thenReturn(List.of());
        assertThatThrownBy(() -> service.create(1L, new NetworkMessageDtos.NewGroup("G", List.of("bob"))))
            .isInstanceOf(InvalidStateException.class);

        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());
        assertThatThrownBy(() -> service.create(1L, new NetworkMessageDtos.NewGroup("G", List.of("bob"))))
            .isInstanceOf(InvalidStateException.class);

        // Exceeding MAX_MEMBERS (20) rejected
        List<String> handles = new ArrayList<>();
        List<NetworkMember> batchMembers = new ArrayList<>();
        List<NetworkFollow> connections = new ArrayList<>();
        for (int i = 2; i <= NetworkGroupService.MAX_MEMBERS + 1; i++) {
            String h = "u" + i;
            handles.add(h);
            NetworkMember m = member(i, h);
            batchMembers.add(m);
            NetworkFollow f = new NetworkFollow();
            f.setFollowerId(1L);
            f.setFollowedId((long) i);
            connections.add(f);
        }
        when(follows.visibleMany(creator, handles)).thenReturn(batchMembers);
        when(followRepository.findByFollowerIdAndFollowedIdIn(eq(1L), anyCollection())).thenReturn(connections);
        assertThatThrownBy(() -> service.create(1L, new NetworkMessageDtos.NewGroup("Huge", handles)))
            .isInstanceOf(InvalidStateException.class)
            .hasMessageContaining("20");
    }

    @Test
    void purgeEmptyGroupDeletesReactionsFilesMessagesAndConversation() {
        var msgRepo = mock(dev.swirlit.indezy.repository.NetworkMessageRepository.class);
        var reactRepo = mock(dev.swirlit.indezy.repository.NetworkMessageReactionRepository.class);
        var fileSvc = mock(NetworkFileService.class);
        var netLimits = mock(NetworkLimits.class);
        service.setConversationCleanup(msgRepo, reactRepo, fileSvc);
        service.setNetworkLimits(netLimits);

        NetworkConversation g = group(70L, 1L);
        NetworkConversationMember m1 = membership(10L, 70L, 1L, LocalDateTime.of(2026, 6, 1, 9, 0));
        dev.swirlit.indezy.model.NetworkMessage msg = new dev.swirlit.indezy.model.NetworkMessage();
        msg.setId(501L);
        when(conversations.findById(70L)).thenReturn(Optional.of(g));
        when(participants.findByConversationIdAndUserId(70L, 1L)).thenReturn(Optional.of(m1));
        when(participants.findByConversationId(70L)).thenReturn(List.of());
        when(msgRepo.findByConversationIdOrderByIdAsc(70L)).thenReturn(List.of(msg));

        service.leave(1L, 70L);

        verify(reactRepo).deleteByMessageIdIn(List.of(501L));
        verify(fileSvc).deleteForMessages(List.of(501L));
        verify(msgRepo).deleteByConversationId(70L);
        verify(conversations).delete(g);

        // Empty message list skips reaction/file deletes cleanly
        when(msgRepo.findByConversationIdOrderByIdAsc(70L)).thenReturn(List.of());
        service.leave(1L, 70L);
    }
}
