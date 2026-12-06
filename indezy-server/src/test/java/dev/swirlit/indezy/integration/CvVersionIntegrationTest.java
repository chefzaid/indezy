package dev.swirlit.indezy.integration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Alice keeps the dossier she tailored to an opportunity as dated versions with it; Bob reaches none. */
class CvVersionIntegrationTest extends TwoAccountsIntegrationTest {

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsTailoredWordingAsDatedVersionsWithTheirOpportunity() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "position", "Développeuse",
            "skills", List.of("Java", "Kafka")), Map.class);
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON",
            "clientId", aliceClientId, "startDate", "2025-03-01", "techStack", "Kafka", "description", "Flux."), Map.class));
        String versions = "/projects/" + project + "/cv-versions";

        Map<String, Object> first = call(alice, HttpMethod.POST, versions, Map.of("label", " Sent to ESN Alpha ", "language", "FR", "wording",
            Map.of("headline", "Lead Kafka", "skills", List.of("Kafka", "Java"), "missions", List.of(Map.of("number", 1, "description", "Flux temps réel.")))),
            Map.class).getBody();
        assertThat(first).containsEntry("label", "Sent to ESN Alpha").containsEntry("language", "FR");
        call(alice, HttpMethod.POST, versions, Map.of("language", "EN", "wording", Map.of("headline", "Kafka lead")), Map.class);
        List<Map<String, Object>> listed = call(alice, HttpMethod.GET, versions, null, List.class).getBody();
        assertThat(listed).extracting(version -> ((Map<String, Object>) version.get("wording")).get("headline")).containsExactly("Kafka lead", "Lead Kafka");

        // Drawn from the profile's facts with the wording kept: the client named, or not when anonymized.
        long id = ((Number) first.get("id")).longValue();
        assertThat(text(call(alice, HttpMethod.GET, versions + "/" + id + "/dossier", null, byte[].class).getBody()))
            .contains("Lead Kafka", "Flux temps réel.", "Alice Corp");
        assertThat(text(call(alice, HttpMethod.GET, versions + "/" + id + "/dossier?layout=ANONYMOUS", null, byte[].class).getBody()))
            .doesNotContain("Alice Corp");
        assertThat(call(alice, HttpMethod.GET, versions + "/" + id + "/dossier?format=DOCX", null, byte[].class).getHeaders()
            .getContentDisposition().getFilename()).endsWith(".docx");

        // Restored as a review: the profile as it is now before, the version's wording after; no AI asked.
        Map<String, Object> review = call(alice, HttpMethod.GET, versions + "/" + id + "/review", null, Map.class).getBody();
        assertThat(review.get("headline")).isEqualTo(Map.of("before", "Développeuse", "after", "Lead Kafka"));
        assertThat((List<String>) review.get("skills")).containsExactly("Kafka", "Java");
        assertThat((List<Map<String, Object>>) review.get("missions")).singleElement()
            .satisfies(mission -> assertThat(mission).containsEntry("before", "Flux.").containsEntry("after", "Flux temps réel.")
                .containsEntry("id", (int) project));
        assertThat(call(bob, HttpMethod.GET, versions + "/" + id + "/review", null, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat((List<Map<String, Object>>) listed.get(1).get("changes")).isEmpty();

        // A newer mission won since lists first: the kept text stays with the mission it was written for, and the version
        // says what changed in the facts it relies on, until marked as reviewed.
        long newer = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Architecte data", "dailyRate", 700, "status", "WON",
            "clientId", aliceClientId, "startDate", "2026-06-01", "techStack", "Spark", "description", "Lac de données."), Map.class));
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "position", "Développeuse",
            "skills", List.of("Kafka")), Map.class);
        Map<String, Object> again = call(alice, HttpMethod.GET, versions + "/" + id + "/review", null, Map.class).getBody();
        assertThat((List<Map<String, Object>>) again.get("missions")).extracting(mission -> mission.get("id"), mission -> mission.get("after"))
            .containsExactly(org.assertj.core.groups.Tuple.tuple((int) newer, "Lac de données."), org.assertj.core.groups.Tuple.tuple((int) project, "Flux temps réel."));
        assertThat(text(call(alice, HttpMethod.GET, versions + "/" + id + "/dossier", null, byte[].class).getBody()))
            .contains("Flux temps réel.", "Lac de données.");
        Map<String, Object> flagged = ((List<Map<String, Object>>) call(alice, HttpMethod.GET, versions, null, List.class).getBody()).get(1);
        assertThat(((Map<String, Object>) flagged.get("wording")).get("missions")).isEqualTo(List.of(Map.of("number", 2, "description", "Flux temps réel.")));
        assertThat((List<Map<String, Object>>) flagged.get("changes")).extracting(change -> change.get("kind"), change -> change.get("label"))
            .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("SKILL_REMOVED", "Java"),
                org.assertj.core.groups.Tuple.tuple("ITEM_ADDED", "Architecte data"));
        // Renamed, it keeps its wording and still says what changed; an empty label names it by its date; Bob renames none.
        Map<String, Object> renamed = call(alice, HttpMethod.PUT, versions + "/" + id + "/label", Map.of("label", " Sent to ESN Beta "), Map.class).getBody();
        assertThat(renamed).containsEntry("label", "Sent to ESN Beta");
        assertThat((List<Object>) renamed.get("changes")).hasSize(2);
        assertThat(((Map<String, Object>) renamed.get("wording")).get("headline")).isEqualTo("Lead Kafka");
        assertThat(call(alice, HttpMethod.PUT, versions + "/" + id + "/label", Map.of("label", "x".repeat(81)), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(bob, HttpMethod.PUT, versions + "/" + id + "/label", Map.of("label", "Bob"), String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.PUT, versions + "/" + id + "/label", Map.of("label", " "), Map.class).getBody()).containsEntry("label", null);
        Map<String, Object> reviewed = call(alice, HttpMethod.PUT, versions + "/" + id + "/reviewed", null, Map.class).getBody();
        assertThat((List<Object>) reviewed.get("changes")).isEmpty();
        Map<String, Object> inStep = ((List<Map<String, Object>>) call(alice, HttpMethod.GET, versions, null, List.class).getBody()).get(1);
        assertThat((List<Object>) inStep.get("changes")).isEmpty();
        assertThat(((Map<String, Object>) inStep.get("wording")).get("missions")).isEqualTo(List.of(Map.of("number", 2, "description", "Flux temps réel.")));
        assertThat(call(bob, HttpMethod.PUT, versions + "/" + id + "/reviewed", null, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);

        assertThat(call(bob, HttpMethod.GET, versions, null, String.class).getStatusCode()).isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, versions, Map.of("wording", Map.of()), String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.POST, versions, Map.of("label", "x"), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(call(alice, HttpMethod.DELETE, versions + "/" + id, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.GET, versions, null, List.class).getBody()).hasSize(1);
        // The opportunity deleted takes its versions with it.
        call(alice, HttpMethod.DELETE, "/projects/" + project, null, String.class);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM cv_versions WHERE project_id = ?", Integer.class, project)).isZero();
    }
}
