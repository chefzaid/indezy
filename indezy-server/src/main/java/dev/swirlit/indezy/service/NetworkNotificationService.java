package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkNotification;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.realtime.NetworkEvents;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The network's notification centre (see docs/features.md#member-network): follows, likes, comments, replies, mentions
 * and reposts, kept for their recipient unless they turned that kind off or a block stands between the two, grouped as
 * they read and marked read together.
 */
@Service
@RequiredArgsConstructor
public class NetworkNotificationService {

    static final int READ_BACK = 200;
    static final int GROUPS_SHOWN = 30;
    static final int ACTORS_SHOWN = 3;
    static final int MAX_MENTIONS = 10;
    /** The start of the post a notification is about: enough to tell which, on one line, every notification the same height. */
    private static final int EXCERPT = 120;
    /** An @handle not inside a word or an address. */
    private static final Pattern MENTION = Pattern.compile("(?<![\\p{L}\\p{N}_@.])@([a-z][a-z0-9_]{2,29})");
    /** Kinds told once per member and post (or once per member for a follow), whatever happens after. */
    private static final Set<NetworkNotificationType> ONCE = EnumSet.of(NetworkNotificationType.FOLLOW, NetworkNotificationType.FOLLOW_REQUEST,
        NetworkNotificationType.FOLLOW_ACCEPTED, NetworkNotificationType.LIKE,
        NetworkNotificationType.COMMENT_LIKE, NetworkNotificationType.REPOST);
    /** The moderators' word, told whatever the settings, by no member. */
    static final Set<NetworkNotificationType> MODERATION_TYPES = EnumSet.of(NetworkNotificationType.WARNED,
        NetworkNotificationType.CONTENT_REMOVED, NetworkNotificationType.SUSPENDED, NetworkNotificationType.REPORT_ACTED,
        NetworkNotificationType.REPORT_DISMISSED);

    private final NetworkCommunityRepository communities;
    private final NetworkIdeaRepository ideas;
    private final NetworkMeetupRepository meetups;
    private final NetworkService network;
    private final NetworkMemberRepository members;
    private final NetworkNotificationRepository notifications;
    private final NetworkRestrictionRepository restrictions;
    private final NetworkPostRepository posts;
    private final NetworkEvents events;
    private NetworkCommunityMemberRepository communityMembers;
    private NetworkFollowRepository followRepository;
    private AdminService admin;

    @Autowired(required = false)
    void setPrivacyDependencies(NetworkCommunityMemberRepository cmRepo, NetworkFollowRepository fRepo,
                                AdminService adminService) {
        this.communityMembers = cmRepo;
        this.followRepository = fRepo;
        this.admin = adminService;
    }

    /** Tells the recipient, unless it is the actor, they are away or turned the kind off, or a block stands between them. */
    void notify(Long recipientId, Long actorId, NetworkNotificationType type, Long postId) {
        notify(recipientId, actorId, type, postId, null);
    }

    /** Tells a member of a community's activity: a post in it, a request to join, an answer, being named a moderator. */
    void notify(Long recipientId, Long actorId, NetworkNotificationType type, Long postId, Long communityId) {
        if (recipientId == null || recipientId.equals(actorId)) {
            return;
        }
        Optional<NetworkMember> recipient = members.findByUserId(recipientId).filter(NetworkMember::isActive);
        if (recipient.isEmpty() || off(recipient.get()).contains(type) || restrictions.blockedEitherWay(recipientId).contains(actorId)) {
            return;
        }
        if (ONCE.contains(type) && (postId == null ? notifications.existsByRecipientIdAndActorIdAndTypeAndPostIdIsNull(recipientId, actorId, type) :
                notifications.existsByRecipientIdAndActorIdAndTypeAndPostId(recipientId, actorId, type, postId))) {
            return;
        }
        NetworkNotification notification = new NetworkNotification();
        notification.setRecipientId(recipientId);
        notification.setActorId(actorId);
        notification.setType(type);
        notification.setPostId(postId);
        notification.setCommunityId(communityId);
        notifications.save(notification);
        events.notice(recipientId);
    }

