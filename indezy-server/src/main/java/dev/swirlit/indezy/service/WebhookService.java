package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.WebhookDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.Webhook;
import dev.swirlit.indezy.model.WebhookDelivery;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.WebhookDeliveryRepository;
import dev.swirlit.indezy.repository.WebhookRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The workspace's webhooks (see docs/features.md#webhooks): up to {@value #MAX_WEBHOOKS} HTTPS addresses, each told of the
 * events it chose. An event becomes one delivery per webhook in the transaction of its change, so nothing is told of a
 * change that did not happen; {@link WebhookDeliveryJob} sends them.
 */
@Service
@RequiredArgsConstructor
public class WebhookService implements WebhookPublisher {

    static final int MAX_WEBHOOKS = 5;
    private static final int SECRET_BYTES = 32;
    private static final int LISTED_DELIVERIES = 20;
    /** A webhook is tested this many times an hour at most, so that Indezy cannot be made to post to an address without end. */
    static final int TESTS_AN_HOUR = 10;
    private static final Duration TEST_WINDOW = Duration.ofHours(1);

    private final WebhookRepository webhooks;
    private final WebhookDeliveryRepository deliveries;
    private final WebhookAddresses addresses;
    private final Clock clock;
    private final JsonMapper jsonMapper;
    private final Transactions transactions;
    private final SecureRandom random = new SecureRandom();
    /** The tests of each webhook in the last hour, in memory, per replica. */
    private final RecentAttempts tests = new RecentAttempts(TESTS_AN_HOUR, TEST_WINDOW, 10_000);

    @Transactional(readOnly = true)
    public List<WebhookDtos.Webhook> list(Long freelanceId) {
        return webhooks.findByFreelanceIdOrderByIdAsc(freelanceId).stream().map(WebhookService::toDto).toList();
    }

    /** Adds a webhook; its address is checked, its host resolved, before the transaction, which waits on no lookup. */
    public WebhookDtos.Created create(Long freelanceId, WebhookDtos.Write write) {
        Target target = target(write);
        return transactions.write(() -> {
            if (webhooks.countByFreelanceId(freelanceId) >= MAX_WEBHOOKS) {
                throw new InvalidStateException("A workspace has " + MAX_WEBHOOKS + " webhooks at most: delete one first");
            }
            byte[] bytes = new byte[SECRET_BYTES];
            random.nextBytes(bytes);
            Webhook webhook = new Webhook();
            webhook.setFreelanceId(freelanceId);
            webhook.setSecret(HexFormat.of().formatHex(bytes));
            target.applyTo(webhook);
            Webhook saved = webhooks.save(webhook);
            return new WebhookDtos.Created(toDto(saved), saved.getSecret());
        });
    }

