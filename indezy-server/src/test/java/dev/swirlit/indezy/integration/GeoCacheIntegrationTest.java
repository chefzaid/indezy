package dev.swirlit.indezy.integration;

import com.sun.net.httpserver.HttpServer;
import dev.swirlit.indezy.repository.GeoPlaceRepository;
import dev.swirlit.indezy.scraping.GeoLocator;
import dev.swirlit.indezy.service.Transactions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** A place looked up while a page is read is kept: the next page finds it without asking the geocoding service again. */
@SpringBootTest
@ActiveProfiles("test")
class GeoCacheIntegrationTest {

    private static final HttpServer GEO;
    private static final AtomicInteger ASKED = new AtomicInteger();

    static {
        try {
            GEO = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        GEO.createContext("/communes", exchange -> answer(exchange,
            "[{\"nom\":\"Lyon\",\"centre\":{\"coordinates\":[4.835,45.758]},\"codeDepartement\":\"69\",\"codeRegion\":\"84\"}]"));
        GEO.createContext("/search", exchange -> answer(exchange, "{\"features\":[{\"geometry\":{\"coordinates\":[4.835,45.758]}," +
            "\"properties\":{\"score\":0.9,\"city\":\"Lyon\",\"context\":\"69, Rhône, Auvergne-Rhône-Alpes\"}}]}"));
        GEO.start();
    }

    private static void answer(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        ASKED.incrementAndGet();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @DynamicPropertySource
    static void geocoding(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + GEO.getAddress().getPort();
        registry.add("indezy.offers.geocoding-enabled", () -> "true");
        registry.add("indezy.offers.geocoding-url", () -> url);
        registry.add("indezy.offers.address-url", () -> url);
    }

    @AfterAll
    static void stop() {
        GEO.stop(0);
    }

    @Autowired
    private GeoLocator geoLocator;

    @Autowired
    private GeoPlaceRepository places;

    @Autowired
    private Transactions transactions;

    @Test
    void keepsAnAddressAndACityLookedUpInAReadOnlyTransaction() {
        String street = UUID.randomUUID().toString().substring(0, 8);
        String address = "12 rue " + street + " 69001 Lyon";
        String city = "Lyon " + street;
        int before = ASKED.get();

        // As the opportunity map and the network's mission matches read them.
        assertThat(transactions.read(() -> geoLocator.locateAddress(address))).hasValueSatisfying(place -> assertThat(place.city()).isEqualTo("Lyon"));
        assertThat(transactions.read(() -> geoLocator.locate(city, null))).isPresent();
        assertThat(ASKED.get() - before).isEqualTo(2);

        assertThat(transactions.read(() -> geoLocator.locateAddress(address))).isPresent();
        assertThat(transactions.read(() -> geoLocator.locate(city, null))).isPresent();
        assertThat(ASKED.get() - before).as("asked once each, then read from the cache").isEqualTo(2);
        assertThat(places.count()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void readsACityFromTheCacheAloneAndLocatesANewOneInTheBackground() throws InterruptedException {
        String city = "Lyon " + UUID.randomUUID().toString().substring(0, 8);
        int before = ASKED.get();

        // As the offer feed reads the profile's city: nothing waited for, the city located behind.
        assertThat(transactions.read(() -> geoLocator.cachedCity(city))).isEmpty();
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (transactions.read(() -> geoLocator.cachedCity(city)).isEmpty() && System.nanoTime() < until) {
            Thread.sleep(50);
        }
        assertThat(transactions.read(() -> geoLocator.cachedCity(city))).hasValueSatisfying(place -> assertThat(place.city()).isEqualTo("Lyon"));
        assertThat(ASKED.get() - before).as("asked once, in the background").isEqualTo(1);
    }
}