    /** Tells many recipients of a community's activity in one batched read and save. */
    void notifyMany(Collection<Long> recipientIds, Long actorId, NetworkNotificationType type, Long postId, Long communityId) {
        if (recipientIds == null || recipientIds.isEmpty()) {
            return;
        }
        List<Long> candidates = recipientIds.stream()
            .filter(id -> id != null && !id.equals(actorId))
            .distinct()
            .toList();
        if (candidates.isEmpty()) {
            return;
        }
        Set<Long> blocked = actorId == null ? Set.of() : Set.copyOf(restrictions.blockedEitherWay(actorId));
        List<NetworkMember> eligible = members.findByUserIdInAndActiveTrue(candidates).stream()
            .filter(recipient -> !blocked.contains(recipient.getUserId()) && !off(recipient).contains(type))
            .toList();
        if (eligible.isEmpty()) {
            return;
        }
        Set<Long> alreadyNotified = Set.of();
        if (ONCE.contains(type)) {
            List<Long> eligibleIds = eligible.stream().map(NetworkMember::getUserId).toList();
            List<Long> existing = postId == null ?
                notifications.findExistingRecipientsWithoutPost(eligibleIds, actorId, type) :
                notifications.findExistingRecipients(eligibleIds, actorId, type, postId);
            alreadyNotified = existing == null || existing.isEmpty() ? Set.of() : Set.copyOf(existing);
        }
        List<NetworkNotification> batch = new ArrayList<>();
        for (NetworkMember recipient : eligible) {
            Long recipientId = recipient.getUserId();
            if (alreadyNotified.contains(recipientId)) {
                continue;
            }
            NetworkNotification notification = new NetworkNotification();
            notification.setRecipientId(recipientId);
            notification.setActorId(actorId);
            notification.setType(type);
            notification.setPostId(postId);
            notification.setCommunityId(communityId);
            batch.add(notification);
        }
        if (!batch.isEmpty()) {
            notifications.saveAll(batch);
            batch.forEach(saved -> events.notice(saved.getRecipientId()));
        }
    }

    /**
     * Tells a member who voted for an idea that it moved on, unless they are away or turned the kind off; kept as by
     * themselves, since the administrators answer for Indezy, not as members.
     */
    void idea(Long recipientId, Long ideaId) {
        system(recipientId, NetworkNotificationType.IDEA_STATUS, ideaId, null);
    }

    /** Tells many voters in one batched query and insert that an idea changed status. */
    void ideas(Collection<Long> recipientIds, Long ideaId) {
        systemMany(recipientIds, NetworkNotificationType.IDEA_STATUS, ideaId, null);
    }

    /** Tells a member who answered an event that it starts within a day, or was cancelled; kept as by themselves. */
    void meetup(Long recipientId, NetworkNotificationType type, Long meetupId) {
        system(recipientId, type, null, meetupId);
    }

    /** Tells many attendees of an event in one batched query and insert. */
    void meetups(Collection<Long> recipientIds, NetworkNotificationType type, Long meetupId) {
        systemMany(recipientIds, type, null, meetupId);
    }

    /** Tells a member watching a company that a new community review was published for it. */
    void watchedCompanyReview(Long recipientId) {
        system(recipientId, NetworkNotificationType.WATCHED_COMPANY_REVIEW, null, null);
    }

    /** Tells many members watching a company in one batched query and insert. */
    void watchedCompanyReviews(Collection<Long> recipientIds) {
        systemMany(recipientIds, NetworkNotificationType.WATCHED_COMPANY_REVIEW, null, null);
    }