    /**
     * Changes the address or the events, or turns the webhook back on (its failures forgotten) or off; the address is
     * checked before the transaction, as on {@link #create}.
     */
    public WebhookDtos.Webhook update(Long freelanceId, Long id, WebhookDtos.Write write) {
        Target target = target(write);
        return transactions.write(() -> {
            Webhook webhook = webhook(freelanceId, id);
            OptimisticLocks.check(Webhook.class, id, write.version(), webhook.getVersion());
            target.applyTo(webhook);
            if (write.active() != null) {
                if (write.active() && !webhook.isActive()) {
                    webhook.setConsecutiveFailures(0);
                }
                webhook.setActive(write.active());
            }
            webhooks.saveAndFlush(webhook);
            return toDto(webhook);
        });
    }

    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    /** Deletes a webhook and its deliveries with optional optimistic-lock version check. */
    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        Webhook webhook = webhook(freelanceId, id);
        OptimisticLocks.check(webhook, version);
        deliveries.deleteByWebhookId(webhook.getId());
        webhooks.delete(webhook);
    }

    /** Sends a test to the webhook, whatever events it listens to; {@value #TESTS_AN_HOUR} an hour at most. */
    @Transactional
    public WebhookDtos.Delivery ping(Long freelanceId, Long id) {
        Webhook webhook = webhook(freelanceId, id);
        if (!tests.tryAcquire(String.valueOf(webhook.getId()), clock.instant())) {
            throw new TooManyRequestsException("A webhook is tested " + TESTS_AN_HOUR + " times an hour at most: try again later",
                TEST_WINDOW);
        }
        return toDto(enqueue(webhook, WebhookEvent.PING, Map.of("webhookId", webhook.getId())));
    }

    @Transactional(readOnly = true)
    public List<WebhookDtos.Delivery> deliveries(Long freelanceId, Long id) {
        Webhook webhook = webhook(freelanceId, id);
        return deliveries.findByWebhookIdOrderByIdDesc(webhook.getId(), PageRequest.of(0, LISTED_DELIVERIES)).stream()
            .map(WebhookService::toDto).toList();
    }

    /** Retained delivery logs across all workspace webhooks, for GDPR data export. */
    @Transactional(readOnly = true)
    public List<WebhookDtos.Delivery> exportDeliveries(Long freelanceId) {
        List<Long> ids = webhooks.findByFreelanceIdOrderByIdAsc(freelanceId).stream()
            .map(Webhook::getId).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return deliveries.findByWebhookIdInOrderByIdDesc(ids).stream()
            .map(WebhookService::toDto).toList();
    }

    /** Re-queues a failed delivery for immediate retry. */
    @Transactional
    public WebhookDtos.Delivery retryDelivery(Long freelanceId, Long webhookId, Long deliveryId) {
        return retryDelivery(freelanceId, webhookId, deliveryId, null);
    }

    /** Re-queues a failed delivery for immediate retry, enforcing an optional optimistic-lock version. */
    @Transactional
    public WebhookDtos.Delivery retryDelivery(Long freelanceId, Long webhookId, Long deliveryId, Long version) {
        Webhook webhook = webhook(freelanceId, webhookId);
        WebhookDelivery delivery = deliveries.findById(deliveryId)
            .filter(d -> webhook.getId().equals(d.getWebhookId()))
            .orElseThrow(() -> new ResourceNotFoundException("Webhook delivery not found"));
        OptimisticLocks.check(WebhookDelivery.class, deliveryId, version, delivery.getVersion());
        if (delivery.getStatus() != dev.swirlit.indezy.model.enums.WebhookDeliveryStatus.FAILED) {
            throw new InvalidStateException("Only a failed delivery can be retried");
        }
        delivery.setStatus(dev.swirlit.indezy.model.enums.WebhookDeliveryStatus.PENDING);
        delivery.setAttempts(0);
        delivery.setNextAttemptAt(clock.instant());
        delivery.setError(null);
        delivery.setResponseStatus(null);
        return toDto(deliveries.saveAndFlush(delivery));
    }

    /** Replaces the webhook's HMAC signing secret with a fresh 256-bit random hex secret, shown once. */
    @Transactional
    public WebhookDtos.Created rotateSecret(Long freelanceId, Long id) {
        return rotateSecret(freelanceId, id, null);
    }

    /** Replaces the webhook's HMAC signing secret, enforcing an optional optimistic-lock version. */
    @Transactional
    public WebhookDtos.Created rotateSecret(Long freelanceId, Long id, Long version) {
        Webhook webhook = webhook(freelanceId, id);
        OptimisticLocks.check(Webhook.class, webhook.getId(), version, webhook.getVersion());
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        webhook.setSecret(HexFormat.of().formatHex(bytes));
        Webhook saved = webhooks.saveAndFlush(webhook);
        return new WebhookDtos.Created(toDto(saved), saved.getSecret());
    }

    @Override
    @Transactional
    public void publish(Long freelanceId, WebhookEvent event, Map<String, Object> data) {
        if (freelanceId == null) {
            return;
        }
        for (Webhook webhook : webhooks.findByFreelanceIdAndActiveTrue(freelanceId)) {
            if (webhook.getEvents().contains(event)) {
                enqueue(webhook, event, data);
            }
        }
    }

    private WebhookDelivery enqueue(Webhook webhook, WebhookEvent event, Map<String, Object> data) {
        WebhookDelivery delivery = new WebhookDelivery();
        delivery.setWebhookId(webhook.getId());
        delivery.setEvent(event);
        delivery.setNextAttemptAt(clock.instant());
        delivery.setPayload("{}");
        WebhookDelivery saved = deliveries.save(delivery);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", saved.getId());
        body.put("event", event);
        body.put("createdAt", clock.instant().toString());
        body.put("data", data);
        try {
            saved.setPayload(jsonMapper.writeValueAsString(body));
        } catch (JacksonException e) {
            throw new IllegalStateException("A webhook payload could not be written", e);
        }
        return saved;
    }

    /** The address and the events written, checked: the address resolves to public hosts only, an event is chosen. */
    private Target target(WebhookDtos.Write write) {
        String url = addresses.requireValid(write.url().strip()).toString();
        Set<WebhookEvent> events = EnumSet.copyOf(write.events());
        events.remove(WebhookEvent.PING);
        if (events.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one event");
        }
        return new Target(url, events);
    }

    private record Target(String url, Set<WebhookEvent> events) {

        void applyTo(Webhook webhook) {
            webhook.setUrl(url);
            webhook.setEvents(events);
        }
    }

    private Webhook webhook(Long freelanceId, Long id) {
        return webhooks.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Webhook not found"));
    }

    private static WebhookDtos.Webhook toDto(Webhook webhook) {
        return new WebhookDtos.Webhook(webhook.getId(), webhook.getUrl(), webhook.getEvents().stream().sorted().toList(), webhook.isActive(),
            webhook.getConsecutiveFailures(), webhook.getLastDeliveryAt(), webhook.getLastStatus(), webhook.getCreatedAt(), webhook.getVersion());
    }

    private static WebhookDtos.Delivery toDto(WebhookDelivery delivery) {
        return new WebhookDtos.Delivery(delivery.getId(), delivery.getEvent(), delivery.getStatus(), delivery.getAttempts(),
            delivery.getNextAttemptAt(), delivery.getLastAttemptAt(), delivery.getResponseStatus(), delivery.getError(),
            delivery.getCreatedAt(), delivery.getVersion());
    }
}
