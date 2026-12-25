package dev.swirlit.indezy.integration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Alice shares a CV profile or a CV version through a link an ESN opens without an account; she sees it opened, then revokes it. */
class CvShareIntegrationTest extends TwoAccountsIntegrationTest {

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static HttpEntity<Void> linked(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Cv-Token", token);
        return new HttpEntity<>(headers);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sharesACvProfileThroughALinkOpenedWithoutAnAccount() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java", "Kafka")), Map.class);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", "2025-03-01", "techStack", "Kafka", "description", "Flux."), Map.class);
        long profile = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Kafka"), Map.class));

        Map<String, Object> created = call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", " ESN Alpha ",
            "layout", "ANONYMOUS", "days", 3), Map.class).getBody();
        String token = (String) created.get("token");
        assertThat(token).isNotBlank();
        assertThat((Map<String, Object>) created.get("share")).containsEntry("recipient", "ESN Alpha").containsEntry("profileName", "Backend")
            .containsEntry("active", true).containsEntry("openCount", 0);

        // Opened without an account: initials only, anonymized; preview does not inflate download count; downloads as PDF or Word.
        Map<String, Object> opened = exchange("/public/cv-shares", HttpMethod.GET, linked(token), Map.class).getBody();
        assertThat(opened).containsEntry("name", "A. M.").containsEntry("headline", "Lead Kafka").containsEntry("layout", "ANONYMOUS");
        ResponseEntity<byte[]> preview = exchange("/public/cv-shares/dossier?preview=true", HttpMethod.GET, linked(token), byte[].class);
        assertThat(preview.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).singleElement()
            .satisfies(share -> assertThat(share).containsEntry("openCount", 1).containsEntry("downloadCount", 0));
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/" + profile + "/history", null, List.class).getBody()).isEmpty();
        ResponseEntity<byte[]> pdf = exchange("/public/cv-shares/dossier", HttpMethod.GET, linked(token), byte[].class);
        assertThat(text(pdf.getBody())).contains("Lead Kafka", "Client communiqué sur demande").doesNotContain("Alice Corp", aliceEmail);
        assertThat(exchange("/public/cv-shares/dossier?format=DOCX", HttpMethod.GET, linked(token), byte[].class).getHeaders()
            .getContentDisposition().getFilename()).endsWith(".docx");
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).singleElement()
            .satisfies(share -> assertThat(share).containsEntry("openCount", 1).containsEntry("downloadCount", 2));
        // Eight viewers opening the link at once: each one shown it, and counted.
        java.util.concurrent.ExecutorService viewers = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            List<java.util.concurrent.Future<HttpStatus>> views = new java.util.ArrayList<>();
            for (int viewer = 0; viewer < 8; viewer++) {
                views.add(viewers.submit(() -> HttpStatus.valueOf(exchange("/public/cv-shares", HttpMethod.GET, linked(token), String.class)
                    .getStatusCode().value())));
            }
            for (java.util.concurrent.Future<HttpStatus> view : views) {
                assertThat(view.get(60, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(HttpStatus.OK);
            }
        } catch (InterruptedException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new AssertionError(e);
        } finally {
            viewers.shutdownNow();
        }
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).singleElement()
            .satisfies(share -> assertThat(share).containsEntry("openCount", 9));

        // A wrong token, another workspace's profile, and a revoked link: not found.
        assertThat(exchange("/public/cv-shares", HttpMethod.GET, linked("nope"), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", "Me"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", "Me", "days", 31), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        long id = ((Number) ((Map<String, Object>) created.get("share")).get("id")).longValue();
        assertThat(call(bob, HttpMethod.PUT, "/users/cv-shares/" + id + "/revoke", null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // Revoking keeps what was counted.
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-shares/" + id + "/revoke", null, Map.class).getBody()).containsEntry("active", false)
            .containsEntry("openCount", 9);
        assertThat(exchange("/public/cv-shares", HttpMethod.GET, linked(token), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // A profile deleted takes its links with it.
        String other = (String) call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", "ESN Beta"), Map.class)
            .getBody().get("token");
        call(alice, HttpMethod.DELETE, "/users/cv-profiles/" + profile, null, String.class);
        assertThat(exchange("/public/cv-shares", HttpMethod.GET, linked(other), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void refusesToShareAnAnonymizedCvThatStillNamesAClientAndSaysWhere() {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java")), Map.class);
        long mission = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON",
            "clientId", aliceClientId, "startDate", "2025-03-01", "techStack", "Kafka", "description", "Flux."), Map.class));
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Dupont", "clientId", aliceClientId), Map.class);
        long profile = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "missions",
            List.of(Map.of("id", mission, "text", "Flux de paie pour Alice Corp, avec 12 équipes et Lea Dupont."))), Map.class));

        Map<String, Object> audit = call(alice, HttpMethod.GET, "/users/cv-profiles/" + profile + "/audit", null, Map.class).getBody();
        List<Map<String, Object>> findings = (List<Map<String, Object>>) audit.get("findings");
        assertThat(findings).first()
            .satisfies(finding -> assertThat(finding).containsEntry("check", "LEAK").containsEntry("severity", "ERROR")
                .containsEntry("block", "Lead Kafka").containsEntry("detail", "Alice Corp"));
        // A contact of the workspace is found by their full name and their last name, accents aside.
        assertThat(findings).filteredOn(finding -> "LEAK".equals(finding.get("check"))).extracting(finding -> finding.get("detail"))
            .contains("Léa Dupont", "Dupont");
        // Named, the client is meant to be there.
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-profiles/" + profile + "/audit?layout=NAMED", null, Map.class)
            .getBody().get("findings")).noneSatisfy(finding -> assertThat(finding).containsEntry("check", "LEAK"));

        ResponseEntity<Map> refused = call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", "ESN",
            "layout", "ANONYMOUS"), Map.class);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((String) refused.getBody().get("message")).contains("still names Alice Corp");
        assertThat(call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", "ESN", "layout", "NAMED"), Map.class)
            .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(bob, HttpMethod.GET, "/users/cv-profiles/" + profile + "/audit", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sharesACvVersionKeptWithAnOpportunityThroughALink() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java", "Kafka")), Map.class);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON", "clientId", aliceClientId,
            "startDate", "2025-03-01", "techStack", "Kafka", "description", "Flux."), Map.class);
        long opportunity = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Data engineer", "dailyRate", 700, "status", "CONTACT",
            "clientId", aliceClientId), Map.class));
        long version = idOf(call(alice, HttpMethod.POST, "/projects/" + opportunity + "/cv-versions", Map.of("label", "ESN Alpha", "language", "EN",
            "wording", Map.of("headline", "Streaming lead", "skills", List.of("Kafka", "Java"),
                "missions", List.of(Map.of("number", 1, "description", "Real-time streams for Alice Corp.")))), Map.class));

        // Anonymized, the version's own wording still names the client: refused, and said where.
        ResponseEntity<Map> refused = call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("versionId", version, "recipient", "ESN Alpha",
            "layout", "ANONYMOUS"), Map.class);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((String) refused.getBody().get("message")).contains("still names Alice Corp");
        // A profile and a version at once, or neither: refused.
        assertThat(call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("versionId", version, "profileId", version, "recipient", "ESN"),
            String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("recipient", "ESN"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        // Another workspace's version is not found.
        assertThat(call(bob, HttpMethod.POST, "/users/cv-shares", Map.of("versionId", version, "recipient", "Me"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);

        Map<String, Object> created = call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("versionId", version, "recipient", "ESN Alpha"),
            Map.class).getBody();
        String token = (String) created.get("token");
        assertThat((Map<String, Object>) created.get("share")).containsEntry("versionId", (int) version)
            .containsEntry("projectId", (int) opportunity).containsEntry("profileName", "ESN Alpha").containsEntry("profileId", null);

        // Opened without an account: the version's wording, in its language, drawn from the profile's facts.
        assertThat(exchange("/public/cv-shares", HttpMethod.GET, linked(token), Map.class).getBody()).containsEntry("name", "Alice Martin")
            .containsEntry("headline", "Streaming lead").containsEntry("language", "EN");
        assertThat(text(exchange("/public/cv-shares/dossier", HttpMethod.GET, linked(token), byte[].class).getBody()))
            .contains("Streaming lead", "Real-time streams for Alice Corp.");
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).singleElement()
            .satisfies(share -> assertThat(share).containsEntry("profileName", "ESN Alpha").containsEntry("openCount", 1)
                .containsEntry("downloadCount", 1));

        // The version deleted takes its links with it; so does the opportunity, with its versions.
        call(alice, HttpMethod.DELETE, "/projects/" + opportunity + "/cv-versions/" + version, null, String.class);
        assertThat(exchange("/public/cv-shares", HttpMethod.GET, linked(token), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).isEmpty();
        long again = idOf(call(alice, HttpMethod.POST, "/projects/" + opportunity + "/cv-versions", Map.of("wording", Map.of("headline", "Lead",
            "skills", List.of("Kafka"), "missions", List.of())), Map.class));
        String other = (String) call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("versionId", again, "recipient", "ESN Beta"), Map.class)
            .getBody().get("token");
        call(alice, HttpMethod.DELETE, "/projects/" + opportunity, null, String.class);
        assertThat(exchange("/public/cv-shares", HttpMethod.GET, linked(other), String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void marksShareLinksInactiveAndDeletableWhenTheirProfileIsArchived() {
        long profile = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Java"), Map.class));
        Map<String, Object> created = call(alice, HttpMethod.POST, "/users/cv-shares", Map.of("profileId", profile, "recipient", "ESN Gamma"),
            Map.class).getBody();
        long shareId = ((Number) ((Map<String, Object>) created.get("share")).get("id")).longValue();

        call(alice, HttpMethod.PUT, "/users/cv-profiles/" + profile + "/archived", Map.of("archived", true), Map.class);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-shares", null, List.class).getBody()).singleElement()
            .satisfies(share -> assertThat(share).containsEntry("active", false));
        assertThat(call(alice, HttpMethod.DELETE, "/users/cv-shares/" + shareId, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);
    }
}