    private void system(Long recipientId, NetworkNotificationType type, Long ideaId, Long meetupId) {
        Optional<NetworkMember> recipient = members.findByUserId(recipientId).filter(NetworkMember::isActive);
        if (recipient.isEmpty() || off(recipient.get()).contains(type)) {
            return;
        }
        NetworkNotification notification = new NetworkNotification();
        notification.setRecipientId(recipientId);
        notification.setActorId(recipientId);
        notification.setType(type);
        notification.setIdeaId(ideaId);
        notification.setMeetupId(meetupId);
        notifications.save(notification);
        events.notice(recipientId);
    }

    private void systemMany(Collection<Long> recipientIds, NetworkNotificationType type, Long ideaId, Long meetupId) {
        if (recipientIds == null || recipientIds.isEmpty()) {
            return;
        }
        List<Long> candidates = recipientIds.stream().filter(Objects::nonNull).distinct().toList();
        if (candidates.isEmpty()) {
            return;
        }
        List<NetworkNotification> batch = new ArrayList<>();
        for (NetworkMember recipient : members.findByUserIdInAndActiveTrue(candidates)) {
            if (off(recipient).contains(type)) {
                continue;
            }
            NetworkNotification notification = new NetworkNotification();
            notification.setRecipientId(recipient.getUserId());
            notification.setActorId(recipient.getUserId());
            notification.setType(type);
            notification.setIdeaId(ideaId);
            notification.setMeetupId(meetupId);
            batch.add(notification);
        }
        if (!batch.isEmpty()) {
            notifications.saveAll(batch);
            batch.forEach(saved -> events.notice(saved.getRecipientId()));
        }
    }

    /** Tells a member the moderators' decision; kept as by themselves, since no member acted. */
    void moderation(Long recipientId, NetworkNotificationType type) {
        NetworkNotification notification = new NetworkNotification();
        notification.setRecipientId(recipientId);
        notification.setActorId(recipientId);
        notification.setType(type);
        notifications.save(notification);
        events.notice(recipientId);
    }

    /** Tells each member the text mentions by their @handle, up to {@value #MAX_MENTIONS}. */
    void mentions(String text, Long actorId, Long postId) {
        mentions(text, actorId, postId, null);
    }

    /**
     * Tells each member the text mentions by their @handle, scoped to members who can read the post
     * (active members of a private community, and approved followers of a private author).
     */
    void mentions(String text, Long actorId, Long postId, Long communityId) {
        notifyMentions(extractMentions(text), actorId, postId, communityId);
    }

    /** Tells only members whose @handle was newly added in an edited post. */
    void newMentions(String previousText, String nextText, Long actorId, Long postId, Long communityId) {
        Set<String> added = new LinkedHashSet<>(extractMentions(nextText));
        added.removeAll(extractMentions(previousText));
        if (!added.isEmpty()) {
            notifyMentions(added, actorId, postId, communityId);
        }
    }

