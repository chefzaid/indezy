package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Webhook;
import dev.swirlit.indezy.model.WebhookDelivery;
import dev.swirlit.indezy.model.enums.WebhookDeliveryStatus;
import dev.swirlit.indezy.repository.WebhookDeliveryRepository;
import dev.swirlit.indezy.repository.WebhookRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Sends the webhooks' deliveries (see docs/features.md#webhooks): each a JSON POST signed with its webhook's secret, a 2xx
 * answer within ten seconds counting as received. A failure is tried again after 1, 5 and 30 minutes, 2 and 12 hours, then
 * given up; a webhook failing {@value #DISABLE_AFTER} times in a row is turned off. Redirects are not followed, and the
 * host is resolved again before each attempt so a webhook never reaches a private address.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WebhookDeliveryJob {

    static final Duration[] RETRIES = {Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30), Duration.ofHours(2),
        Duration.ofHours(12)};
    static final int DISABLE_AFTER = 20;
    private static final int BATCH = 20;
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration KEEP = Duration.ofDays(30);

    private final WebhookDeliveryRepository deliveries;
    private final WebhookRepository webhooks;
    private final WebhookAddresses addresses;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER)
        .build();
    private dev.swirlit.indezy.repository.FreelanceRepository freelances;
    private dev.swirlit.indezy.repository.UserRepository users;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAccountRepositories(dev.swirlit.indezy.repository.FreelanceRepository freelanceRepo,
                                dev.swirlit.indezy.repository.UserRepository userRepo) {
        this.freelances = freelanceRepo;
        this.users = userRepo;
    }

    @Value("${indezy.webhooks.delivery-enabled:true}")
    private boolean enabled = true;

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT20S")
    public void run() {
        if (enabled) {
            deliverDue();
        }
    }

    /** Forgets, each night, the deliveries settled more than 30 days ago. */
    @Scheduled(cron = "0 35 4 * * *", zone = "Europe/Paris")
    public void forgetOld() {
        transaction.executeWithoutResult(status -> deliveries.deleteSettledBefore(
            LocalDateTime.now(clock.withZone(java.time.ZoneId.systemDefault())).minus(KEEP)));
    }

    /** Sends the deliveries due, a batch at a time; answers how many it tried. */
    public int deliverDue() {
        List<ClaimedDelivery> claimed;
        try {
            claimed = claim();
        } catch (RuntimeException e) {
            // Another replica claimed the same deliveries first.
            log.debug("Webhook deliveries claimed elsewhere: {}", e.getClass().getSimpleName());
            return 0;
        }
        claimed.forEach(this::deliver);
        return claimed.size();
    }

    /** Leases the due deliveries and batch-preloads their active webhooks and owner accounts in one transaction. */
    private List<ClaimedDelivery> claim() {
        return transaction.execute(status -> {
            Instant now = clock.instant();
            List<WebhookDelivery> due = deliveries.findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
                WebhookDeliveryStatus.PENDING, now, PageRequest.of(0, BATCH));
            if (due.isEmpty()) {
                return List.of();
            }
            due.forEach(delivery -> delivery.setNextAttemptAt(now.plus(LEASE)));
            deliveries.flush();
            java.util.Set<Long> webhookIds = new java.util.HashSet<>();
            due.forEach(delivery -> webhookIds.add(delivery.getWebhookId()));
            java.util.Map<Long, Webhook> activeWebhooks = new java.util.HashMap<>();
            webhooks.findAllById(webhookIds).forEach(webhook -> {
                if (webhook.isActive()) {
                    activeWebhooks.put(webhook.getId(), webhook);
                }
            });
            java.util.Set<Long> activeFreelanceIds = activeOwnerFreelanceIds(activeWebhooks.values());
            List<ClaimedDelivery> result = new java.util.ArrayList<>(due.size());
            for (WebhookDelivery delivery : due) {
                Webhook webhook = activeWebhooks.get(delivery.getWebhookId());
                Optional<Attempt> attempt = webhook != null && (activeFreelanceIds == null || activeFreelanceIds.contains(webhook.getFreelanceId())) ?
                    Optional.of(new Attempt(delivery.getId(), delivery.getEvent().name(), delivery.getPayload(),
                        webhook.getUrl(), webhook.getSecret())) :
                    Optional.empty();
                result.add(new ClaimedDelivery(delivery.getId(), attempt));
            }
            return result;
        });
    }

    private void deliver(ClaimedDelivery claimed) {
        Optional<Attempt> attempt = claimed.attempt();
        Outcome outcome = attempt.map(this::send).orElse(new Outcome(null, "The webhook is off or deleted"));
        transaction.executeWithoutResult(status -> record(claimed.id(), outcome, attempt.isEmpty()));
    }

    /** Returns the subset of {@code webhooks}' freelance IDs whose owning account is active, or {@code null} when owner check is disabled. */
    private java.util.Set<Long> activeOwnerFreelanceIds(java.util.Collection<Webhook> activeWebhooks) {
        dev.swirlit.indezy.repository.FreelanceRepository freelanceRepo = this.freelances;
        dev.swirlit.indezy.repository.UserRepository userRepo = this.users;
        if (freelanceRepo == null || userRepo == null) {
            return null;
        }
        java.util.Set<Long> freelanceIds = new java.util.HashSet<>();
        activeWebhooks.forEach(w -> freelanceIds.add(w.getFreelanceId()));
        if (freelanceIds.isEmpty()) {
            return java.util.Set.of();
        }
        java.util.Map<Long, String> emailByFreelance = new java.util.HashMap<>();
        java.util.Set<String> lowerEmails = new java.util.HashSet<>();
        freelanceRepo.findAllById(freelanceIds).forEach(f -> {
            if (f.getEmail() != null) {
                String lower = f.getEmail().toLowerCase(java.util.Locale.ROOT);
                emailByFreelance.put(f.getId(), lower);
                lowerEmails.add(lower);
            }
        });
        if (lowerEmails.isEmpty()) {
            return java.util.Set.of();
        }
        java.util.Set<String> activeEmails = new java.util.HashSet<>();
        userRepo.findByEmailsIgnoringCase(lowerEmails).forEach(u -> {
            if (u.isActive() && u.getEmail() != null) {
                activeEmails.add(u.getEmail().toLowerCase(java.util.Locale.ROOT));
            }
        });
        java.util.Set<Long> active = new java.util.HashSet<>();
        emailByFreelance.forEach((fId, lower) -> {
            if (activeEmails.contains(lower)) {
                active.add(fId);
            }
        });
        return active;
    }

    private record ClaimedDelivery(Long id, Optional<Attempt> attempt) {
    }

    private Outcome send(Attempt attempt) {
        try {
            URI uri = addresses.requireValid(attempt.url());
            String timestamp = String.valueOf(clock.instant().getEpochSecond());
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("User-Agent", "Indezy-Webhooks/1")
                .header("X-Indezy-Event", attempt.event())
                .header("X-Indezy-Delivery", String.valueOf(attempt.id()))
                .header("X-Indezy-Timestamp", timestamp)
                .header("X-Indezy-Signature", "sha256=" + sign(attempt.secret(), timestamp + "." + attempt.payload()))
                .POST(HttpRequest.BodyPublishers.ofString(attempt.payload(), StandardCharsets.UTF_8))
                .build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return new Outcome(status, status / 100 == 2 ? null : "Answered " + status);
        } catch (IllegalArgumentException e) {
            return new Outcome(null, e.getMessage());
        } catch (IOException e) {
            return new Outcome(null, "No answer: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(null, "Interrupted");
        }
    }

    private void record(Long id, Outcome outcome, boolean webhookGone) {
        deliveries.findById(id).ifPresent(delivery -> {
            Instant now = clock.instant();
            delivery.setAttempts(delivery.getAttempts() + 1);
            delivery.setLastAttemptAt(now);
            delivery.setResponseStatus(Objects.requireNonNullElse(outcome.status(), 0));
            delivery.setError(outcome.error() == null ? null : outcome.error().substring(0, Math.min(200, outcome.error().length())));
            boolean received = outcome.error() == null;
            if (received) {
                delivery.setStatus(WebhookDeliveryStatus.DELIVERED);
            } else if (webhookGone || delivery.getAttempts() > RETRIES.length) {
                delivery.setStatus(WebhookDeliveryStatus.FAILED);
            } else {
                delivery.setNextAttemptAt(now.plus(RETRIES[delivery.getAttempts() - 1]));
            }
            if (!webhookGone) {
                webhooks.findById(delivery.getWebhookId()).ifPresent(webhook -> {
                    webhook.setLastDeliveryAt(now);
                    webhook.setLastStatus(delivery.getResponseStatus());
                    webhook.setConsecutiveFailures(received ? 0 : webhook.getConsecutiveFailures() + 1);
                    if (webhook.getConsecutiveFailures() >= DISABLE_AFTER) {
                        webhook.setActive(false);
                        log.warn("Turned webhook {} off after {} failures in a row", webhook.getId(), DISABLE_AFTER);
                    }
                });
            }
        });
    }

    /** HMAC-SHA256 of the signed text with the webhook's secret, in hexadecimal. */
    static String sign(String secret, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is part of every Java runtime", e);
        }
    }

    private record Attempt(Long id, String event, String payload, String url, String secret) {
        @Override
        public String toString() {
            return "Attempt[" + id + "]";
        }
    }

    private record Outcome(Integer status, String error) {
    }
}
