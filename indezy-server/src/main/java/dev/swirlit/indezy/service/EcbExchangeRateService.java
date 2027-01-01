package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InvoiceDtos.ExchangeRateQuote;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.Map;

/**
 * Fetches daily European Central Bank reference exchange rates (cached 24 hours in memory) and converts them into
 * euros-per-unit-of-currency ({@code 1 CHF = X EUR}) for multi-currency invoices, falling back gracefully when offline.
 */
@Service
@Slf4j
public class EcbExchangeRateService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final Duration CACHE_TTL = Duration.ofHours(24);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);

    /** Fallback reference rates (1 foreign unit in EUR) used only when the ECB feed is unreachable. */
    private static final Map<InvoiceCurrency, BigDecimal> FALLBACK_TO_EUR = Map.of(
        InvoiceCurrency.EUR, BigDecimal.ONE.setScale(6, RoundingMode.HALF_UP),
        InvoiceCurrency.USD, new BigDecimal("0.920000"),
        InvoiceCurrency.GBP, new BigDecimal("1.170000"),
        InvoiceCurrency.CHF, new BigDecimal("1.060000")
    );

    private final Clock clock;
    private final String feedUrl;
    private final HttpClient http;

    private volatile CachedRates cached;

    public EcbExchangeRateService(
            Clock clock,
            @Value("${indezy.ecb.rates-url:https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml}") String feedUrl) {
        this.clock = clock;
        this.feedUrl = feedUrl;
        this.http = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public ExchangeRateQuote quote(InvoiceCurrency currency, LocalDate requestedDate) {
        LocalDate effectiveDate = requestedDate != null ? requestedDate : LocalDate.now(clock.withZone(PARIS));
        if (currency == null || currency == InvoiceCurrency.EUR) {
            return new ExchangeRateQuote(InvoiceCurrency.EUR, effectiveDate, BigDecimal.ONE.setScale(6, RoundingMode.HALF_UP), "ECB");
        }
        CachedRates rates = getOrFetch();
        if (rates != null && rates.toEur().containsKey(currency)) {
            return new ExchangeRateQuote(currency, rates.publishedDate(), rates.toEur().get(currency), "ECB");
        }
        return new ExchangeRateQuote(currency, effectiveDate, FALLBACK_TO_EUR.get(currency), "FALLBACK");
    }

    private CachedRates getOrFetch() {
        Instant now = clock.instant();
        CachedRates current = this.cached;
        if (current != null && Duration.between(current.fetchedAt(), now).compareTo(CACHE_TTL) < 0) {
            return current;
        }
        if (feedUrl == null || feedUrl.isBlank() || "disabled".equalsIgnoreCase(feedUrl)) {
            return current;
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(feedUrl))
                .timeout(HTTP_TIMEOUT)
                .header("Accept", "application/xml, text/xml")
                .GET()
                .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 200 && resp.body() != null) {
                CachedRates parsed = parseEcbXml(resp.body(), now, clock);
                if (parsed != null) {
                    this.cached = parsed;
                    return parsed;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("ECB exchange rate fetch interrupted: {}", e.getMessage());
        } catch (java.io.IOException | IllegalArgumentException e) {
            log.debug("ECB exchange rate fetch unavailable: {}", e.getMessage());
        }
        return current;
    }

    /** Parses the ECB daily eurofxref XML safely (XXE-hardened) into euros-per-unit-of-currency. */
    public static CachedRates parseEcbXml(String xml, Instant fetchedAt) {
        return parseEcbXml(xml, fetchedAt, null);
    }

    static CachedRates parseEcbXml(String xml, Instant fetchedAt, Clock fallbackClock) {
        if (xml == null || xml.isBlank()) {
            return null;
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Document doc = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

            NodeList cubes = doc.getElementsByTagName("Cube");
            LocalDate publishedDate = fetchedAt != null ? LocalDate.ofInstant(fetchedAt, PARIS) :
                fallbackClock != null ? LocalDate.now(fallbackClock.withZone(PARIS)) : LocalDate.ofInstant(Instant.EPOCH, PARIS);
            Map<InvoiceCurrency, BigDecimal> toEur = new EnumMap<>(InvoiceCurrency.class);
            toEur.put(InvoiceCurrency.EUR, BigDecimal.ONE.setScale(6, RoundingMode.HALF_UP));

            for (int i = 0; i < cubes.getLength(); i++) {
                Element el = (Element) cubes.item(i);
                if (el.hasAttribute("time")) {
                    publishedDate = LocalDate.parse(el.getAttribute("time").strip());
                } else if (el.hasAttribute("currency") && el.hasAttribute("rate")) {
                    String code = el.getAttribute("currency").strip();
                    try {
                        InvoiceCurrency cur = InvoiceCurrency.valueOf(code);
                        BigDecimal perEur = new BigDecimal(el.getAttribute("rate").strip());
                        if (perEur.signum() > 0) {
                            toEur.put(cur, BigDecimal.ONE.divide(perEur, 6, RoundingMode.HALF_UP));
                        }
                    } catch (IllegalArgumentException ignored) {
                        // Currency not in InvoiceCurrency
                    }
                }
            }
            return toEur.size() > 1 ? new CachedRates(publishedDate, Map.copyOf(toEur), fetchedAt) : null;
        } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException | java.io.IOException |
                 IllegalArgumentException | java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    public record CachedRates(LocalDate publishedDate, Map<InvoiceCurrency, BigDecimal> toEur, Instant fetchedAt) {
        public CachedRates {
            toEur = toEur == null ? Map.of() : Map.copyOf(toEur);
        }
    }
}