    static Set<String> extractMentions(String text) {
        Set<String> handles = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return handles;
        }
        Matcher matcher = MENTION.matcher(text);
        while (matcher.find() && handles.size() < MAX_MENTIONS) {
            handles.add(matcher.group(1));
        }
        return handles;
    }

    private void notifyMentions(Set<String> handles, Long actorId, Long postId, Long communityId) {
        if (handles.isEmpty()) {
            return;
        }
        List<NetworkMember> mentioned = members.findByHandleInAndActiveTrue(handles);
        if (mentioned.isEmpty()) {
            return;
        }
        boolean privateCommunity = communityId != null && communities.findById(communityId).map(NetworkCommunity::isPrivate).orElse(false);
        boolean privateAuthor = members.findByUserId(actorId).map(member -> Boolean.TRUE.equals(member.getPrivateCard())).orElse(false);
        NetworkCommunityMemberRepository cmRepo = this.communityMembers;
        NetworkFollowRepository fRepo = this.followRepository;
        AdminService adminService = this.admin;
        List<Long> recipientIds = mentioned.stream().map(NetworkMember::getUserId).distinct().toList();
        Set<Long> inCommunityIds = privateCommunity && cmRepo != null ?
            cmRepo.findByCommunityIdAndUserIdIn(communityId, recipientIds).stream()
                .filter(m -> !m.isRemoved() && !m.isPending())
                .map(dev.swirlit.indezy.model.NetworkCommunityMember::getUserId)
                .collect(Collectors.toSet()) :
            Set.of();
        Set<Long> followerIds = privateAuthor && fRepo != null ?
            fRepo.findByFollowerIdInAndFollowedId(recipientIds, actorId).stream()
                .map(dev.swirlit.indezy.model.NetworkFollow::getFollowerId)
                .collect(Collectors.toSet()) :
            Set.of();
        for (NetworkMember member : mentioned) {
            Long recipientId = member.getUserId();
            if (privateCommunity && cmRepo != null && (adminService == null || !adminService.isAdmin(recipientId)) &&
                    !inCommunityIds.contains(recipientId)) {
                continue;
            }
            if (privateAuthor && fRepo != null && !recipientId.equals(actorId) && !followerIds.contains(recipientId)) {
                continue;
            }
            notify(recipientId, actorId, NetworkNotificationType.MENTION, postId);
        }
    }

    /** The member's notifications, grouped, the newest group first; those of members away or blocked either way left out. */
    @Transactional(readOnly = true)
    public List<NetworkDtos.NotificationGroup> list(Long userId) {
        network.requireMember(userId);
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        Map<String, List<NetworkNotification>> groups = new LinkedHashMap<>();
        for (NetworkNotification notification : notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, READ_BACK))) {
            if (!blocked.contains(notification.getActorId())) {
                groups.computeIfAbsent(notification.getType() + ":" + notification.getPostId() + ":" + notification.getCommunityId() + ":" +
                    notification.getIdeaId() + ":" + notification.getMeetupId() + ":" + notification.isRead(), key -> new ArrayList<>()).add(notification);
            }
        }
        // The actors' cards and the posts' excerpts read together, not one group at a time.
        Map<Long, NetworkDtos.MemberCard> cards = network.activeCards(groups.values().stream().flatMap(List::stream)
            .map(NetworkNotification::getActorId).toList());
        Map<Long, String> excerpts = new LinkedHashMap<>();
        Set<Long> closed = closedCommunities(userId);
        List<dev.swirlit.indezy.model.NetworkPost> referencedPosts = posts.findAllById(groups.values().stream()
            .map(List::getFirst).map(NetworkNotification::getPostId).filter(Objects::nonNull).distinct().toList());
        Set<Long> lockedAuthors = lockedAuthorsFor(userId, referencedPosts);
        referencedPosts.forEach(post -> {
            boolean hidden = blocked.contains(post.getAuthorId()) || lockedAuthors.contains(post.getAuthorId()) ||
                (post.getCommunityId() != null && closed.contains(post.getCommunityId()));
            if (!hidden) {
                excerpts.put(post.getId(), excerpt(post.getText()));
            }
        });
        // Preload referenced ideas, meetups, and communities in single batched IN queries instead of per-group N+1 lookups.
        List<Long> ideaIds = groups.values().stream().map(List::getFirst)
            .filter(n -> n.getType() == NetworkNotificationType.IDEA_STATUS && n.getIdeaId() != null)
            .map(NetworkNotification::getIdeaId).distinct().toList();
        Map<Long, NetworkDtos.IdeaRef> ideaRefs = new LinkedHashMap<>();
        if (!ideaIds.isEmpty()) {
            ideas.findAllById(ideaIds).forEach(found ->
                ideaRefs.put(found.getId(), new NetworkDtos.IdeaRef(found.getId(), found.getTitle(), found.getStatus())));
        }
        List<Long> meetupIds = groups.values().stream().map(List::getFirst)
            .map(NetworkNotification::getMeetupId).filter(Objects::nonNull).distinct().toList();
        Map<Long, NetworkDtos.MeetupRef> meetupRefs = new LinkedHashMap<>();
        if (!meetupIds.isEmpty()) {
            meetups.findAllById(meetupIds).forEach(found ->
                meetupRefs.put(found.getId(), new NetworkDtos.MeetupRef(found.getId(), found.getTitle(), found.getStartsAt())));
        }
        List<Long> communityIds = groups.values().stream().map(List::getFirst)
            .map(NetworkNotification::getCommunityId).filter(Objects::nonNull).distinct().toList();
        Map<Long, NetworkDtos.CommunityRef> places = new LinkedHashMap<>();
        if (!communityIds.isEmpty()) {
            communities.findAllById(communityIds).forEach(found ->
                places.put(found.getId(), new NetworkDtos.CommunityRef(found.getSlug(), found.getName())));
        }
        return groups.values().stream().map(group -> {
            NetworkNotification latest = group.getFirst();
            if (latest.getType() == NetworkNotificationType.IDEA_STATUS) {
                NetworkDtos.IdeaRef idea = latest.getIdeaId() == null ? null : ideaRefs.get(latest.getIdeaId());
                return idea == null ? null : new NetworkDtos.NotificationGroup(latest.getType(), null, null, List.of(), group.size(),
                    latest.getCreatedAt(), latest.isRead(), null, idea, null);
            }
            if (latest.getMeetupId() != null) {
                NetworkDtos.MeetupRef meetup = meetupRefs.get(latest.getMeetupId());
                return meetup == null ? null : new NetworkDtos.NotificationGroup(latest.getType(), null, null, List.of(), group.size(),
                    latest.getCreatedAt(), latest.isRead(), null, null, meetup);
            }
            if (MODERATION_TYPES.contains(latest.getType())) {
                return new NetworkDtos.NotificationGroup(latest.getType(), null, null, List.of(), group.size(), latest.getCreatedAt(),
                    latest.isRead());
            }
            List<NetworkDtos.MemberCard> actors = group.stream().map(NetworkNotification::getActorId).distinct()
                .map(cards::get).filter(Objects::nonNull).toList();
            String excerpt = latest.getPostId() == null ? null : excerpts.get(latest.getPostId());
            NetworkDtos.CommunityRef place = latest.getCommunityId() == null ? null : places.get(latest.getCommunityId());
            return actors.isEmpty() ? null : new NetworkDtos.NotificationGroup(latest.getType(), latest.getPostId(), excerpt,
                actors.stream().limit(ACTORS_SHOWN).toList(), actors.size(), latest.getCreatedAt(), latest.isRead(), place, null, null);
        }).filter(Objects::nonNull).limit(GROUPS_SHOWN).toList();
    }

    @Transactional(readOnly = true)
    public long unread(Long userId) {
        network.requireMember(userId);
        return notifications.countByRecipientIdAndReadFalse(userId);
    }

    @Transactional
    public void markRead(Long userId) {
        network.requireMember(userId);
        notifications.markRead(userId);
    }

    /** Deletes a group of the reader's notifications: those of a kind about a post, or about none. */
    @Transactional
    public void dismiss(Long userId, NetworkNotificationType type, Long postId) {
        network.requireMember(userId);
        if (postId == null) {
            notifications.dismissWithoutPost(userId, type);
        } else {
            notifications.dismiss(userId, type, postId);
        }
    }

    @Transactional(readOnly = true)
    public NetworkDtos.NotificationSettings settings(Long userId) {
        NetworkMember member = network.requireMember(userId);
        return new NetworkDtos.NotificationSettings(List.copyOf(off(member)), List.copyOf(emailed(member)));
    }

    private NetworkLimits limits;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLimits(NetworkLimits limits) {
        this.limits = limits;
    }

    /** Turns off the kinds named, and on the others. */
    @Transactional
    public NetworkDtos.NotificationSettings saveSettings(Long userId, NetworkDtos.NotificationSettings settings) {
        NetworkMember member = network.requireMember(userId);
        if (limits != null) {
            limits.notSuspended(userId);
        }
        List<NetworkNotificationType> off = settings.off() == null ? List.of() : settings.off();
        member.setNotificationsOff(off.stream().filter(type -> !MODERATION_TYPES.contains(type)).distinct().sorted()
            .map(Enum::name).collect(Collectors.joining(",")));
        if (settings.emailed() != null) {
            // A kind turned off is emailed no more.
            member.setNotificationsEmailed(settings.emailed().stream()
                .filter(type -> !MODERATION_TYPES.contains(type) && !off.contains(type))
                .distinct().sorted().map(Enum::name).collect(Collectors.joining(",")));
        }
        members.saveAndFlush(member);
        return settings(userId);
    }

    private static Set<NetworkNotificationType> off(NetworkMember member) {
        return kinds(member.getNotificationsOff());
    }

    /** The kinds the member also has emailed, but those turned off. */
    static Set<NetworkNotificationType> emailed(NetworkMember member) {
        Set<NetworkNotificationType> emailed = kinds(member.getNotificationsEmailed());
        emailed.removeAll(kinds(member.getNotificationsOff()));
        return emailed;
    }

    private static Set<NetworkNotificationType> kinds(String names) {
        Set<NetworkNotificationType> types = EnumSet.noneOf(NetworkNotificationType.class);
        if (names != null && !names.isBlank()) {
            Arrays.stream(names.split(",")).map(String::strip).filter(name -> !name.isEmpty())
                .forEach(name -> types.add(NetworkNotificationType.valueOf(name)));
        }
        return types;
    }

    private Set<Long> lockedAuthorsFor(Long viewerId, List<dev.swirlit.indezy.model.NetworkPost> referencedPosts) {
        NetworkFollowRepository fRepo = this.followRepository;
        if (fRepo == null || referencedPosts.isEmpty()) {
            return Set.of();
        }
        List<Long> authorIds = referencedPosts.stream().map(dev.swirlit.indezy.model.NetworkPost::getAuthorId)
            .filter(id -> id != null && !id.equals(viewerId)).distinct().toList();
        if (authorIds.isEmpty()) {
            return Set.of();
        }
        List<Long> privateAuthors = members.findByUserIdInAndActiveTrue(authorIds).stream()
            .filter(member -> Boolean.TRUE.equals(member.getPrivateCard()))
            .map(NetworkMember::getUserId).toList();
        if (privateAuthors.isEmpty()) {
            return Set.of();
        }
        Set<Long> followed = fRepo.findByFollowerIdAndFollowedIdIn(viewerId, privateAuthors).stream()
            .map(dev.swirlit.indezy.model.NetworkFollow::getFollowedId).collect(Collectors.toSet());
        return privateAuthors.stream().filter(id -> !followed.contains(id)).collect(Collectors.toSet());
    }

    private Set<Long> closedCommunities(Long userId) {
        NetworkCommunityMemberRepository cmRepo = this.communityMembers;
        AdminService adminService = this.admin;
        if (cmRepo == null || (adminService != null && adminService.isAdmin(userId))) {
            return Set.of();
        }
        List<NetworkCommunity> priv = communities.findByPrivateCommunityTrue();
        if (priv.isEmpty()) {
            return Set.of();
        }
        Set<Long> in = cmRepo.findByUserIdAndRemovedFalse(userId).stream()
            .filter(m -> !m.isPending()).map(NetworkCommunityMember::getCommunityId).collect(Collectors.toSet());
        return priv.stream().map(NetworkCommunity::getId).filter(id -> !in.contains(id)).collect(Collectors.toSet());
    }

    private static String excerpt(String text) {
        return text == null ? null : text.length() > EXCERPT ? text.substring(0, EXCERPT - 1) + "…" : text;
    }
}
