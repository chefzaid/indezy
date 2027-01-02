package dev.swirlit.indezy.push;

import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.mail.MailProperties;
import dev.swirlit.indezy.model.PushSubscription;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.repository.PushSubscriptionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Web push to the browsers of an account that accepted it (docs/features.md#web-push): each message encrypted for the
 * browser (RFC 8291) and signed with Indezy's VAPID key (RFC 8292), sent in the background after the change that
 * caused it. Only the push services of the major browsers are reached, so a subscription cannot make the server call any
 * other address; one the push service no longer knows (404, 410) is dropped. Without VAPID keys nothing is sent.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushService {

    /** The push services of Chrome, Edge, Firefox and Safari. */
    static final Set<String> PUSH_HOSTS = Set.of("fcm.googleapis.com", "updates.push.services.mozilla.com", "web.push.apple.com");
    static final List<String> PUSH_HOST_SUFFIXES = List.of(".notify.windows.com", ".push.apple.com");
    static final Duration TTL = Duration.ofDays(1);
    private static final Duration TOKEN_LIFETIME = Duration.ofHours(12);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int GONE = 410;
    private static final int NOT_FOUND = 404;
    private static final int MAX_PER_ACCOUNT = 10;

    private final PushProperties properties;
    private final PushSubscriptionRepository subscriptions;
    private final UserRepository users;
    /** Spring's own executor, by its bean name. */
    private final TaskExecutor applicationTaskExecutor;
    private final JsonMapper json;
    private final Clock clock;
    private final MailProperties mail;
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(TIMEOUT)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
    private boolean allowUncheckedEndpoints;

    void allowUncheckedEndpointsForTest() {
        this.allowUncheckedEndpoints = true;
    }

    /** Whether browsers can be told: the VAPID keys are set. */
    public boolean available() {
        return properties.configured();
    }

    public PushDtos.Key key() {
        return new PushDtos.Key(properties.configured() ? properties.vapidPublicKey() : null);
    }

    /** Keeps the browser's subscription for the account; the same browser moving to another account moves with it. */
    @RetriedOnRace
    @Transactional
    public void subscribe(Long userId, PushDtos.Subscription request) {
        if (!properties.configured()) {
            throw new InvalidStateException("Web push is not set up");
        }
        if (!allowed(request.endpoint())) {
            throw new IllegalArgumentException("Not the push service of a known browser");
        }
        PushSubscription subscription = subscriptions.findByEndpoint(request.endpoint()).orElseGet(PushSubscription::new);
        // A browser new to the account counts, whether it is new or moves from another account.
        if (!userId.equals(subscription.getUserId()) && subscriptions.findByUserId(userId).size() >= MAX_PER_ACCOUNT) {
            throw new InvalidStateException("Push is on in " + MAX_PER_ACCOUNT + " browsers already: turn it off in one first");
        }
        subscription.setUserId(userId);
        subscription.setEndpoint(request.endpoint());
        subscription.setP256dh(request.keys().p256dh());
        subscription.setAuth(request.keys().auth());
        subscriptions.saveAndFlush(subscription);
    }

    @Transactional
    public void unsubscribe(Long userId, String endpoint) {
        subscriptions.deleteByUserIdAndEndpoint(userId, endpoint);
    }

    /** Lists the registered push browsers/devices for {@code userId} without exposing endpoint secrets. */
    @Transactional(readOnly = true)
    public List<PushDtos.Device> listSubscriptions(Long userId) {
        return subscriptions.findByUserId(userId).stream()
            .map(sub -> new PushDtos.Device(sub.getId(), hostOf(sub.getEndpoint()), sub.getCreatedAt()))
            .toList();
    }

    /** Revokes a registered browser push subscription owned by {@code userId}. */
    @Transactional
    public void deleteSubscription(Long userId, Long id) {
        PushSubscription sub = subscriptions.findByIdAndUserId(id, userId)
            .orElseThrow(() -> new dev.swirlit.indezy.exception.ResourceNotFoundException("Push subscription not found"));
        subscriptions.delete(sub);
    }

    /** Sends an immediate test push notification to all registered browsers of {@code userId}. */
    public void sendTest(Long userId) {
        if (!properties.configured()) {
            throw new InvalidStateException("Web push is not set up");
        }
        List<PushSubscription> devices = subscriptions.findByUserId(userId);
        if (devices.isEmpty()) {
            throw new InvalidStateException("No push subscriptions registered for this account");
        }
        DocumentLanguage lang = users.findById(userId)
            .map(User::getLanguagePreference)
            .map(pref -> pref != null && pref.toLowerCase(Locale.ROOT).startsWith("en") ? DocumentLanguage.EN : DocumentLanguage.FR)
            .orElse(DocumentLanguage.FR);
        String title = lang == DocumentLanguage.EN ? "Indezy — Test notification" : "Indezy — Notification de test";
        String body = lang == DocumentLanguage.EN ? "Web push notifications are working on this browser." :
            "Les notifications push fonctionnent bien sur ce navigateur.";
        applicationTaskExecutor.execute(() -> devices.forEach(sub -> send(sub, title, body, "/profile?tab=notifications")));
    }

    private static String hostOf(String endpoint) {
        try {
            String host = URI.create(endpoint).getHost();
            return host == null ? "browser" : host;
        } catch (IllegalArgumentException e) {
            return "browser";
        }
    }

    /** Whether the server may send to the address: https on the push service of a known browser. */
    static boolean allowed(String endpoint) {
        try {
            URI uri = URI.create(endpoint);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return "https".equals(uri.getScheme()) && uri.getPort() == -1 && uri.getUserInfo() == null &&
                (PUSH_HOSTS.contains(host) || PUSH_HOST_SUFFIXES.stream().anyMatch(host::endsWith));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Tells the accounts' browsers, in each account's language, with the page a click opens; none who turned the event off. */
    public void notify(PushEvent event, Collection<Long> userIds, Map<DocumentLanguage, String[]> texts, String url) {
        if (!properties.configured() || userIds.isEmpty()) {
            return;
        }
        List<Long> recipients = userIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (recipients.isEmpty()) {
            return;
        }
        Runnable dispatch = () -> applicationTaskExecutor.execute(() -> {
            Map<Long, User> eligible = new java.util.LinkedHashMap<>();
            users.findAllById(recipients).stream()
                .filter(User::isActive)
                .filter(user -> !eventsOff(user).contains(event))
                .forEach(user -> eligible.put(user.getId(), user));
            if (eligible.isEmpty()) {
                return;
            }
            Map<Long, List<PushSubscription>> byUser = subscriptions.findByUserIdIn(eligible.keySet()).stream()
                .collect(java.util.stream.Collectors.groupingBy(PushSubscription::getUserId));
            eligible.forEach((userId, user) -> {
                String pref = user.getLanguagePreference();
                DocumentLanguage language = pref != null && pref.toLowerCase(Locale.ROOT).startsWith("en") ?
                    DocumentLanguage.EN : DocumentLanguage.FR;
                String[] text = texts.getOrDefault(language, texts.get(DocumentLanguage.FR));
                byUser.getOrDefault(userId, List.of()).forEach(subscription -> send(subscription, text[0], text[1], url));
            });
        });
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        dispatch.run();
                    }
                });
        } else {
            dispatch.run();
        }
    }

    /** The events the account turned off. */
    public static java.util.Set<PushEvent> eventsOff(User user) {
        java.util.Set<PushEvent> off = java.util.EnumSet.noneOf(PushEvent.class);
        if (user.getPushEventsOff() != null) {
            for (String name : user.getPushEventsOff().split(",")) {
                try {
                    off.add(PushEvent.valueOf(name.strip()));
                } catch (IllegalArgumentException e) {
                    // An event no longer known is ignored.
                }
            }
        }
        return off;
    }

    /** The events the account is told of, each on or off. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Map<PushEvent, Boolean> events(Long userId) {
        User user = users.findById(userId)
            .orElseThrow(() -> new dev.swirlit.indezy.exception.ResourceNotFoundException("User not found"));
        java.util.Set<PushEvent> off = eventsOff(user);
        Map<PushEvent, Boolean> events = new java.util.EnumMap<>(PushEvent.class);
        for (PushEvent event : PushEvent.values()) {
            events.put(event, !off.contains(event));
        }
        return events;
    }

    /** Turns events on or off, those not named left as they were. */
    @org.springframework.transaction.annotation.Transactional
    public Map<PushEvent, Boolean> setEvents(Long userId, Map<PushEvent, Boolean> changes) {
        return setEvents(userId, changes, null);
    }

    /** Turns events on or off, enforcing an optional optimistic-lock version on the account row. */
    @org.springframework.transaction.annotation.Transactional
    public Map<PushEvent, Boolean> setEvents(Long userId, Map<PushEvent, Boolean> changes, Long version) {
        User user = users.findById(userId)
            .orElseThrow(() -> new dev.swirlit.indezy.exception.ResourceNotFoundException("User not found"));
        dev.swirlit.indezy.service.OptimisticLocks.check(User.class, userId, version, user.getVersion());
        java.util.Set<PushEvent> off = eventsOff(user);
        changes.forEach((event, on) -> {
            if (event != null && on != null) {
                if (on) {
                    off.remove(event);
                } else {
                    off.add(event);
                }
            }
        });
        user.setPushEventsOff(off.isEmpty() ? null : off.stream().map(Enum::name).sorted().collect(java.util.stream.Collectors.joining(",")));
        users.saveAndFlush(user);
        return events(userId);
    }

    void send(PushSubscription subscription, String title, String body, String url) {
        if (!allowUncheckedEndpoints && !allowed(subscription.getEndpoint())) {
            log.warn("Refused push to disallowed endpoint for subscription {}", subscription.getId());
            return;
        }
        try {
            byte[] payload = json.writeValueAsBytes(Map.of("notification", Map.of("title", title, "body", body,
                "icon", "assets/brand/icon-192.png", "tag", url,
                "data", Map.of("onActionClick", Map.of("default", Map.of("operation", "navigateLastFocusedOrOpen", "url", url))))));
            URI endpoint = URI.create(subscription.getEndpoint());
            String audience = endpoint.getScheme() + "://" + endpoint.getHost();
            String token = WebPushCrypto.vapidToken(audience, mail.appUrl(), clock.instant().plus(TOKEN_LIFETIME).getEpochSecond(),
                properties.vapidPrivateKey(), properties.vapidPublicKey());
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
                .header("Content-Encoding", "aes128gcm").header("Content-Type", "application/octet-stream")
                .header("TTL", String.valueOf(TTL.toSeconds())).header("Urgency", "normal")
                .header("Authorization", "vapid t=" + token + ", k=" + properties.vapidPublicKey())
                .POST(HttpRequest.BodyPublishers.ofByteArray(WebPushCrypto.encrypt(payload, subscription.getP256dh(), subscription.getAuth())))
                .build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == GONE || status == NOT_FOUND) {
                subscriptions.deleteByEndpoint(subscription.getEndpoint());
                log.info("Dropped push subscription {} the push service no longer knows", subscription.getId());
            } else if (status >= 300) {
                log.warn("Push service answered {} for subscription {}", status, subscription.getId());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            log.warn("Push to subscription {} failed: {}", subscription.getId(), e.getClass().getSimpleName());
        }
    }
}
