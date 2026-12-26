package dev.swirlit.indezy.scraping;

import com.sun.net.httpserver.HttpServer;
import dev.swirlit.indezy.model.GeoPlace;
import dev.swirlit.indezy.repository.GeoPlaceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GeoLocatorTest {

    private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");

    private HttpServer server;
    private final List<String> queries = new ArrayList<>();
    private volatile int status = 200;
    /** The answer to queries with a postal code; {@code null} answers like the others. */
    private volatile String answerWithPostalCode;
    private volatile String answer = "[{\"nom\":\"Courbevoie\",\"centre\":{\"type\":\"Point\",\"coordinates\":[2.2574,48.8976]}," +
        "\"codeDepartement\":\"92\",\"codeRegion\":\"11\"}]";
    private volatile String addressAnswer = "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\"," +
        "\"geometry\":{\"type\":\"Point\",\"coordinates\":[2.3310,48.8690]},\"properties\":{\"label\":\"10 Rue de la Paix 75002 Paris\"," +
        "\"score\":0.97,\"city\":\"Paris\",\"context\":\"75, Paris, Île-de-France\"}}]}";
    private final GeoPlaceRepository places = mock(GeoPlaceRepository.class);
    private final OfferMetrics metrics = mock(OfferMetrics.class);

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/communes", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            queries.add(query);
            String reply = answerWithPostalCode != null && query.contains("codePostal") ? answerWithPostalCode : answer;
            byte[] body = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/geocodage/search", exchange -> {
            queries.add("address:" + exchange.getRequestURI().getRawQuery());
            byte[] body = addressAnswer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        when(places.findById(any())).thenReturn(Optional.empty());
        when(places.save(any(GeoPlace.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void looksUpACityOnceAndCachesIt() {
        Optional<GeoLocator.Place> place = locator(true).locate("Courbevoie", "92400");

        assertThat(place).contains(new GeoLocator.Place("Courbevoie", "92", "11", 48.8976, 2.2574));
        assertThat(queries).singleElement().asString()
            .contains("fields=nom,centre,codeDepartement,codeRegion").contains("nom=Courbevoie").contains("codePostal=92400");
        ArgumentCaptor<GeoPlace> saved = ArgumentCaptor.forClass(GeoPlace.class);
        verify(places).save(saved.capture());
        assertThat(saved.getValue().getQueryKey()).isEqualTo("92400|courbevoie");
        assertThat(saved.getValue().isFound()).isTrue();
        assertThat(saved.getValue().getResolvedAt()).isEqualTo(NOW);
    }

    @Test
    void answersAPlaceAnotherRequestCachedMeanwhile() {
        // Two offers of the same city looked up at once: the second to save meets the first one's row.
        when(places.save(any(GeoPlace.class))).thenThrow(new org.springframework.dao.DataIntegrityViolationException("duplicate key"));

        assertThat(locator(true).locate("Courbevoie", "92400")).contains(new GeoLocator.Place("Courbevoie", "92", "11", 48.8976, 2.2574));
        assertThat(locator(true).locateAddress("10 rue de la Paix")).isPresent();
    }

    @Test
    void looksUpTheNameAloneWhenThePostalCodeMatchesNoCommune() {
        answerWithPostalCode = "[]";

        Optional<GeoLocator.Place> place = locator(true).locate("Paris", "75000");

        assertThat(place).get().extracting(GeoLocator.Place::city).isEqualTo("Courbevoie");
        assertThat(queries).hasSize(2);
        assertThat(queries.get(1)).doesNotContain("codePostal");
        ArgumentCaptor<GeoPlace> saved = ArgumentCaptor.forClass(GeoPlace.class);
        verify(places).save(saved.capture());
        assertThat(saved.getValue().getQueryKey()).isEqualTo("75000|paris");
        assertThat(saved.getValue().isFound()).isTrue();
    }

    @Test
    void looksUpAPostalCodeAloneAndKeepsCommunesWithoutCoordinatesUnknown() {
        answer = "[{\"nom\":\"Lyon\",\"centre\":{\"coordinates\":[null,45.76]}}]";

        assertThat(locator(true).locate(null, "69002")).isEmpty();
        assertThat(queries).singleElement().asString().contains("codePostal=69002").doesNotContain("&nom=");

        answer = "[]";
        assertThat(locator(true).locate("Nulle-Part", "99999")).isEmpty();
        // The postal code, then the name alone, which is not known either.
        assertThat(queries).hasSize(3);
    }

    @Test
    void answersFromTheCache() {
        GeoPlace cached = new GeoPlace();
        cached.setQueryKey("|paris");
        cached.setFound(true);
        cached.setCity("Paris");
        cached.setDepartmentCode("75");
        cached.setRegionCode("11");
        cached.setLatitude(48.8589);
        cached.setLongitude(2.347);
        when(places.findById("|paris")).thenReturn(Optional.of(cached));

        assertThat(locator(true).locate("Paris", "not a code")).get().extracting(GeoLocator.Place::departmentCode).isEqualTo("75");
        GeoPlace withoutCoordinates = new GeoPlace();
        withoutCoordinates.setFound(true);
        when(places.findById("|lyon")).thenReturn(Optional.of(withoutCoordinates));
        assertThat(locator(true).locate("Lyon", null)).isEmpty();
        assertThat(queries).isEmpty();
    }

    @Test
    void remembersUnknownPlaces() {
        answer = "[]";

        assertThat(locator(true).locate("Atlantis", null)).isEmpty();

        ArgumentCaptor<GeoPlace> saved = ArgumentCaptor.forClass(GeoPlace.class);
        verify(places).save(saved.capture());
        assertThat(saved.getValue().isFound()).isFalse();

        GeoPlace unknown = new GeoPlace();
        unknown.setFound(false);
        when(places.findById("|atlantis")).thenReturn(Optional.of(unknown));
        assertThat(locator(true).locate("Atlantis", null)).isEmpty();
        assertThat(queries).hasSize(1);
    }

    @Test
    void staysQuietWhenDisabledUnavailableOrAskedNothing() {
        assertThat(locator(false).locate("Lyon", null)).isEmpty();
        assertThat(locator(true).locate(" ", null)).isEmpty();
        assertThat(queries).isEmpty();

        status = 503;
        assertThat(locator(true).locate("Lyon", "69002")).isEmpty();
        verify(places, never()).save(any());
        verify(metrics).geocodingTimedOut();
    }

    @Test
    void locatesAStreetAddressOnceAndKeepsIt() {
        GeoLocator locator = locator(true);
        assertThat(locator.canLocate()).isTrue();

        assertThat(locator.locateAddress(" 10 rue de la Paix, Paris ")).contains(new GeoLocator.Place("Paris", "75", null, 48.869, 2.331));
        assertThat(queries).singleElement().asString().isEqualTo("address:limit=1&q=10+rue+de+la+Paix%2C+Paris");
        ArgumentCaptor<GeoPlace> saved = ArgumentCaptor.forClass(GeoPlace.class);
        verify(places).save(saved.capture());
        assertThat(saved.getValue().getQueryKey()).isEqualTo("address|10 rue de la paix paris");

        GeoPlace cached = saved.getValue();
        when(places.findById("address|10 rue de la paix paris")).thenReturn(Optional.of(cached));
        assertThat(locator.locateAddress("10 rue de la Paix, Paris")).isPresent();
        assertThat(queries).hasSize(1);
    }

    @Test
    void leavesAnUncertainOrUnreachableAddressUnknown() {
        addressAnswer = addressAnswer.replace("0.97", "0.31");
        assertThat(locator(true).locateAddress("rue inconnue")).isEmpty();
        ArgumentCaptor<GeoPlace> saved = ArgumentCaptor.forClass(GeoPlace.class);
        verify(places).save(saved.capture());
        assertThat(saved.getValue().isFound()).isFalse();

        status = 500;
        assertThat(locator(true).locateAddress("autre adresse")).isEmpty();
        assertThat(locator(false).locateAddress("10 rue de la Paix")).isEmpty();
        assertThat(locator(false).canLocate()).isFalse();
        assertThat(locator(true).locateAddress("  ")).isEmpty();
        // A very long address is kept under its hash.
        status = 200;
        addressAnswer = addressAnswer.replace("0.31", "0.9");
        locator(true).locateAddress("a".repeat(300));
        verify(places, org.mockito.Mockito.atLeastOnce()).findById(org.mockito.ArgumentMatchers.matches("address\\|[0-9a-f]{64}"));
    }

    @Test
    void readsCitiesFromTheCacheAloneAndLooksUpTheOthersInTheBackground() {
        GeoPlace courbevoie = new GeoPlace();
        courbevoie.setQueryKey("|courbevoie");
        courbevoie.setFound(true);
        courbevoie.setCity("Courbevoie");
        courbevoie.setLatitude(48.8976);
        courbevoie.setLongitude(2.2574);
        GeoPlace unknown = new GeoPlace();
        unknown.setQueryKey("|nulle part");
        when(places.findAllById(any())).thenReturn(List.of(courbevoie, unknown));
        GeoLocator locator = locator(true);
        List<Runnable> queued = new ArrayList<>();
        locator.lookUpWith(queued::add);

        java.util.Map<String, GeoLocator.Place> found = locator.cachedCities(List.of("Courbevoie", "Nulle part", "Lyon", "Lyon", "LYON", " "));

        // Courbevoie as cached, nowhere not found, Lyon not cached: nothing asked yet, Lyon queued once.
        assertThat(found).containsOnlyKeys("Courbevoie");
        assertThat(found.get("Courbevoie").latitude()).isEqualTo(48.8976);
        assertThat(queries).isEmpty();
        assertThat(queued).hasSize(1);
        locator.cachedCities(List.of("Lyon"));
        assertThat(queued).as("Lyon is being looked up already").hasSize(1);

        queued.get(0).run();
        assertThat(queries).singleElement().asString().contains("nom=");
        verify(places).save(any(GeoPlace.class));
        locator.cachedCities(List.of("Lyon"));
        assertThat(queued).as("looked up, it may be asked again if still not cached").hasSize(2);

        GeoLocator off = locator(false);
        List<Runnable> none = new ArrayList<>();
        off.lookUpWith(none::add);
        assertThat(off.cachedCities(List.of("Lyon"))).isEmpty();
        assertThat(off.cachedCities(List.of())).isEmpty();
        assertThat(none).isEmpty();
        GeoLocator full = locator(true);
        full.lookUpWith(work -> {
            throw new java.util.concurrent.RejectedExecutionException("full");
        });
        assertThat(full.cachedCities(List.of("Lyon"))).isEmpty();
    }

    @Test
    void leavesAServiceThatFailedAloneForAMinute() {
        java.util.concurrent.atomic.AtomicReference<Instant> now = new java.util.concurrent.atomic.AtomicReference<>(NOW);
        Clock clock = new Clock() {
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
                return now.get();
            }
        };
        OfferProperties properties = new OfferProperties(true, Duration.ofMinutes(5), Duration.ofSeconds(2), 10,
            Duration.ofHours(1), 90, "IndezyBot/test", true, "http://127.0.0.1:" + server.getAddress().getPort(),
            "http://127.0.0.1:" + server.getAddress().getPort() + "/geocodage");
        GeoLocator locator = new GeoLocator(places, properties, HttpClient.newHttpClient(), clock, metrics);
        status = 503;

        assertThat(locator.locate("Lyon", null)).isEmpty();
        assertThat(locator.locate("Rennes", null)).isEmpty();
        assertThat(locator.locateAddress("10 rue de la Paix")).isEmpty();
        assertThat(locator.locateAddress("2 place du Capitole")).isEmpty();
        // One failure each: the other places waited on no second timeout.
        assertThat(queries).hasSize(2);

        status = 200;
        now.set(NOW.plus(GeoLocator.PAUSE_AFTER_FAILURE).plusSeconds(1));
        assertThat(locator.locate("Courbevoie", null)).isPresent();
        assertThat(locator.locateAddress("10 rue de la Paix")).isPresent();
        assertThat(queries).hasSize(4);
    }

    @Test
    void coversNullCityNoBackgroundBlankCityAddressMissingCoordsScoreContextAndHalfCoords() {
        // cachedCities with null city and background == null; cachedCity helper
        GeoLocator noBg = locator(true);
        assertThat(noBg.cachedCities(java.util.Arrays.asList(null, "Lyon"))).isEmpty();
        assertThat(noBg.cachedCity("Lyon")).isEmpty();

        // Blank city with valid postal code skips &nom= param
        assertThat(locator(true).locate("   ", "92400")).isPresent();

        // locateAddress with empty features (null coords), missing score, and missing context
        addressAnswer = "{\"type\":\"FeatureCollection\",\"features\":[]}";
        assertThat(locator(true).locateAddress("1 rue vide")).isEmpty();

        addressAnswer = "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\"," +
            "\"geometry\":{\"type\":\"Point\",\"coordinates\":[2.33,48.86]},\"properties\":{\"city\":\"Paris\"}}]}";
        assertThat(locator(true).locateAddress("2 rue sans score")).isEmpty();

        addressAnswer = "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\"," +
            "\"geometry\":{\"type\":\"Point\",\"coordinates\":[2.33,48.86]},\"properties\":{\"score\":0.9,\"city\":\"Paris\"}}]}";
        assertThat(locator(true).locateAddress("3 rue sans contexte"))
            .hasValueSatisfying(p -> assertThat(p.departmentCode()).isNull());

        // Cached GeoPlace with found=true, latitude != null, longitude == null -> empty
        GeoPlace half = new GeoPlace();
        half.setQueryKey("|half");
        half.setFound(true);
        half.setLatitude(48.85);
        half.setLongitude(null);
        when(places.findById("|half")).thenReturn(Optional.of(half));
        assertThat(locator(true).locate("half", null)).isEmpty();
    }

    private GeoLocator locator(boolean enabled) {
        OfferProperties properties = new OfferProperties(true, Duration.ofMinutes(5), Duration.ofSeconds(2), 10,
            Duration.ofHours(1), 90, "IndezyBot/test", enabled, "http://127.0.0.1:" + server.getAddress().getPort(),
            "http://127.0.0.1:" + server.getAddress().getPort() + "/geocodage");
        return new GeoLocator(places, properties, HttpClient.newHttpClient(), Clock.fixed(NOW, ZoneOffset.UTC), metrics);
    }
}
