package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkFollowRequest;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkRestriction;
import dev.swirlit.indezy.model.enums.NetworkRestrictionKind;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkFollowServiceTest {

    @Mock
    private NetworkService network;
    @Mock
    private NetworkFollowRepository follows;
    @Mock
    private NetworkFollowRequestRepository requests;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkLimits limits;
    @Mock
    private NetworkNotificationService notices;

    private NetworkFollowService service;

    @BeforeEach
    void setUp() {
        service = new NetworkFollowService(network, follows, requests, members, restrictions, limits, notices);
    }

    private static NetworkMember member(long userId, String handle, boolean priv) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setHandle(handle);
        m.setActive(true);
        m.setPrivateCard(priv);
        return m;
    }

    private static NetworkDtos.MemberCard card(String handle) {
        return new NetworkDtos.MemberCard(handle, "A", "B", null, null, List.of("Java"), null, false, null, null, List.of(), false);
    }

    @Test
    void coversPrivateFollowAlreadyFollowedPendingRequestAndUnrestrictWhenBlockedOrNot() {
        NetworkMember viewer = member(1L, "alice", false);
        NetworkMember target = member(2L, "bob", true);
        when(network.requireMember(1L)).thenReturn(viewer);
        when(network.activeMember("bob")).thenReturn(target);
        lenient().when(network.card(viewer)).thenReturn(card("alice"));
        lenient().when(network.card(target)).thenReturn(card("bob"));

        // 1. Follow a private member who already has a pending request -> no duplicate request saved
        when(restrictions.findByOwnerIdAndTargetIdAndKind(2L, 1L, NetworkRestrictionKind.BLOCK)).thenReturn(Optional.empty());
        when(restrictions.findByOwnerIdAndTargetIdAndKind(1L, 2L, NetworkRestrictionKind.BLOCK)).thenReturn(Optional.empty());
        when(follows.findByFollowerIdAndFollowedId(1L, 2L)).thenReturn(Optional.empty());
        when(requests.findByRequesterIdAndMemberId(1L, 2L)).thenReturn(Optional.of(new NetworkFollowRequest()));
        assertThat(service.follow(1L, "bob").requested()).isTrue();
        verify(requests, never()).save(any());

        // 2. Follow a private member already followed -> idempotent no-op
        when(follows.findByFollowerIdAndFollowedId(1L, 2L)).thenReturn(Optional.of(new NetworkFollow()));
        assertThat(service.follow(1L, "bob").followed()).isTrue();
        verify(follows, never()).save(any());

        // 3. Unmuting when no restriction exists and target does NOT block viewer -> returns page cleanly
        when(restrictions.findByOwnerIdAndTargetIdAndKind(1L, 2L, NetworkRestrictionKind.MUTE)).thenReturn(Optional.empty());
        assertThat(service.mute(1L, "bob", false).muted()).isFalse();

        // 4. Unmuting when no restriction exists and target BLOCKS viewer -> 404 (does not leak existence)
        when(restrictions.findByOwnerIdAndTargetIdAndKind(2L, 1L, NetworkRestrictionKind.BLOCK))
            .thenReturn(Optional.of(new NetworkRestriction()));
        assertThatThrownBy(() -> service.mute(1L, "bob", false)).isInstanceOf(ResourceNotFoundException.class);
    }
}
