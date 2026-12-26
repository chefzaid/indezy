package dev.swirlit.indezy.service;

import com.sun.net.httpserver.HttpServer;
import dev.swirlit.indezy.dto.InvoiceDtos.ExchangeRateQuote;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class EcbExchangeRateServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final String SAMPLE_XML = """
        <?xml version="1.0" encoding="UTF-8"?>
        <gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01" xmlns="http://www.ecb.int/vocabulary/2002-08-01/eurofxref">
          <Cube>
            <Cube time='2026-06-15'>
              <Cube currency='USD' rate='1.1000'/>
              <Cube currency='GBP' rate='0.8500'/>
              <Cube currency='CHF' rate='0.9500'/>
              <Cube currency='JPY' rate='165.0'/>
              <Cube currency='USD' rate='-1'/>
            </Cube>
          </Cube>
        </gesmes:Envelope>
        """;

    @Test
    void quotesEurFallbackDisabledAndLiveHttpWithCaching() throws Exception {
        EcbExchangeRateService disabled = new EcbExchangeRateService(FIXED_CLOCK, "disabled");
        ExchangeRateQuote eur = disabled.quote(InvoiceCurrency.EUR, null);
        assertThat(eur.rateToEur()).isEqualByComparingTo("1.000000");
        assertThat(eur.source()).isEqualTo("ECB");

        ExchangeRateQuote fallback = disabled.quote(InvoiceCurrency.USD, LocalDate.of(2026, 6, 1));
        assertThat(fallback.source()).isEqualTo("FALLBACK");
        assertThat(fallback.rateToEur()).isEqualByComparingTo("0.920000");

        // Local HTTP server returns ECB XML, cached on second call
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int[] hits = {0};
        server.createContext("/rates.xml", ex -> {
            hits[0]++;
            byte[] body = SAMPLE_XML.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/fail.xml", ex -> {
            ex.sendResponseHeaders(500, -1);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            EcbExchangeRateService live = new EcbExchangeRateService(FIXED_CLOCK, "http://127.0.0.1:" + port + "/rates.xml");
            ExchangeRateQuote usd = live.quote(InvoiceCurrency.USD, null);
            assertThat(usd.source()).isEqualTo("ECB");
            assertThat(usd.date()).isEqualTo(LocalDate.of(2026, 6, 15));
            assertThat(usd.rateToEur()).isEqualByComparingTo(BigDecimal.ONE.divide(new BigDecimal("1.1000"), 6, java.math.RoundingMode.HALF_UP));

            // Second call uses in-memory cache
            live.quote(InvoiceCurrency.GBP, null);
            assertThat(hits[0]).isEqualTo(1);

            EcbExchangeRateService failing = new EcbExchangeRateService(FIXED_CLOCK, "http://127.0.0.1:" + port + "/fail.xml");
            assertThat(failing.quote(InvoiceCurrency.CHF, null).source()).isEqualTo("FALLBACK");
        } finally {
            server.stop(0);
        }

        // Null, blank, XXE & empty XML safely return null
        assertThat(EcbExchangeRateService.parseEcbXml(null, NOW)).isNull();
        assertThat(EcbExchangeRateService.parseEcbXml("   ", NOW)).isNull();
        assertThat(EcbExchangeRateService.parseEcbXml("<!DOCTYPE x><Cube/>", NOW)).isNull();
        assertThat(EcbExchangeRateService.parseEcbXml("<Cube/>", NOW)).isNull();
    }

    @Test
    void coversNullCurrencyUrlVariantsCacheExpiryMissingCurrencyInterruptedAndInvalidXml() throws Exception {
        // Null currency defaults to EUR; null & blank feedUrl return fallback; CachedRates(null) safe
        assertThat(new EcbExchangeRateService(FIXED_CLOCK, null).quote(null, null).currency()).isEqualTo(InvoiceCurrency.EUR);
        assertThat(new EcbExchangeRateService(FIXED_CLOCK, null).quote(InvoiceCurrency.USD, null).source()).isEqualTo("FALLBACK");
        assertThat(new EcbExchangeRateService(FIXED_CLOCK, "   ").quote(InvoiceCurrency.USD, null).source()).isEqualTo("FALLBACK");
        assertThat(new EcbExchangeRateService.CachedRates(LocalDate.of(2026, 6, 15), null, NOW).toEur()).isEmpty();

        // Invalid URL hits IllegalArgumentException catch branch
        assertThat(new EcbExchangeRateService(FIXED_CLOCK, "not a valid uri :::").quote(InvoiceCurrency.USD, null).source())
            .isEqualTo("FALLBACK");

        // Cube with currency attribute but missing rate attribute is skipped cleanly
        String usdOnlyXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01" xmlns="http://www.ecb.int/vocabulary/2002-08-01/eurofxref">
              <Cube><Cube time='2026-06-15'>
                <Cube currency='USD' rate='1.1000'/>
                <Cube currency='GBP'/>
              </Cube></Cube>
            </gesmes:Envelope>""";

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int[] hits = {0};
        server.createContext("/usd.xml", ex -> {
            hits[0]++;
            byte[] body = usdOnlyXml.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/bad.xml", ex -> {
            byte[] body = "<Cube/>".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            java.util.concurrent.atomic.AtomicReference<Instant> nowRef = new java.util.concurrent.atomic.AtomicReference<>(NOW);
            Clock mutableClock = new Clock() {
                @Override
                public java.time.ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(java.time.ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    return nowRef.get();
                }
            };
            EcbExchangeRateService live = new EcbExchangeRateService(mutableClock, "http://127.0.0.1:" + port + "/usd.xml");
            assertThat(live.quote(InvoiceCurrency.USD, null).source()).isEqualTo("ECB");
            // Missing currency in cached rates falls back to FALLBACK
            assertThat(live.quote(InvoiceCurrency.GBP, null).source()).isEqualTo("FALLBACK");
            // Advance clock beyond 24h TTL -> triggers refresh
            nowRef.set(NOW.plusSeconds(25 * 3600));
            assertThat(live.quote(InvoiceCurrency.USD, null).source()).isEqualTo("ECB");
            assertThat(hits[0]).isEqualTo(2);

            // HTTP 200 with unparseable/empty XML (parsed == null) -> FALLBACK
            EcbExchangeRateService bad = new EcbExchangeRateService(FIXED_CLOCK, "http://127.0.0.1:" + port + "/bad.xml");
            assertThat(bad.quote(InvoiceCurrency.USD, null).source()).isEqualTo("FALLBACK");

            // Interrupted thread triggers InterruptedException catch branch and preserves interrupt flag
            Thread.currentThread().interrupt();
            try {
                assertThat(bad.quote(InvoiceCurrency.CHF, null).source()).isEqualTo("FALLBACK");
                assertThat(Thread.interrupted()).isTrue();
            } finally {
                Thread.interrupted();
            }
        } finally {
            server.stop(0);
        }
    }
}
