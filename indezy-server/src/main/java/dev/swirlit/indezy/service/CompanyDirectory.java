package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CompanyDto;
import dev.swirlit.indezy.dto.ExternalBenchmarksDtos;
import dev.swirlit.indezy.scraping.Json;
import dev.swirlit.indezy.scraping.OfferProperties;
import dev.swirlit.indezy.util.ExpiringCache;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Looks companies up by name or SIREN in the French public directory, {@code recherche-entreprises.api.gouv.fr}, free and
 * keyless (see docs/features.md#company-lookup). Only the words typed are sent; answers are kept a day.
 */
@Service
@Slf4j
public class CompanyDirectory {

    static final int MIN_QUERY = 3;
    static final int MAX_QUERY = 100;
    static final int RESULTS = 5;
    private static final Duration TIMEOUT = Duration.ofSeconds(6);
    private static final int SIREN_LENGTH = 9;
    private static final int VAT_MODULUS = 97;
    private static final int VAT_OFFSET = 12;
    private static final int VAT_FACTOR = 3;
    /** The most frequent legal forms (INSEE's nature juridique codes), the others shown by their code. */
    private static final Map<String, String> LEGAL_FORMS = Map.of("1000", "EI", "5498", "EURL", "5499", "SARL", "5710", "SAS",
        "5720", "SASU", "5599", "SA", "5505", "SA", "6540", "SCI", "9220", "Association");
    private static final Map<String, String> HEADCOUNT_LABELS = Map.ofEntries(
        Map.entry("00", "0 salarié"), Map.entry("01", "1–2 salariés"), Map.entry("02", "3–5 salariés"),
        Map.entry("03", "6–9 salariés"), Map.entry("11", "10–19 salariés"), Map.entry("12", "20–49 salariés"),
        Map.entry("21", "50–99 salariés"), Map.entry("22", "100–199 salariés"), Map.entry("31", "200–249 salariés"),
        Map.entry("32", "250–499 salariés"), Map.entry("41", "500–999 salariés"), Map.entry("42", "1 000–1 999 salariés"),
        Map.entry("51", "2 000–4 999 salariés"), Map.entry("52", "5 000–9 999 salariés"), Map.entry("53", "10 000+ salariés")
    );
    private static final Map<String, String> CONVENTIONS = Map.of(
        "1486", "Syntec (Bureaux d'études techniques)",
        "2120", "Banque",
        "1672", "Sociétés d'assurances",
        "2148", "Télécommunications",
        "0044", "Industries chimiques",
        "3248", "Métallurgie",
        "1516", "Organismes de formation",
        "2216", "Commerce de détail et de gros"
    );

    private final HttpClient http;
    private final Clock clock;
    private final String userAgent;
    private final ExpiringCache<String, List<CompanyDto>> answers = new ExpiringCache<>(Duration.ofDays(1), 1_000);
    private final ExpiringCache<String, Optional<ExternalBenchmarksDtos.OpenDataProfile>> openDataCache =
        new ExpiringCache<>(Duration.ofDays(7), 1_000);

    @Value("${indezy.companies.url:https://recherche-entreprises.api.gouv.fr}")
    private String url;

    @Value("${indezy.egapro.url:https://egapro.travail.gouv.fr/api}")
    private String egaproUrl = "https://egapro.travail.gouv.fr/api";

    @Autowired
    public CompanyDirectory(OfferProperties properties, Clock clock) {
        this(HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build(),
            clock, properties.userAgent());
    }

    public CompanyDirectory(OfferProperties properties) {
        this(properties, Clock.systemUTC());
    }

    CompanyDirectory(HttpClient http, Clock clock, String userAgent) {
        this.http = http;
        this.clock = clock;
        this.userAgent = userAgent;
    }

    /** Up to {@value #RESULTS} companies matching a name or a SIREN; transient HTTP failures are never cached. */
    public List<CompanyDto> search(String query) {
        String words = query == null ? "" : query.strip().replaceAll("\\s+", " ");
        if (words.length() < MIN_QUERY || words.length() > MAX_QUERY) {
            return List.of();
        }
        String cacheKey = words.toLowerCase(Locale.ROOT);
        java.time.Instant now = clock.instant();
        List<CompanyDto> cached = answers.peek(cacheKey, now);
        if (cached != null) {
            return cached;
        }
        Optional<List<CompanyDto>> fetched = lookUp(words);
        if (fetched.isEmpty()) {
            return List.of();
        }
        answers.put(cacheKey, now, fetched.get());
        return fetched.get();
    }

    private Optional<List<CompanyDto>> lookUp(String words) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/search?per_page=" + RESULTS + "&q=" +
                    URLEncoder.encode(words, StandardCharsets.UTF_8)))
                .timeout(TIMEOUT)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .GET()
                .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IOException("directory answered " + response.statusCode());
            }
            List<CompanyDto> companies = new ArrayList<>();
            for (JsonNode result : Json.parse(response.body()).path("results")) {
                companies.add(company(result));
            }
            return Optional.of(List.copyOf(companies));
        } catch (IOException e) {
            log.warn("Company lookup failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static CompanyDto company(JsonNode result) {
        JsonNode office = result.path("siege");
        String siren = Json.text(result.path("siren"));
        String name = Json.text(result.path("nom_raison_sociale"));
        String postalCode = Json.text(office.path("code_postal"));
        String city = Json.text(office.path("libelle_commune"));
        String natureCode = Json.text(result.path("nature_juridique"));
        return new CompanyDto(siren, name != null ? name : Json.text(result.path("nom_complet")),
            street(Json.text(office.path("adresse")), postalCode, city), postalCode, city,
            Json.text(result.path("activite_principale")), natureCode == null ? null : LEGAL_FORMS.getOrDefault(natureCode, natureCode),
            vatNumber(siren), "C".equals(Json.text(result.path("etat_administratif"))));
    }

    /**
     * Who the registry names for an establishment: whether its legal unit and the establishment itself are active, and
     * the people it names (the entrepreneur of an EI, the executives of a company), each "first names last name".
     */
    public record Registration(String siren, boolean active, boolean establishmentActive, List<String> people) {

        public Registration {
            people = List.copyOf(people);
        }

        @Override
        public String toString() {
            return "Registration[active=" + active + ", establishmentActive=" + establishmentActive + "]";
        }
    }

    /** The registry is down or answered an error: nothing can be said of the SIRET. */
    public static final class UnavailableException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public UnavailableException(Throwable cause) {
            super("The company registry could not be reached", cause);
        }
    }

    /**
     * The registration of a SIRET, read afresh (a verification must not rest on a day-old answer); empty when the registry
     * knows no such establishment, and an {@link UnavailableException} when it cannot be asked.
     */
    public Optional<Registration> registration(String siret) {
        if (siret == null || !siret.matches("\\d{14}")) {
            return Optional.empty();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/search?per_page=1&q=" + siret))
                .timeout(TIMEOUT).header("User-Agent", userAgent).header("Accept", "application/json").GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IOException("directory answered " + response.statusCode());
            }
            String siren = siret.substring(0, SIREN_LENGTH);
            for (JsonNode result : Json.parse(response.body()).path("results")) {
                if (siren.equals(Json.text(result.path("siren")))) {
                    return Optional.of(registration(siret, result));
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            log.warn("Registry lookup failed: {}", e.getClass().getSimpleName());
            throw new UnavailableException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UnavailableException(e);
        }
    }

    private static Registration registration(String siret, JsonNode result) {
        boolean active = "A".equals(Json.text(result.path("etat_administratif")));
        boolean establishment = active;
        for (JsonNode office : result.path("matching_etablissements")) {
            if (siret.equals(Json.text(office.path("siret")))) {
                establishment = "A".equals(Json.text(office.path("etat_administratif")));
            }
        }
        List<String> people = new ArrayList<>();
        for (JsonNode person : result.path("dirigeants")) {
            String last = Json.text(person.path("nom"));
            if (last != null && !"personne morale".equals(Json.text(person.path("type_dirigeant")))) {
                String first = Json.text(person.path("prenoms"));
                people.add(first == null ? last : first + " " + last);
            }
        }
        if ("1000".equals(Json.text(result.path("nature_juridique"))) && Json.text(result.path("nom_complet")) != null) {
            people.add(Json.text(result.path("nom_complet")));
        }
        return new Registration(Json.text(result.path("siren")), active, establishment, people);
    }

    /** The head office's street, without the postal code and town the directory appends. */
    static String street(String address, String postalCode, String city) {
        if (address == null) {
            return null;
        }
        String tail = (postalCode == null ? "" : postalCode) + (city == null ? "" : " " + city);
        String street = address.strip();
        if (!tail.isBlank() && street.toUpperCase(Locale.ROOT).endsWith(tail.strip().toUpperCase(Locale.ROOT))) {
            street = street.substring(0, street.length() - tail.strip().length()).strip();
        }
        return street.isEmpty() ? null : street;
    }

    /**
     * Free French open-data profile for a 9-digit SIREN (INSEE Sirene headcount bracket, creation date, NAF, IDCC
     * collective bargaining agreement, ESS / Société à mission flags, plus keyless Egapro Index score when available).
     * Cached for 7 days on success only; transient failures are not cached.
     */
    public Optional<ExternalBenchmarksDtos.OpenDataProfile> profileBySiren(String rawSiren) {
        String siren = CompanyKeys.resolveSiren(rawSiren, null);
        if (siren == null) {
            return Optional.empty();
        }
        java.time.Instant now = clock.instant();
        Optional<ExternalBenchmarksDtos.OpenDataProfile> cached = openDataCache.peek(siren, now);
        if (cached != null) {
            return cached;
        }
        Optional<Optional<ExternalBenchmarksDtos.OpenDataProfile>> fetched = fetchOpenDataProfile(siren);
        if (fetched.isEmpty()) {
            return Optional.empty();
        }
        openDataCache.put(siren, now, fetched.get());
        return fetched.get();
    }

    private Optional<Optional<ExternalBenchmarksDtos.OpenDataProfile>> fetchOpenDataProfile(String siren) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/search?per_page=1&q=" + siren))
                .timeout(TIMEOUT).header("User-Agent", userAgent).header("Accept", "application/json").GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            for (JsonNode result : Json.parse(response.body()).path("results")) {
                if (siren.equals(Json.text(result.path("siren")))) {
                    return Optional.of(Optional.of(parseOpenData(siren, result)));
                }
            }
            return Optional.of(Optional.empty());
        } catch (IOException e) {
            log.debug("Open-data lookup failed for SIREN {}: {}", siren, e.getClass().getSimpleName());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private ExternalBenchmarksDtos.OpenDataProfile parseOpenData(String siren, JsonNode result) {
        String name = Json.text(result.path("nom_raison_sociale"));
        if (name == null) {
            name = Json.text(result.path("nom_complet"));
        }
        String hcCode = Json.text(result.path("tranche_effectif_salarie"));
        String hcLabel = hcCode == null ? null : HEADCOUNT_LABELS.get(hcCode);
        String creationDate = Json.text(result.path("date_creation"));
        String naf = Json.text(result.path("activite_principale"));
        String natureCode = Json.text(result.path("nature_juridique"));
        String legalForm = natureCode == null ? null : LEGAL_FORMS.getOrDefault(natureCode, natureCode);

        JsonNode complements = result.path("complements");
        List<String> idccCodes = new ArrayList<>();
        for (JsonNode code : complements.path("liste_idcc")) {
            String raw = Json.text(code);
            if (raw != null && !raw.isBlank()) {
                idccCodes.add(raw.strip());
            }
        }
        String conventionLabel = idccCodes.stream()
            .map(CONVENTIONS::get)
            .filter(java.util.Objects::nonNull)
            .findFirst()
            .orElse(null);
        boolean ess = complements.path("est_ess").asBoolean(false);
        boolean societeMission = complements.path("est_societe_mission").asBoolean(false);
        boolean hasEgapro = complements.path("egapro_renseignee").asBoolean(false);

        EgaproScore egapro = hasEgapro ? fetchEgaproScore(siren).orElse(null) : null;
        return new ExternalBenchmarksDtos.OpenDataProfile(
            siren, name, hcCode, hcLabel, creationDate, naf, legalForm,
            idccCodes, conventionLabel, ess, societeMission,
            egapro == null ? null : egapro.score(), egapro == null ? null : egapro.year());
    }

    private record EgaproScore(int score, Integer year) {
    }

    private Optional<EgaproScore> fetchEgaproScore(String siren) {
        if (egaproUrl == null || egaproUrl.isBlank()) {
            return Optional.empty();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(egaproUrl + "/search?q=" + siren + "&size=1"))
                .timeout(TIMEOUT).header("User-Agent", userAgent).header("Accept", "application/json").GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            for (JsonNode item : Json.parse(response.body()).path("data")) {
                if (siren.equals(Json.text(item.path("siren")))) {
                    JsonNode notes = item.path("notes");
                    if (notes.isObject()) {
                        Integer bestYear = null;
                        Integer bestScore = null;
                        for (var entry : notes.properties()) {
                            try {
                                int yr = Integer.parseInt(entry.getKey());
                                if (entry.getValue().isNumber() && (bestYear == null || yr > bestYear)) {
                                    bestYear = yr;
                                    bestScore = entry.getValue().asInt();
                                }
                            } catch (NumberFormatException ignored) {
                                // Skip non-year metadata keys.
                            }
                        }
                        if (bestScore != null) {
                            return Optional.of(new EgaproScore(bestScore, bestYear));
                        }
                    }
                    if (item.path("note").isNumber()) {
                        return Optional.of(new EgaproScore(item.path("note").asInt(),
                            item.path("annee").isNumber() ? item.path("annee").asInt() : null));
                    }
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            log.debug("Egapro lookup failed for SIREN {}: {}", siren, e.getClass().getSimpleName());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** The French intra-EU VAT number of a SIREN: FR, a two-digit key, then the SIREN. */
    static String vatNumber(String siren) {
        if (siren == null || !siren.matches("\\d{" + SIREN_LENGTH + "}")) {
            return null;
        }
        long key = (VAT_OFFSET + VAT_FACTOR * (Long.parseLong(siren) % VAT_MODULUS)) % VAT_MODULUS;
        return String.format(Locale.ROOT, "FR%02d%s", key, siren);
    }
}
