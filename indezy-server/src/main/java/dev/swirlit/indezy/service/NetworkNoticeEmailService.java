package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.MailException;
import dev.swirlit.indezy.mail.NetworkNoticeEmailComposer;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkNotification;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Emails a member the network notifications of the kinds they chose (see docs/features.md#member-network), still unread an
 * hour after they came: one email for all, grouped as on the notifications page, at most every three hours. Each email
 * is claimed before it is sent (the notifications marked emailed in a transaction the member's version guards), so two
 * replicas never send it twice, and given back when Resend refuses it. Nothing is sent while no Resend key is set or the
 * network is off.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NetworkNoticeEmailService {

    static final Duration UNREAD_FOR = Duration.ofHours(1);
    static final Duration AT_MOST_EVERY = Duration.ofHours(3);
    static final int GROUPS_SHOWN = 10;
    static final int EXCERPT = 60;
    private static final int MAX_TOKEN_LENGTH = 64;

    /** An email claimed for sending, and what it marked, to give back. */
    private record Claim(Email email, Instant previousSentAt, List<Long> marked) {
    }

    private final NetworkService network;
    private final NetworkMemberRepository members;
    private final NetworkNotificationRepository notifications;
    private final NetworkRestrictionRepository restrictions;
    private final NetworkPostRepository posts;
    private final NetworkIdeaRepository ideas;
    private final NetworkMeetupRepository meetups;
    private final UserRepository users;
    private final NetworkNoticeEmailComposer composer;
    private final FeatureFlagService flags;
    private final ResendMailer mailer;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private EmailUnsubscribeService unsubscribeAllService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setUnsubscribeAllService(EmailUnsubscribeService service) {
        this.unsubscribeAllService = service;
    }

    /** Status returned to the no-login browser unsubscribe page for network notification emails. */
    public record UnsubscribeStatus(boolean subscribed, DocumentLanguage language) {
    }

    public int sendDue() throws InterruptedException {
        return send(clock.instant());
    }

    /** Sends the emails due at {@code now}: for the notifications unread an hour before it; how many were sent. */
    public int send(Instant now) throws InterruptedException {
        if (!mailer.configured() || !flags.isEnabled(FeatureFlag.SOCIAL_NETWORK)) {
            return 0;
        }
        // Creation times are written in the server's zone.
        LocalDateTime before = LocalDateTime.ofInstant(now.minus(UNREAD_FOR), ZoneId.systemDefault());
        int sent = 0;
        for (Long userId : notifications.recipientsToEmail(before)) {
            try {
                Claim claim = transactions.execute(status -> claim(userId, before, now));
                if (claim == null) {
                    continue;
                }
                try {
                    mailer.send(claim.email());
                    sent++;
                } catch (MailException e) {
                    transactions.executeWithoutResult(status -> giveBack(userId, claim));
                    log.warn("Account {}'s notifications email was not sent: {}", userId, e.getMessage());
                }
            } catch (OptimisticLockingFailureException e) {
                log.debug("Account {}'s notifications email was claimed elsewhere", userId);
            }
        }
        return sent;
    }

    /** Status of network notification emails for the given browser unsubscribe token. */
    @Transactional(readOnly = true)
    public UnsubscribeStatus describe(String token) {
        User user = byToken(token);
        boolean subscribed = members.findByUserId(user.getId())
            .map(member -> !NetworkNotificationService.emailed(member).isEmpty()).orElse(false);
        DocumentLanguage language = "en".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
        return new UnsubscribeStatus(subscribed, language);
    }

    /** Stops every notifications email of the account whose one-click or browser unsubscribe holds {@code token}. */
    @Transactional
    public UnsubscribeStatus unsubscribe(String token) {
        User user = byToken(token);
        members.findByUserId(user.getId()).ifPresent(member -> member.setNotificationsEmailed(null));
        log.info("Account {} stopped its notifications emails from its email", user.getId());
        DocumentLanguage language = "en".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
        return new UnsubscribeStatus(false, language);
    }

    /** Stops all non-transactional emails for the account whose network notifications link holds {@code token}. */
    @Transactional
    public UnsubscribeStatus unsubscribeAll(String token) {
        User user = byToken(token);
        if (unsubscribeAllService != null) {
            unsubscribeAllService.unsubscribeAll(user.getId());
        } else {
            members.findByUserId(user.getId()).ifPresent(member -> member.setNotificationsEmailed(null));
        }
        DocumentLanguage language = "en".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
        return new UnsubscribeStatus(false, language);
    }

    private User byToken(String token) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            throw new ResourceNotFoundException("Unknown unsubscribe link");
        }
        return users.findByMessageEmailToken(token.strip()).orElseThrow(() -> new ResourceNotFoundException("Unknown unsubscribe link"));
    }

    private Claim claim(Long userId, LocalDateTime before, Instant now) {
        User user = users.findById(userId).orElse(null);
        NetworkMember member = members.findByUserId(userId).filter(NetworkMember::isActive).orElse(null);
        if (user == null || member == null || !user.isActive() || !user.isEmailVerified() ||
            member.getNotificationEmailSentAt() != null && member.getNotificationEmailSentAt().plus(AT_MOST_EVERY).isAfter(now)) {
            return null;
        }
        Set<NetworkNotificationType> emailed = NetworkNotificationService.emailed(member);
        if (emailed.isEmpty()) {
            return null;
        }
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        Map<String, List<NetworkNotification>> groups = new LinkedHashMap<>();
        List<Long> marked = new ArrayList<>();
        for (NetworkNotification notification : notifications.toEmail(userId, before)) {
            if (emailed.contains(notification.getType()) && !blocked.contains(notification.getActorId())) {
                groups.computeIfAbsent(notification.getType() + ":" + notification.getPostId() + ":" + notification.getIdeaId() + ":" +
                    notification.getMeetupId(), key -> new ArrayList<>()).add(notification);
                notification.setEmailed(true);
                marked.add(notification.getId());
            }
        }
        List<List<NetworkNotification>> topGroups = groups.values().stream().limit(GROUPS_SHOWN).toList();
        Map<Long, NetworkDtos.MemberCard> actorCards = network.activeCards(
            topGroups.stream().flatMap(List::stream).map(NetworkNotification::getActorId).distinct().toList());
        List<Long> meetupIds = topGroups.stream().map(List::getFirst).map(NetworkNotification::getMeetupId)
            .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, String> meetupTitles = new java.util.HashMap<>();
        if (!meetupIds.isEmpty()) {
            meetups.findAllById(meetupIds).forEach(m -> meetupTitles.put(m.getId(), m.getTitle()));
        }
        List<Long> ideaIds = topGroups.stream().map(List::getFirst).map(NetworkNotification::getIdeaId)
            .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, String> ideaTitles = new java.util.HashMap<>();
        if (!ideaIds.isEmpty()) {
            ideas.findAllById(ideaIds).forEach(i -> ideaTitles.put(i.getId(), i.getTitle()));
        }
        List<Long> postIds = topGroups.stream().map(List::getFirst).map(NetworkNotification::getPostId)
            .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, String> postExcerpts = new java.util.HashMap<>();
        if (!postIds.isEmpty()) {
            posts.findAllById(postIds).forEach(post -> {
                String clean = post.getText().replaceAll("\\s+", " ").strip();
                postExcerpts.put(post.getId(), clean.length() > EXCERPT ? clean.substring(0, EXCERPT - 1) + "…" : clean);
            });
        }
        List<NetworkNoticeEmailComposer.Line> lines = topGroups.stream()
            .map(group -> line(group, actorCards, meetupTitles, ideaTitles, postExcerpts))
            .flatMap(Optional::stream)
            .toList();
        if (lines.isEmpty()) {
            return null;
        }
        Instant previousSentAt = member.getNotificationEmailSentAt();
        member.setNotificationEmailSentAt(now);
        if (user.getMessageEmailToken() == null) {
            user.setMessageEmailToken(Tokens.random());
        }
        DocumentLanguage language = "en".equalsIgnoreCase(user.getLanguagePreference()) ? DocumentLanguage.EN : DocumentLanguage.FR;
        Email email = composer.compose(new NetworkNoticeEmailComposer.Notices(user.getFirstName(), user.getEmail(), language,
            user.getMessageEmailToken(), lines, "network-notices/" + userId + "/" + now.getEpochSecond()));
        return new Claim(email, previousSentAt, marked);
    }

    /** A group as one line: its first member still in reach, how many others, and its post's first words. */
    private Optional<NetworkNoticeEmailComposer.Line> line(List<NetworkNotification> group,
                                                           Map<Long, NetworkDtos.MemberCard> actorCards,
                                                           Map<Long, String> meetupTitles,
                                                           Map<Long, String> ideaTitles,
                                                           Map<Long, String> postExcerpts) {
        List<Long> actors = group.stream().map(NetworkNotification::getActorId).distinct().toList();
        Optional<NetworkDtos.MemberCard> first = actors.stream().map(actorCards::get)
            .filter(java.util.Objects::nonNull).findFirst();
        Long meetupId = group.getFirst().getMeetupId();
        if (meetupId != null) {
            String title = meetupTitles.get(meetupId);
            return title == null ? Optional.empty() : first.map(card -> new NetworkNoticeEmailComposer.Line(
                group.getFirst().getType(), card.firstName(), 0, title));
        }
        Long ideaId = group.getFirst().getIdeaId();
        if (ideaId != null) {
            String title = ideaTitles.get(ideaId);
            return title == null ? Optional.empty() : first.map(card -> new NetworkNoticeEmailComposer.Line(
                NetworkNotificationType.IDEA_STATUS, card.firstName(), 0, title));
        }
        Long postId = group.getFirst().getPostId();
        String excerpt = postId == null ? null : postExcerpts.get(postId);
        return first.map(card -> new NetworkNoticeEmailComposer.Line(group.getFirst().getType(), (card.firstName() + " " + card.lastName()).strip(),
            actors.size() - 1, excerpt));
    }

    private void giveBack(Long userId, Claim claim) {
        members.findByUserId(userId).ifPresent(member -> member.setNotificationEmailSentAt(claim.previousSentAt()));
        notifications.findAllById(claim.marked()).forEach(notification -> notification.setEmailed(null));
    }
}
