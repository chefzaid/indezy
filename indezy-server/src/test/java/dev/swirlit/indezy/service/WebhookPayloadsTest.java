package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookPayloadsTest {

    @Test
    void coversQuoteAndTestimonialNullableFields() {
        Quote nullFields = new Quote();
        nullFields.setId(1L);
        nullFields.setNumber("D-1");
        nullFields.setStatus(QuoteStatus.DRAFT);
        nullFields.setValidUntil(null);
        nullFields.setCurrency(null);
        Map<String, Object> qNull = WebhookPayloads.quote(nullFields);
        assertThat(qNull).containsEntry("validUntil", null).containsEntry("currency", "EUR");

        Quote fullQuote = new Quote();
        fullQuote.setId(2L);
        fullQuote.setNumber("D-2");
        fullQuote.setStatus(QuoteStatus.SENT);
        fullQuote.setValidUntil(LocalDate.of(2026, 12, 31));
        fullQuote.setCurrency(InvoiceCurrency.USD);
        Map<String, Object> qFull = WebhookPayloads.quote(fullQuote);
        assertThat(qFull).containsEntry("validUntil", "2026-12-31").containsEntry("currency", "USD");

        Testimonial noDate = new Testimonial();
        noDate.setId(3L);
        noDate.setStatus(TestimonialStatus.REQUESTED);
        noDate.setReceivedAt(null);
        assertThat(WebhookPayloads.testimonial(noDate)).containsEntry("receivedAt", null);

        Testimonial received = new Testimonial();
        received.setId(4L);
        received.setStatus(TestimonialStatus.APPROVED);
        received.setReceivedAt(Instant.parse("2026-11-01T12:00:00Z"));
        assertThat(WebhookPayloads.testimonial(received)).containsEntry("receivedAt", "2026-11-01T12:00:00Z");
    }
}
