package dev.swirlit.indezy.service;

import com.sun.net.httpserver.HttpServer;
import dev.swirlit.indezy.dto.CompanyDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CompanyDirectoryTest {

    private HttpServer server;
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String answer = """
        {"results": [
          {"siren": "542051180", "nom_complet": "TOTALENERGIES SE (TOTALENERGIES)", "nom_raison_sociale": "TOTALENERGIES SE",
           "nature_juridique": "5599", "activite_principale": "70.10Z", "etat_administratif": "A",
           "siege": {"adresse": "2 PLACE JEAN MILLIER 92400 COURBEVOIE", "code_postal": "92400", "libelle_commune": "COURBEVOIE"}},
          {"siren": "123456789", "nom_complet": "ANCIENNE ESN", "nature_juridique": "5785", "etat_administratif": "C",
           "siege": {"adresse": "1 RUE DU PORT", "libelle_commune": "LYON"}}
        ], "total_results": 2}""";
    private CompanyDirectory directory;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            queries.add(exchange.getRequestURI().getRawQuery());
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        directory = new CompanyDirectory(HttpClient.newHttpClient(), Clock.fixed(Instant.parse("2026-10-31T10:00:00Z"), ZoneOffset.UTC),
            "IndezyTest");
        ReflectionTestUtils.setField(directory, "url", "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void findsCompaniesWithTheirHeadOfficeLegalFormAndVatNumber() {
        List<CompanyDto> found = directory.search("  total   energies ");

        assertThat(found).containsExactly(
            new CompanyDto("542051180", "TOTALENERGIES SE", "2 PLACE JEAN MILLIER", "92400", "COURBEVOIE", "70.10Z", "SA",
                "FR59542051180", false),
            new CompanyDto("123456789", "ANCIENNE ESN", "1 RUE DU PORT", null, "LYON", null, "5785", "FR32123456789", true));
        assertThat(queries).containsExactly("per_page=5&q=total+energies");
        // Kept a day: the same words, whatever their case, are not asked again.
        directory.search("Total Energies");
        assertThat(queries).hasSize(1);
    }

    @Test
    void asksNothingForAQueryTooShortOrTooLong() {
        assertThat(directory.search("ab")).isEmpty();
        assertThat(directory.search(null)).isEmpty();
        assertThat(directory.search("x".repeat(101))).isEmpty();
        assertThat(queries).isEmpty();
    }

    @Test
    void findsNothingWhenTheDirectoryFails() {
        status = 503;
        assertThat(directory.search("acme")).isEmpty();
        status = 200;
        answer = "not json";
        assertThat(directory.search("other")).isEmpty();
    }

    @Test
    void computesTheVatNumberAndCutsTheStreet() {
        assertThat(CompanyDirectory.vatNumber("542051180")).isEqualTo("FR59542051180");
        assertThat(CompanyDirectory.vatNumber("12345")).isNull();
        assertThat(CompanyDirectory.vatNumber(null)).isNull();
        assertThat(CompanyDirectory.street(null, "75001", "PARIS")).isNull();
        assertThat(CompanyDirectory.street("75001 PARIS", "75001", "PARIS")).isNull();
        assertThat(CompanyDirectory.street("3 rue X", null, null)).isEqualTo("3 rue X");
    }

    @Test
    void readsWhoTheRegistryNamesForAnEstablishmentAfresh() {
        answer = """
            {"results": [{"siren": "552100554", "nom_complet": "ALICE TEST", "nature_juridique": "1000", "etat_administratif": "A",
              "dirigeants": [{"nom": "MARTIN", "prenoms": "Paul", "type_dirigeant": "personne physique"},
                             {"siren": "123456789", "nom": "HOLDING", "type_dirigeant": "personne morale"}],
              "matching_etablissements": [{"siret": "55210055400012", "etat_administratif": "A"},
                                          {"siret": "55210055400020", "etat_administratif": "F"}]}]}""";
        assertThat(directory.registration("55210055400012")).contains(
            new CompanyDirectory.Registration("552100554", true, true, List.of("Paul MARTIN", "ALICE TEST")));
        assertThat(directory.registration("55210055400020")).hasValueSatisfying(found -> assertThat(found.establishmentActive()).isFalse());
        assertThat(queries).last().isEqualTo("per_page=1&q=55210055400020");
        assertThat(directory.registration("73282932000074")).isEmpty();
        assertThat(directory.registration("not a siret")).isEmpty();
        assertThat(directory.registration(null)).isEmpty();

        status = 503;
        assertThatThrownBy(() -> directory.registration("55210055400012")).isInstanceOf(CompanyDirectory.UnavailableException.class);
        server.stop(0);
        assertThatThrownBy(() -> directory.registration("55210055400012")).isInstanceOf(CompanyDirectory.UnavailableException.class);
    }

    @Test
    void loadsOpenDataProfileWithHeadcountIdccAndEgaproScore() {
        server.createContext("/egapro/search", exchange -> {
            byte[] body = """
                {"data": [{"siren": "542051180", "notes": {"2024": 89, "2025": 93}}]}"""
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        ReflectionTestUtils.setField(directory, "egaproUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/egapro");
        answer = """
            {"results": [{"siren": "542051180", "nom_raison_sociale": "SYNTEC CORP", "nature_juridique": "5710",
              "activite_principale": "62.01Z", "tranche_effectif_salarie": "32", "date_creation": "2012-03-15",
              "complements": {"liste_idcc": ["1486"], "est_ess": true, "est_societe_mission": true, "egapro_renseignee": true}}]}""";

        var profile = directory.profileBySiren("542051180");
        assertThat(profile).isPresent();
        assertThat(profile.get().headcountLabel()).isEqualTo("250–499 salariés");
        assertThat(profile.get().creationDate()).isEqualTo("2012-03-15");
        assertThat(profile.get().conventionLabel()).contains("Syntec");
        assertThat(profile.get().ess()).isTrue();
        assertThat(profile.get().societeMission()).isTrue();
        assertThat(profile.get().egaproScore()).isEqualTo(93);
        assertThat(profile.get().egaproYear()).isEqualTo(2025);

        assertThat(directory.profileBySiren("invalid")).isEmpty();
        assertThat(directory.profileBySiren(null)).isEmpty();
    }

    @Test
    void coversOpenDataAndEgaproFallbackAndErrorBranches() {
        // Fallback single "note" + "annee", non-year keys in "notes", nom_complet fallback, and 503/mismatch paths
        final String[] egaproBody = {"""
            {"data": [{"siren": "111222333", "notes": {"meta": "x", "2024": "na"}, "note": 87, "annee": 2024}]}"""};
        final int[] egaproStatus = {200};
        server.createContext("/egapro2/search", exchange -> {
            byte[] body = egaproBody[0].getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(egaproStatus[0], body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        ReflectionTestUtils.setField(directory, "egaproUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/egapro2");
        answer = """
            {"results": [{"siren": "111222333", "nom_complet": "FALLBACK NAME",
              "complements": {"liste_idcc": ["", "9999"], "egapro_renseignee": true}}]}""";

        var p1 = directory.profileBySiren("111222333");
        assertThat(p1).isPresent();
        assertThat(p1.get().companyName()).isEqualTo("FALLBACK NAME");
        assertThat(p1.get().egaproScore()).isEqualTo(87);
        assertThat(p1.get().egaproYear()).isEqualTo(2024);

        // Egapro 503 -> profile still succeeds with null egaproScore
        egaproStatus[0] = 503;
        answer = """
            {"results": [{"siren": "222333444", "nom_raison_sociale": "NO EGAPRO",
              "complements": {"egapro_renseignee": true}}]}""";
        var p2 = directory.profileBySiren("222333444");
        assertThat(p2).isPresent();
        assertThat(p2.get().egaproScore()).isNull();

        // Blank egaproUrl -> skips HTTP call; SIREN mismatch in results -> empty; 503 search -> empty
        ReflectionTestUtils.setField(directory, "egaproUrl", "  ");
        answer = """
            {"results": [{"siren": "333444555", "nom_raison_sociale": "SKIP EGAPRO",
              "complements": {"egapro_renseignee": true}}]}""";
        assertThat(directory.profileBySiren("333444555")).isPresent();

        answer = """
            {"results": [{"siren": "999999999", "nom_raison_sociale": "OTHER"}]}""";
        assertThat(directory.profileBySiren("444555666")).isEmpty();

        status = 503;
        assertThat(directory.profileBySiren("555666777")).isEmpty();
    }

    @Test
    void coversNullFieldsNonMatchingEgaproOlderNotesAndInterruptedHttp() throws Exception {
        // search with null nature_juridique; registration with missing prenoms/nom/nom_complet & non-matching etab
        answer = """
            {"results": [{"siren": "666777888", "nom_raison_sociale": "NULL NATURE", "etat_administratif": "A",
              "siege": {"adresse": "5 rue B"}}]}""";
        assertThat(directory.search("nullnature")).singleElement()
            .satisfies(c -> assertThat(c.legalForm()).isNull());
        answer = """
            {"results": [{"siren": "666777888", "nom_raison_sociale": "NULL NATURE", "etat_administratif": "A",
              "dirigeants": [{"nom": "SOLO", "type_dirigeant": "personne physique"},
                             {"type_dirigeant": "personne physique"}],
              "matching_etablissements": [{"siret": "66677788899999", "etat_administratif": "F"}],
              "nature_juridique": "1000"}]}""";
        assertThat(directory.registration("66677788800011")).hasValueSatisfying(reg -> {
            assertThat(reg.people()).containsExactly("SOLO");
            assertThat(reg.establishmentActive()).isTrue();
        });

        // Egapro: non-matching siren item, older year after newer year, non-object notes, note without numeric annee, null egaproUrl, null idcc
        final String[] egaproBody = {"""
            {"data": [{"siren": "000000000", "note": 50},
                      {"siren": "666777888", "notes": {"2025": 95, "2024": 80}}]}"""};
        server.createContext("/egapro3/search", exchange -> {
            byte[] body = egaproBody[0].getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        ReflectionTestUtils.setField(directory, "egaproUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/egapro3");
        answer = """
            {"results": [{"siren": "666777888", "nom_raison_sociale": "EGAPRO REVERSE",
              "complements": {"liste_idcc": [null, "1486"], "egapro_renseignee": true}}]}""";
        assertThat(directory.profileBySiren("666777888").orElseThrow().egaproScore()).isEqualTo(95);

        egaproBody[0] = """
            {"data": [{"siren": "777888999", "notes": "not-obj", "note": 82, "annee": "na"}]}""";
        answer = """
            {"results": [{"siren": "777888999", "nom_raison_sociale": "EGAPRO NO YEAR",
              "complements": {"egapro_renseignee": true}}]}""";
        var pNoYr = directory.profileBySiren("777888999").orElseThrow();
        assertThat(pNoYr.egaproScore()).isEqualTo(82);
        assertThat(pNoYr.egaproYear()).isNull();

        egaproBody[0] = """
            {"data": [{"siren": "888999000", "notes": "not-obj", "note": "na"}]}""";
        answer = """
            {"results": [{"siren": "888999000", "nom_raison_sociale": "EGAPRO EMPTY",
              "complements": {"egapro_renseignee": true}}]}""";
        assertThat(directory.profileBySiren("888999000").orElseThrow().egaproScore()).isNull();

        ReflectionTestUtils.setField(directory, "egaproUrl", null);
        answer = """
            {"results": [{"siren": "888999001", "nom_raison_sociale": "NULL EGAPRO URL",
              "complements": {"egapro_renseignee": true}}]}""";
        assertThat(directory.profileBySiren("888999001").orElseThrow().egaproScore()).isNull();

        // Non-1000 legal form in registration + egapro_renseignee == false in profileBySiren
        answer = """
            {"results": [{"siren": "888999002", "nom_complet": "SAS CORP", "nature_juridique": "5710",
              "etat_administratif": "A", "complements": {"egapro_renseignee": false}}]}""";
        assertThat(directory.registration("88899900200011")).hasValueSatisfying(reg -> assertThat(reg.people()).isEmpty());
        assertThat(directory.profileBySiren("888999002").orElseThrow().egaproScore()).isNull();

        // InterruptedException handled cleanly across search, registration, profileBySiren
        HttpClient interrupting = org.mockito.Mockito.mock(HttpClient.class);
        org.mockito.Mockito.when(interrupting.send(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenThrow(new InterruptedException("stop"));
        CompanyDirectory interruptedDir = new CompanyDirectory(interrupting,
            Clock.fixed(Instant.parse("2026-10-31T10:00:00Z"), ZoneOffset.UTC), "IndezyTest");
        ReflectionTestUtils.setField(interruptedDir, "url", "http://127.0.0.1:1");
        assertThat(interruptedDir.search("acme")).isEmpty();
        assertThat(Thread.interrupted()).isTrue();
        assertThatThrownBy(() -> interruptedDir.registration("55210055400012"))
            .isInstanceOf(CompanyDirectory.UnavailableException.class);
        assertThat(Thread.interrupted()).isTrue();
        assertThat(interruptedDir.profileBySiren("552100554")).isEmpty();
        assertThat(Thread.interrupted()).isTrue();
    }
}
