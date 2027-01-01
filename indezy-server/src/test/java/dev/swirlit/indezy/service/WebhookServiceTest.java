package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.WebhookDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.model.ActivityReport;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Webhook;
import dev.swirlit.indezy.model.enums.ActivityReportStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.WebhookDeliveryRepository;
import dev.swirlit.indezy.repository.WebhookRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebhookServiceTest {

    private final WebhookRepository webhooks = mock(WebhookRepository.class);
    private final WebhookDeliveryRepository deliveries = mock(WebhookDeliveryRepository.class);
    private final WebhookService service = new WebhookService(webhooks, deliveries, new WebhookAddresses(true),
        Clock.fixed(Instant.parse("2026-10-27T10:00:00Z"), ZoneOffset.UTC), JsonMapper.builder().build(),
        Transactions.inline());

    @Test
    void keepsFiveWebhooksAtMostAndOneEventAtLeast() {
        when(webhooks.countByFreelanceId(7L)).thenReturn(5L);
        assertThatThrownBy(() -> service.create(7L, new WebhookDtos.Write("https://h.example/x", Set.of(WebhookEvent.INVOICE_PAID), null)))
            .isInstanceOf(InvalidStateException.class);
        when(webhooks.countByFreelanceId(7L)).thenReturn(0L);
        assertThatThrownBy(() -> service.create(7L, new WebhookDtos.Write("https://h.example/x", Set.of(WebhookEvent.PING), null)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void resolvesTheAddressBeforeTheTransactionWhichWaitsOnNoLookup() {
        AtomicBoolean inTransaction = new AtomicBoolean();
        Transactions transactions = mock(Transactions.class);
        when(transactions.write(any())).thenAnswer(call -> {
            inTransaction.set(true);
            try {
                return ((Supplier<Object>) call.getArgument(0)).get();
            } finally {
                inTransaction.set(false);
            }
        });
        WebhookAddresses addresses = mock(WebhookAddresses.class);
        List<Boolean> lookedUpInTransaction = new ArrayList<>();
        when(addresses.requireValid(any())).thenAnswer(call -> {
            lookedUpInTransaction.add(inTransaction.get());
            return URI.create(call.getArgument(0));
        });
        WebhookService checked = new WebhookService(webhooks, deliveries, addresses, Clock.systemUTC(), JsonMapper.builder().build(),
            transactions);
        when(webhooks.save(any())).thenAnswer(call -> call.getArgument(0));
        when(webhooks.findByIdAndFreelanceId(3L, 7L)).thenReturn(Optional.of(webhook()));
        WebhookDtos.Write write = new WebhookDtos.Write("https://h.example/x", Set.of(WebhookEvent.INVOICE_PAID), null);

        checked.create(7L, write);
        checked.update(7L, 3L, write);

        assertThat(lookedUpInTransaction).containsExactly(false, false);
        verify(transactions, times(2)).write(any());

        doThrow(new IllegalArgumentException("private")).when(addresses).requireValid(any());
        assertThatThrownBy(() -> checked.create(7L, write)).isInstanceOf(IllegalArgumentException.class);
        verify(transactions, times(2)).write(any());
    }

    @Test
    void testsAWebhookTenTimesAnHourAtMost() {
        Webhook webhook = webhook();
        when(webhooks.findByIdAndFreelanceId(3L, 7L)).thenReturn(Optional.of(webhook));
        when(deliveries.save(any())).thenAnswer(call -> call.getArgument(0));

        for (int i = 0; i < WebhookService.TESTS_AN_HOUR; i++) {
            service.ping(7L, 3L);
        }

        assertThatThrownBy(() -> service.ping(7L, 3L)).isInstanceOf(TooManyRequestsException.class)
            .satisfies(error -> assertThat(((TooManyRequestsException) error).getHeaders().getFirst("Retry-After")).isEqualTo("3600"));
        verify(deliveries, times(WebhookService.TESTS_AN_HOUR)).save(any());
    }

    @Test
    void turnsAWebhookBackOnWithItsFailuresForgotten() {
        Webhook webhook = webhook();
        webhook.setActive(false);
        webhook.setConsecutiveFailures(20);
        when(webhooks.findByIdAndFreelanceId(3L, 7L)).thenReturn(Optional.of(webhook));
        WebhookDtos.Write on = new WebhookDtos.Write("https://h.example/x", Set.of(WebhookEvent.INVOICE_PAID), true);

        assertThat(service.update(7L, 3L, on)).satisfies(dto -> {
            assertThat(dto.active()).isTrue();
            assertThat(dto.consecutiveFailures()).isZero();
        });
        webhook.setConsecutiveFailures(2);
        service.update(7L, 3L, on);
        assertThat(webhook.getConsecutiveFailures()).isEqualTo(2);
        service.update(7L, 3L, new WebhookDtos.Write("https://h.example/y", Set.of(WebhookEvent.INVOICE_PAID), null));
        assertThat(webhook.isActive()).isTrue();
        assertThat(webhook.getUrl()).isEqualTo("https://h.example/y");
    }

    @Test
    void tellsOnlyTheWebhooksListeningToTheEvent() {
        Webhook listening = webhook();
        Webhook other = webhook();
        other.setEvents(Set.of(WebhookEvent.INVOICE_ISSUED));
        when(webhooks.findByFreelanceIdAndActiveTrue(7L)).thenReturn(List.of(listening, other));
        when(deliveries.save(any())).thenAnswer(call -> call.getArgument(0));

        service.publish(7L, WebhookEvent.INVOICE_PAID, Map.of());
        service.publish(null, WebhookEvent.INVOICE_PAID, Map.of());

        verify(deliveries, times(1)).save(any());
        verify(webhooks, never()).findByFreelanceIdAndActiveTrue(null);
    }

    @Test
    void describesObjectsWithoutTheirMissingParts() {
        Project project = new Project();
        project.setId(1L);
        assertThat(WebhookPayloads.project(project, null)).containsEntry("clientName", null).containsEntry("previousStatus", null);
        Invoice invoice = new Invoice();
        invoice.setId(2L);
        assertThat(WebhookPayloads.invoice(invoice)).containsEntry("clientName", null).containsEntry("issueDate", null)
            .containsEntry("dueDate", null).containsEntry("paidOn", null).containsEntry("kind", "INVOICE");
        ActivityReport report = new ActivityReport();
        report.setProject(project);
        report.setStatus(ActivityReportStatus.SUBMITTED);
        assertThat(WebhookPayloads.report(report)).containsEntry("workedDays", 0.0).containsEntry("projectId", 1L);
    }

    @Test
    void retryDeliveryRequeuesFailedAndRejectsNonFailed() {
        Webhook wh = webhook();
        when(webhooks.findByIdAndFreelanceId(3L, 7L)).thenReturn(Optional.of(wh));
        dev.swirlit.indezy.model.WebhookDelivery delivered = new dev.swirlit.indezy.model.WebhookDelivery();
        delivered.setId(10L);
        delivered.setWebhookId(3L);
        delivered.setStatus(dev.swirlit.indezy.model.enums.WebhookDeliveryStatus.DELIVERED);
        when(deliveries.findById(10L)).thenReturn(Optional.of(delivered));
        assertThatThrownBy(() -> service.retryDelivery(7L, 3L, 10L)).isInstanceOf(InvalidStateException.class);

        dev.swirlit.indezy.model.WebhookDelivery failed = new dev.swirlit.indezy.model.WebhookDelivery();
        failed.setId(11L);
        failed.setWebhookId(3L);
        failed.setEvent(WebhookEvent.INVOICE_PAID);
        failed.setStatus(dev.swirlit.indezy.model.enums.WebhookDeliveryStatus.FAILED);
        failed.setAttempts(6);
        when(deliveries.findById(11L)).thenReturn(Optional.of(failed));
        when(deliveries.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.retryDelivery(7L, 3L, 11L).status())
            .isEqualTo(dev.swirlit.indezy.model.enums.WebhookDeliveryStatus.PENDING);
        assertThat(failed.getAttempts()).isZero();

        when(webhooks.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        WebhookDtos.Created rotated = service.rotateSecret(7L, 3L);
        assertThat(rotated.secret()).hasSize(64).isNotEqualTo("s");
    }

    private static Webhook webhook() {
        Webhook webhook = new Webhook();
        webhook.setId(3L);
        webhook.setUrl("https://h.example/x");
        webhook.setSecret("s");
        webhook.setEvents(Set.of(WebhookEvent.INVOICE_PAID));
        return webhook;
    }
}
