package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkMessageDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.realtime.NetworkEvents;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Group conversations (see docs/features.md#member-network): a member names a group and adds up to 19 members, each
 * following them or followed by them, for a collective or a mission team; its creator renames it and adds members, every member writes in it and
 * may leave it.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkGroupService {

    static final int MAX_MEMBERS = 20;

    private final NetworkService network;
    private final NetworkFollowService follows;
    private final NetworkConversationService conversationService;
    private final NetworkMessageLimits limits;
    private final NetworkConversationRepository conversations;
    private final NetworkConversationMemberRepository participants;
    private final NetworkFollowRepository followRepository;
    private final NetworkRestrictionRepository restrictions;
    private final NetworkEvents events;
    private NetworkLimits networkLimits;
    private dev.swirlit.indezy.repository.NetworkMessageRepository messageRepository;
    private dev.swirlit.indezy.repository.NetworkMessageReactionRepository reactionRepository;
    private NetworkFileService fileService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNetworkLimits(NetworkLimits nl) {
        this.networkLimits = nl;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setConversationCleanup(dev.swirlit.indezy.repository.NetworkMessageRepository msgs,
                                dev.swirlit.indezy.repository.NetworkMessageReactionRepository reacts,
                                NetworkFileService files) {
        this.messageRepository = msgs;
        this.reactionRepository = reacts;
        this.fileService = files;
    }

    /** Creates a group with its name and members, each following the reader or followed by them. */
    @Transactional
    public NetworkMessageDtos.Conversation create(Long userId, NetworkMessageDtos.NewGroup request) {
        NetworkMember creator = network.requireMember(userId);
        Set<Long> added = joining(creator, request.handles(), Set.of(userId));
        limits.conversation(userId);
        NetworkConversation group = new NetworkConversation();
        group.setCreatedBy(userId);
        group.setTitle(request.title().strip());
        conversations.save(group);
        Set<Long> initialMembers = new LinkedHashSet<>();
        initialMembers.add(userId);
        initialMembers.addAll(added);
        addAll(group, initialMembers);
        log.info("Member {} created group {} with {} members", userId, group.getId(), added.size() + 1);
        changed(group.getId(), List.of());
        return conversationService.view(group, userId);
    }

    /** Adds members to the reader's own group, each following them or followed by them, up to 20 members in all. */
    @Transactional
    public NetworkMessageDtos.Conversation addMembers(Long userId, Long groupId, NetworkMessageDtos.NewMembers request) {
        return addMembers(userId, groupId, request, null);
    }

    /** Adds members to the reader's own group, enforcing an optional optimistic-lock version on the group conversation. */
    @Transactional
    public NetworkMessageDtos.Conversation addMembers(Long userId, Long groupId, NetworkMessageDtos.NewMembers request, Long version) {
        NetworkMember creator = network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkConversation group = ownGroup(userId, groupId);
        OptimisticLocks.check(group, version);
        Set<Long> present = new LinkedHashSet<>(participants.findByConversationId(groupId).stream().map(NetworkConversationMember::getUserId).toList());
        Set<Long> added = joining(creator, request.handles(), present);
        addAll(group, added);
        changed(groupId, List.of());
        return conversationService.view(group, userId);
    }

    /** Renames the reader's own group. */
    @Transactional
    public NetworkMessageDtos.Conversation rename(Long userId, Long groupId, NetworkMessageDtos.Rename request) {
        network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkConversation group = ownGroup(userId, groupId);
        OptimisticLocks.check(group, request.version());
        group.setTitle(request.title().strip());
        conversations.saveAndFlush(group);
        changed(groupId, List.of());
        return conversationService.view(group, userId);
    }

    /** Removes another member from the reader's own group (creator only). */
    @Transactional
    public NetworkMessageDtos.Conversation removeMember(Long userId, Long groupId, String handle) {
        return removeMember(userId, groupId, handle, null);
    }

    /** Removes another member from the reader's own group (creator only), enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkMessageDtos.Conversation removeMember(Long userId, Long groupId, String handle, Long version) {
        NetworkMember creator = network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkConversation group = ownGroup(userId, groupId);
        OptimisticLocks.check(group, version);
        NetworkMember target = follows.visible(creator, handle.strip().toLowerCase(Locale.ROOT));
        if (target.getUserId().equals(userId)) {
            throw new InvalidStateException("Use leave to exit your own group");
        }
        NetworkConversationMember membership = participants.findByConversationIdAndUserId(groupId, target.getUserId())
            .orElseThrow(() -> new ResourceNotFoundException("Member not in group"));
        participants.delete(membership);
        participants.flush();
        log.info("Creator {} removed member {} from group {}", userId, target.getUserId(), groupId);
        changed(groupId, List.of(target.getUserId()));
        return conversationService.view(group, userId);
    }

    /** Leaves a group: its messages stay for the others; when the creator leaves, ownership transfers to the earliest remaining member. */
    @Transactional
    public void leave(Long userId, Long groupId) {
        network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkConversation group = conversations.findById(groupId).filter(NetworkConversation::isGroup)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND));
        participants.delete(participants.findByConversationIdAndUserId(group.getId(), userId)
            .orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND)));
        participants.flush();
        List<NetworkConversationMember> remaining = participants.findByConversationId(groupId).stream()
            .sorted(java.util.Comparator.comparing(NetworkConversationMember::getCreatedAt,
                java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(NetworkConversationMember::getId, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
            .toList();
        if (remaining.isEmpty()) {
            purgeEmptyGroup(group);
        } else if (userId.equals(group.getCreatedBy())) {
            group.setCreatedBy(remaining.getFirst().getUserId());
            conversations.saveAndFlush(group);
        }
        log.info("Member {} left group {}", userId, groupId);
        changed(groupId, List.of(userId));
    }

    private void purgeEmptyGroup(NetworkConversation group) {
        if (messageRepository != null) {
            List<Long> messageIds = messageRepository.findByConversationIdOrderByIdAsc(group.getId()).stream()
                .map(dev.swirlit.indezy.model.NetworkMessage::getId).toList();
            if (!messageIds.isEmpty()) {
                if (reactionRepository != null) {
                    reactionRepository.deleteByMessageIdIn(messageIds);
                }
                if (fileService != null) {
                    fileService.deleteForMessages(messageIds);
                }
            }
            messageRepository.deleteByConversationId(group.getId());
        }
        conversations.delete(group);
    }

    /** A group the reader created; not found for another's or a conversation between two, refused once they left it. */
    private NetworkConversation ownGroup(Long userId, Long groupId) {
        NetworkConversation group = conversations.findById(groupId).filter(NetworkConversation::isGroup)
            .filter(found -> participants.findByConversationIdAndUserId(found.getId(), userId).isPresent())
            .orElseThrow(() -> new ResourceNotFoundException(NetworkConversations.NOT_FOUND));
        if (!group.getCreatedBy().equals(userId)) {
            throw new InvalidStateException("Only the group's creator names it and adds members");
        }
        return group;
    }

    /**
     * The members the handles name, but those already in: each in the network, following the creator or followed by them,
     * neither blocking the other; refused (409) with the first handle that is not.
     */
    private Set<Long> joining(NetworkMember creator, List<String> handles, Set<Long> present) {
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(creator.getUserId()));
        List<NetworkMember> candidates = new java.util.ArrayList<>();
        for (NetworkMember member : follows.visibleMany(creator, handles)) {
            if (!present.contains(member.getUserId())) {
                candidates.add(member);
            }
        }
        List<Long> candidateIds = candidates.stream().map(NetworkMember::getUserId).distinct().toList();
        Set<Long> connected = new java.util.HashSet<>();
        if (!candidateIds.isEmpty()) {
            followRepository.findByFollowerIdAndFollowedIdIn(creator.getUserId(), candidateIds)
                .forEach(follow -> connected.add(follow.getFollowedId()));
            followRepository.findByFollowerIdInAndFollowedId(candidateIds, creator.getUserId())
                .forEach(follow -> connected.add(follow.getFollowerId()));
        }
        Set<Long> joining = new LinkedHashSet<>();
        for (NetworkMember member : candidates) {
            if (blocked.contains(member.getUserId()) || !connected.contains(member.getUserId())) {
                throw new InvalidStateException("Every member of a group follows its creator or is followed by them: @" +
                    member.getHandle() + " is neither");
            }
            joining.add(member.getUserId());
        }
        if (present.size() + joining.size() > MAX_MEMBERS) {
            throw new InvalidStateException("A group has 20 members at most");
        }
        return joining;
    }

    /** Tells the group's members, and those who just left it, that it changed. */
    private void changed(Long groupId, List<Long> left) {
        Set<Long> told = new LinkedHashSet<>(left);
        participants.findByConversationId(groupId).forEach(participant -> told.add(participant.getUserId()));
        events.message(told, groupId);
    }

    private void addAll(NetworkConversation group, Set<Long> userIds) {
        if (userIds.isEmpty()) {
            return;
        }
        List<NetworkConversationMember> rows = userIds.stream().map(memberId -> {
            NetworkConversationMember participant = new NetworkConversationMember();
            participant.setConversationId(group.getId());
            participant.setUserId(memberId);
            return participant;
        }).toList();
        participants.saveAll(rows);
    }
}
