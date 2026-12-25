package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.realtime.NetworkEventHub;
import dev.swirlit.indezy.realtime.NetworkEvents;
import dev.swirlit.indezy.realtime.NetworkPresence;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NetworkLiveServiceTest {

    @Mock
    private NetworkService network;
    @Mock
    private NetworkConversations shared;
    @Mock
    private NetworkConversationMemberRepository participants;
    @Mock
    private NetworkMemberRepository members;
    @Mock
    private NetworkRestrictionRepository restrictions;
    @Mock
    private NetworkEventHub hub;
    @Mock
    private NetworkPresence presence;
    @Mock
    private NetworkEvents events;

    private NetworkLiveService service;

    @BeforeEach
    void setUp() {
        service = new NetworkLiveService(network, shared, participants, members, restrictions, hub, presence, events);
    }

    @Test
    void opensStreamBroadcastsTypingWithPrivacyFiltersAndUpdatesMessagingSettings() {
        NetworkMember me = member(1L, true, true);
        when(network.requireMember(1L)).thenReturn(me);
        SseEmitter emitter = new SseEmitter();
        when(hub.open(1L)).thenReturn(emitter);
        assertThat(service.stream(1L)).isSameAs(emitter);
        verify(presence).seen(1L);

        // Typing hidden -> early return
        me.setTypingShown(false);
        service.typing(1L, 50L);
        verify(events, never()).typing(org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.anyString());

        // Typing shown -> filters self, blocked, inactive, and typing-off peers
        me.setTypingShown(true);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        when(participants.findByConversationId(50L)).thenReturn(List.of(
            participant(1L), participant(2L), participant(3L), participant(4L), participant(5L), participant(6L)));
        when(members.findByUserId(3L)).thenReturn(Optional.of(member(3L, true, true)));
        when(members.findByUserId(4L)).thenReturn(Optional.of(member(4L, false, true)));
        when(members.findByUserId(5L)).thenReturn(Optional.of(member(5L, true, false)));
        when(members.findByUserId(6L)).thenReturn(Optional.empty());
        NetworkDtos.MemberCard card = new NetworkDtos.MemberCard("alice", "Alice", "L", null, null, List.of(), null, false, null, null,
            List.of(), false);
        when(shared.card(1L)).thenReturn(Optional.of(card));
        service.typing(1L, 50L);
        verify(events).typing(List.of(3L), 50L, "Alice");

        // messaging() & saveMessaging() with all-null vs all-set fields
        NetworkMessageDtos.Messaging before = service.messaging(1L);
        assertThat(service.saveMessaging(1L, new NetworkMessageDtos.Messaging(null, null, null, null))).isEqualTo(before);
        NetworkMessageDtos.Messaging updated = service.saveMessaging(1L, new NetworkMessageDtos.Messaging(false, false, false, false));
        assertThat(updated).isEqualTo(new NetworkMessageDtos.Messaging(false, false, false, false));
    }

    private static NetworkMember member(long userId, boolean active, boolean typing) {
        NetworkMember m = new NetworkMember();
        m.setUserId(userId);
        m.setActive(active);
        m.setTypingShown(typing);
        return m;
    }

    private static NetworkConversationMember participant(long userId) {
        NetworkConversationMember p = new NetworkConversationMember();
        p.setUserId(userId);
        return p;
    }
}
