package dev.swirlit.indezy.scraping;

import dev.swirlit.indezy.model.GeoPlace;
import dev.swirlit.indezy.repository.GeoPlaceRepository;
import dev.swirlit.indezy.util.TextFolding;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Locates French cities through the government geocoding API ({@code geo.api.gouv.fr}): coordinates,
 * department and region of a commune, looked up by name and optional postal code. Every answer, unknown
 * places included, is cached in {@link GeoPlace}, so a place is asked once.
 */
@Slf4j
@Component
public class GeoLocator {

    public record Place(String city, String departmentCode, String regionCode, double latitude, double longitude) {
    }

    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    /** Addresses are cached beside the cities, told apart by this prefix. */
    private static final String ADDRESS_KEY = "address|";
    private static final int MAX_KEY = 200;
    /** Below this confidence the search guessed (a street of another town, a lone city): the address is left unknown. */
    static final double MIN_ADDRESS_SCORE = 0.4;
    /** After a failure, a service is left alone this long: a page or a run of many places waits on one timeout, not one each. */
    static final Duration PAUSE_AFTER_FAILURE = Duration.ofMinutes(1);

    private final GeoPlaceRepository places;
    private final OfferProperties properties;
    private final HttpClient http;
    private final Clock clock;
    private final OfferMetrics metrics;
    /** Keeps an answer in a transaction of its own: a read-only page asking would not keep it. None in the unit tests. */
    private TransactionTemplate keeping;
    /** Looks up in the background the places {@link #cachedCities} did not find; none in the unit tests but those setting one. */
    private Executor background;
    /** The places being looked up in the background, each once at a time. */
    private final Set<String> lookingUp = ConcurrentHashMap.newKeySet();
    /** Until when the communes' and the addresses' services are not asked, after one failed. */
    private volatile Instant communesPausedUntil = Instant.MIN;
    private volatile Instant addressesPausedUntil = Instant.MIN;

    public GeoLocator(GeoPlaceRepository places, OfferProperties properties, OfferMetrics metrics, PlatformTransactionManager manager,
                      @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this(places, properties, metrics, manager, executor, Clock.systemUTC());
    }

    @Autowired
    GeoLocator(GeoPlaceRepository places, OfferProperties properties, OfferMetrics metrics, PlatformTransactionManager manager,
               @Qualifier("applicationTaskExecutor") TaskExecutor executor, Clock clock) {
        this(places, properties, HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build(),
            clock, metrics);
        this.keeping = new TransactionTemplate(manager);
        this.keeping.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.background = executor;
    }

    /** Looks up the places not cached yet with {@code executor}. */
    void lookUpWith(Executor executor) {
        this.background = executor;
    }

    GeoLocator(GeoPlaceRepository places, OfferProperties properties, HttpClient http, Clock clock, OfferMetrics metrics) {
        this.places = places;
        this.properties = properties;
        this.http = http;
        this.clock = clock;
        this.metrics = metrics;
    }

