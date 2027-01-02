package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkFollowRequest;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/**
 * Private cards (see docs/features.md#member-network): a member who turns theirs private approves who follows them, and
 * only their followers read their posts; asking to follow them sends a request they approve or decline. Turning the card
 * public again approves every request waiting.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NetworkFollowRequestService {

    private final NetworkService network;
    private final NetworkMemberRepository members;
    private final NetworkFollowRepository follows;
    private final NetworkFollowRequestRepository requests;
    private final NetworkRestrictionRepository restrictions;
    private final NetworkNotificationService notices;
    private NetworkLimits networkLimits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setNetworkLimits(NetworkLimits limits) {
        this.networkLimits = limits;
    }

    /** The members asking to follow the member, the oldest first, but those blocked either way or away. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.MemberCard> requests(Long userId) {
        network.requireMember(userId);
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        List<Long> requesters = requests.findByMemberIdOrderByCreatedAtAscIdAsc(userId).stream().map(request -> request.getRequesterId())
            .filter(requester -> !blocked.contains(requester)).toList();
        java.util.Map<Long, NetworkDtos.MemberCard> cards = network.activeCards(requesters);
        return requesters.stream().map(cards::get).filter(java.util.Objects::nonNull).toList();
    }

    /** The members the member asked to follow and who have not answered yet, the latest asked first, but those blocked either way or away. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.MemberCard> sent(Long userId) {
        network.requireMember(userId);
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        List<Long> asked = requests.findByRequesterIdOrderByCreatedAtDescIdDesc(userId).stream().map(request -> request.getMemberId())
            .filter(member -> !blocked.contains(member)).toList();
        java.util.Map<Long, NetworkDtos.MemberCard> cards = network.activeCards(asked);
        return asked.stream().map(cards::get).filter(java.util.Objects::nonNull).toList();
    }

    /** Approves a member's request, who then follows and is told, or declines it, untold; answers the requests left. */
    @RetriedOnRace
    @Transactional
    public List<NetworkDtos.MemberCard> answer(Long userId, String handle, boolean approve) {
        return answer(userId, handle, approve, null);
    }

    /** Approves or declines a member's follow request, enforcing an optional optimistic-lock version. */
    @RetriedOnRace
    @Transactional
    public List<NetworkDtos.MemberCard> answer(Long userId, String handle, boolean approve, Long version) {
        network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        NetworkMember requester = network.activeMember(handle);
        NetworkFollowRequest request = requests.findByRequesterIdAndMemberId(requester.getUserId(), userId)
            .orElseThrow(() -> new ResourceNotFoundException("No request from this member"));
        OptimisticLocks.check(NetworkFollowRequest.class, request.getId(), version, request.getVersion());
        if (approve) {
            approve(request);
        }
        requests.delete(request);
        requests.flush();
        return requests(userId);
    }

    /** Turns the member's card private, or public again, approving every request waiting. */
    @Transactional
    public NetworkDtos.Membership setPrivate(Long userId, boolean privateCard) {
        return setPrivate(userId, privateCard, null);
    }

    /** Turns the member's card private or public, enforcing an optional optimistic-lock version. */
    @Transactional
    public NetworkDtos.Membership setPrivate(Long userId, boolean privateCard, Long version) {
        NetworkMember member = network.requireMember(userId);
        if (networkLimits != null) {
            networkLimits.notSuspended(userId);
        }
        OptimisticLocks.check(NetworkMember.class, member.getId(), version, member.getVersion());
        member.setPrivateCard(privateCard);
        members.saveAndFlush(member);
        if (!privateCard) {
            List<NetworkFollowRequest> waiting = requests.findByMemberIdOrderByCreatedAtAscIdAsc(userId);
            if (!waiting.isEmpty()) {
                List<Long> requesterIds = waiting.stream().map(NetworkFollowRequest::getRequesterId).distinct().toList();
                java.util.Set<Long> alreadyFollowing = follows.findByFollowerIdInAndFollowedId(requesterIds, userId).stream()
                    .map(NetworkFollow::getFollowerId)
                    .collect(java.util.stream.Collectors.toSet());
                List<NetworkFollow> toSave = new java.util.ArrayList<>();
                for (NetworkFollowRequest request : waiting) {
                    if (alreadyFollowing.add(request.getRequesterId())) {
                        NetworkFollow follow = new NetworkFollow();
                        follow.setFollowerId(request.getRequesterId());
                        follow.setFollowedId(request.getMemberId());
                        toSave.add(follow);
                    }
                }
                if (!toSave.isEmpty()) {
                    follows.saveAllAndFlush(toSave);
                    List<Long> approvedIds = toSave.stream().map(NetworkFollow::getFollowerId).toList();
                    notices.notifyMany(approvedIds, userId, NetworkNotificationType.FOLLOW_ACCEPTED, null, null);
                }
                requests.deleteAll(waiting);
            }
        }
        log.info("Member {} turned their card {}", userId, privateCard ? "private" : "public");
        return network.membership(userId);
    }

    private void approve(NetworkFollowRequest request) {
        if (follows.findByFollowerIdAndFollowedId(request.getRequesterId(), request.getMemberId()).isEmpty()) {
            NetworkFollow follow = new NetworkFollow();
            follow.setFollowerId(request.getRequesterId());
            follow.setFollowedId(request.getMemberId());
            follows.save(follow);
            notices.notify(request.getRequesterId(), request.getMemberId(), NetworkNotificationType.FOLLOW_ACCEPTED, null);
        }
    }
}