    /** The commune named {@code city} (in {@code postalCode} when known); empty when unknown or not looked up. */
    public Optional<Place> locate(String city, String postalCode) {
        String name = Objects.requireNonNullElse(TextFolding.words(city), "");
        String code = postalCode != null && postalCode.trim().matches("\\d{5}") ? postalCode.trim() : null;
        if (name.isEmpty() && code == null) {
            return Optional.empty();
        }
        String key = (code == null ? "" : code) + "|" + name;
        Optional<GeoPlace> cached = places.findById(key);
        if (cached.isPresent()) {
            return toPlace(cached.get());
        }
        if (!properties.geocodingEnabled() || clock.instant().isBefore(communesPausedUntil)) {
            return Optional.empty();
        }
        try {
            GeoPlace place = lookUp(key, city, code);
            // "Paris 75000": a generic postal code matches no commune, the name alone does.
            if (!place.isFound() && code != null && !name.isEmpty()) {
                GeoPlace byName = lookUp(key, city, null);
                place = byName.isFound() ? byName : place;
            }
            keep(place);
            return toPlace(place);
        } catch (IOException e) {
            log.warn("Geocoding unavailable, left alone for {}: {}", PAUSE_AFTER_FAILURE, e.getMessage());
            metrics.geocodingTimedOut();
            communesPausedUntil = clock.instant().plus(PAUSE_AFTER_FAILURE);
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /**
     * The communes of these names, by name as given, read from the cache alone: a caller reading in a transaction waits on
     * no outside call, a page scoring hundreds of missions on none. A name never looked up is looked up in the background,
     * found the next time; a name not found is left out.
     */
    public Map<String, Place> cachedCities(Collection<String> cities) {
        Map<String, String> keys = new LinkedHashMap<>();
        for (String city : cities) {
            String name = TextFolding.words(city);
            if (name != null && !name.isEmpty()) {
                keys.putIfAbsent(city, "|" + name);
            }
        }
        if (keys.isEmpty()) {
            return Map.of();
        }
        Map<String, GeoPlace> cached = new HashMap<>();
        places.findAllById(new HashSet<>(keys.values())).forEach(place -> cached.put(place.getQueryKey(), place));
        Map<String, Place> found = new HashMap<>();
        keys.forEach((city, key) -> {
            GeoPlace place = cached.get(key);
            if (place == null) {
                lookUpLater(city, key);
            } else {
                toPlace(place).ifPresent(located -> found.put(city, located));
            }
        });
        return found;
    }

    /** The commune of this name from the cache alone, as {@link #cachedCities}; looked up in the background when never asked. */
    public Optional<Place> cachedCity(String city) {
        return Optional.ofNullable(cachedCities(List.of(city)).get(city));
    }

    private void lookUpLater(String city, String key) {
        if (background == null || !properties.geocodingEnabled() || !lookingUp.add(key)) {
            return;
        }
        try {
            background.execute(() -> {
                try {
                    locate(city, null);
                } finally {
                    lookingUp.remove(key);
                }
            });
        } catch (RuntimeException e) {
            // The executor is full or shutting down: the place is looked up another time.
            lookingUp.remove(key);
            log.debug("Place lookup not queued: {}", e.getClass().getSimpleName());
        }
    }

    private GeoPlace lookUp(String key, String city, String postalCode) throws IOException, InterruptedException {
        StringBuilder query = new StringBuilder(properties.geocodingUrl())
            .append("/communes?fields=nom,centre,codeDepartement,codeRegion&boost=population&limit=1");
        if (city != null && !city.isBlank()) {
            query.append("&nom=").append(URLEncoder.encode(city.strip(), StandardCharsets.UTF_8));
        }
        if (postalCode != null) {
            query.append("&codePostal=").append(postalCode);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(query.toString()))
            .timeout(TIMEOUT)
            .header("User-Agent", properties.userAgent())
            .header("Accept", "application/json")
            .GET()
            .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("geocoding answered " + response.statusCode());
        }
        GeoPlace place = new GeoPlace();
        place.setQueryKey(key);
        place.setResolvedAt(clock.instant());
        JsonNode commune = Json.parse(response.body()).path(0);
        JsonNode coordinates = commune.path("centre").path("coordinates");
        Double longitude = Json.decimal(coordinates.path(0));
        Double latitude = Json.decimal(coordinates.path(1));
        if (latitude != null && longitude != null) {
            place.setFound(true);
            place.setCity(Json.text(commune.path("nom")));
            place.setDepartmentCode(Json.text(commune.path("codeDepartement")));
            place.setRegionCode(Json.text(commune.path("codeRegion")));
            place.setLatitude(latitude);
            place.setLongitude(longitude);
        }
        return place;
    }

    /** Caches the answer, whatever transaction the caller reads in; one another request cached meanwhile is left as it is. */
    private void keep(GeoPlace place) {
        try {
            if (keeping == null) {
                places.save(place);
            } else {
                keeping.executeWithoutResult(status -> places.save(place));
            }
        } catch (DataIntegrityViolationException e) {
            log.debug("Place cached meanwhile");
        }
    }

    /** Whether places are looked up at all on this server. */
    public boolean canLocate() {
        return properties.geocodingEnabled();
    }

    /**
     * The street address {@code address} (number, street, postal code and city, in any order), from the national
     * address search; empty when unknown, too uncertain or not looked up. Cached like the cities.
     */
    public Optional<Place> locateAddress(String address) {
        String words = Objects.requireNonNullElse(TextFolding.words(address), "");
        if (words.isEmpty()) {
            return Optional.empty();
        }
        String key = ADDRESS_KEY + (words.length() + ADDRESS_KEY.length() <= MAX_KEY ? words : sha256(words));
        Optional<GeoPlace> cached = places.findById(key);
        if (cached.isPresent()) {
            return toPlace(cached.get());
        }
        if (!properties.geocodingEnabled() || clock.instant().isBefore(addressesPausedUntil)) {
            return Optional.empty();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(properties.addressUrl() + "/search?limit=1&q=" +
                    URLEncoder.encode(address.strip(), StandardCharsets.UTF_8)))
                .timeout(TIMEOUT)
                .header("User-Agent", properties.userAgent())
                .header("Accept", "application/json")
                .GET()
                .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IOException("address search answered " + response.statusCode());
            }
            GeoPlace place = new GeoPlace();
            place.setQueryKey(key);
            place.setResolvedAt(clock.instant());
            JsonNode feature = Json.parse(response.body()).path("features").path(0);
            JsonNode coordinates = feature.path("geometry").path("coordinates");
            Double longitude = Json.decimal(coordinates.path(0));
            Double latitude = Json.decimal(coordinates.path(1));
            Double score = Json.decimal(feature.path("properties").path("score"));
            if (latitude != null && longitude != null && score != null && score >= MIN_ADDRESS_SCORE) {
                place.setFound(true);
                place.setCity(Json.text(feature.path("properties").path("city")));
                String context = Json.text(feature.path("properties").path("context"));
                place.setDepartmentCode(context == null ? null : context.split(",")[0].strip());
                place.setLatitude(latitude);
                place.setLongitude(longitude);
            }
            keep(place);
            return toPlace(place);
        } catch (IOException e) {
            // The address is personal data: only the failure is logged.
            log.warn("Address search unavailable, left alone for {}: {}", PAUSE_AFTER_FAILURE, e.getClass().getSimpleName());
            addressesPausedUntil = clock.instant().plus(PAUSE_AFTER_FAILURE);
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Optional<Place> toPlace(GeoPlace place) {
        if (!place.isFound() || place.getLatitude() == null || place.getLongitude() == null) {
            return Optional.empty();
        }
        return Optional.of(new Place(place.getCity(), place.getDepartmentCode(), place.getRegionCode(),
            place.getLatitude(), place.getLongitude()));
    }
}
