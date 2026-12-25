package dev.swirlit.indezy.integration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.enums.OfferDatePrecision;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.repository.JobOfferRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Alice keeps CV profiles, draws each as its dossier and makes one the default; Bob reaches none of hers. */
class CvProfileIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private JobOfferRepository offers;

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    @Test
    void keepsABioAsLongAsTheSummaryItsDossierOpensWith() {
        int max = dev.swirlit.indezy.model.User.BIO_MAX;
        assertThat(call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail,
            "bio", "b".repeat(max)), Map.class).getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.OK);
        assertThat(call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail,
            "bio", "b".repeat(max + 1)), Map.class).getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.BAD_REQUEST);
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsNamedProfilesDrawnFromTheProfilesFacts() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "position", "Développeuse",
            "bio", "Dix ans de Java.", "skills", List.of("Java", "Kafka", "Angular")), Map.class);
        long kafka = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON",
            "clientId", aliceClientId, "startDate", "2025-03-01", "techStack", "Kafka", "description", "Flux de paie."), Map.class));
        long angular = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Dev Angular", "dailyRate", 550, "status", "WON",
            "clientId", aliceClientId, "startDate", "2023-03-01", "techStack", "Angular", "description", "Front."), Map.class));

        Map<String, Object> sources = call(alice, HttpMethod.GET, "/users/cv-profiles/sources", null, Map.class).getBody();
        assertThat((List<String>) sources.get("skills")).containsExactly("Java", "Kafka", "Angular");
        assertThat((List<Map<String, Object>>) sources.get("missions")).extracting(mission -> ((Number) mission.get("id")).longValue())
            .containsExactly(kafka, angular);

        Map<String, Object> backend = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", " Backend Kafka ", "headline", "Lead Kafka",
            "skills", List.of("Kafka", "Java"), "missions", List.of(Map.of("id", kafka, "text", "Flux de paie temps réel."))), Map.class).getBody();
        assertThat(backend).containsEntry("name", "Backend Kafka").containsEntry("isDefault", true).containsEntry("language", "FR");
        Map<String, Object> front = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Front", "language", "EN"), Map.class).getBody();
        assertThat(front).containsEntry("isDefault", false).containsEntry("skills", null);
        long backendId = ((Number) backend.get("id")).longValue();
        long frontId = ((Number) front.get("id")).longValue();

        String drawn = text(call(alice, HttpMethod.GET, "/users/cv-profiles/" + backendId + "/dossier", null, byte[].class).getBody());
        assertThat(drawn).contains("Lead Kafka", "Kafka · Java", "Flux de paie temps réel.", "Alice Corp").doesNotContain("Dev Angular", "Angular");
        // The default draws the plain dossier download too.
        assertThat(text(call(alice, HttpMethod.GET, "/users/dossier", null, byte[].class).getBody())).contains("Flux de paie temps réel.");
        assertThat(text(call(alice, HttpMethod.GET, "/users/cv-profiles/" + frontId + "/dossier?layout=ANONYMOUS", null, byte[].class).getBody()))
            .contains("Skills profile", "Dev Angular").doesNotContain("Alice Corp");

        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + frontId + "/default", null, Map.class).getBody()).containsEntry("isDefault", true);
        call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backendId, Map.of("name", "Backend", "summary", "Kafka avant tout."), Map.class);
        List<Map<String, Object>> listed = call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody();
        assertThat(listed).extracting(profile -> profile.get("name")).containsExactly("Backend", "Front");
        assertThat(listed.getFirst()).containsEntry("isDefault", false).containsEntry("summary", "Kafka avant tout.").containsEntry("skills", null);

        // Bob reaches none of them.
        assertThat(call(bob, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody()).isEmpty();
        assertThat(call(bob, HttpMethod.GET, "/users/cv-profiles/" + backendId + "/dossier", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/users/cv-profiles/" + backendId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", " "), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);

        // The default deleted, the oldest one left takes its place; at most 20.
        assertThat(call(alice, HttpMethod.DELETE, "/users/cv-profiles/" + frontId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody()).singleElement()
            .satisfies(profile -> assertThat((Map<String, Object>) profile).containsEntry("isDefault", true));
        for (int index = 0; index < 19; index++) {
            call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Profil " + index), Map.class);
        }
        ResponseEntity<Map> refused = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "De trop"), Map.class);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void flagsAProfileToReviewWhenAFactItReliesOnChanges() {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java", "Kafka")), Map.class);
        long mission = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 650, "status", "WON",
            "clientId", aliceClientId, "startDate", "2025-03-01", "techStack", "Kafka", "description", "Flux."), Map.class));
        long profile = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "skills", List.of("Kafka", "Java"),
            "missions", List.of(Map.of("id", mission, "text", "Flux de paie temps réel."))), Map.class));
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody()).singleElement()
            .satisfies(listed -> assertThat(listed).containsEntry("changes", List.of()));

        // The mission's stack changes, a skill goes, a mission is won.
        Map<String, Object> project = call(alice, HttpMethod.GET, "/projects/" + mission, null, Map.class).getBody();
        project.remove("contractChecks");
        project.put("techStack", "Kafka, Flink");
        call(alice, HttpMethod.PUT, "/projects/" + mission, project, Map.class);
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills", List.of("Java")),
            Map.class);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Architecte", "dailyRate", 700, "status", "WON", "clientId", aliceClientId,
            "startDate", "2026-11-02"), Map.class);

        List<Map<String, Object>> changes = (List<Map<String, Object>>) ((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-profiles",
            null, List.class).getBody()).getFirst().get("changes");
        assertThat(changes).containsExactly(Map.of("kind", "SKILL_REMOVED", "label", "Kafka", "fields", List.of()),
            Map.of("kind", "ITEM_CHANGED", "label", "Lead Kafka", "fields", List.of("stack")),
            Map.of("kind", "ITEM_ADDED", "label", "Architecte", "fields", List.of()));

        // Reviewed: in step again.
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + profile + "/reviewed", null, Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody()).singleElement()
            .satisfies(listed -> assertThat(listed).containsEntry("changes", List.of()));
        assertThat(call(bob, HttpMethod.PUT, "/users/cv-profiles/" + profile + "/reviewed", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void duplicatesAndArchivesProfilesTheDefaultPassingOn() {
        long backend = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Kafka",
            "skills", List.of("Java")), Map.class));
        Map<String, Object> copy = call(alice, HttpMethod.POST, "/users/cv-profiles/" + backend + "/duplicate", null, Map.class).getBody();
        assertThat(copy).containsEntry("name", "Backend (copy)").containsEntry("headline", "Lead Kafka").containsEntry("skills", List.of("Java"))
            .containsEntry("isDefault", false).containsEntry("archived", false);
        long copyId = ((Number) copy.get("id")).longValue();

        // The default archived: the other becomes the default; an archived one cannot be the default.
        Map<String, Object> archived = call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend + "/archived", Map.of("archived", true),
            Map.class).getBody();
        assertThat(archived).containsEntry("archived", true).containsEntry("isDefault", false);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody())
            .filteredOn(profile -> ((Number) profile.get("id")).longValue() == copyId).singleElement()
            .satisfies(profile -> assertThat(profile).containsEntry("isDefault", true));
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend + "/default", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);

        // Archived ones are out of the limit of 20 active; brought back, within it.
        for (int index = 0; index < 19; index++) {
            call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Profil " + index), Map.class);
        }
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend + "/archived", Map.of("archived", false), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles/" + copyId + "/duplicate", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        call(alice, HttpMethod.DELETE, "/users/cv-profiles/" + copyId, null, String.class);
        assertThat(call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend + "/archived", Map.of("archived", false), Map.class).getBody())
            .containsEntry("archived", false);
        assertThat(call(bob, HttpMethod.POST, "/users/cv-profiles/" + backend + "/duplicate", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsEachEditInTheProfilesHistoryToCompareAndRestore() {
        long backend = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Kafka"), Map.class));
        String history = "/users/cv-profiles/" + backend + "/history";
        assertThat(call(alice, HttpMethod.GET, history, null, List.class).getBody()).isEmpty();

        call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend, Map.of("name", "Backend", "headline", "Lead Kafka streaming"), Map.class);
        // Saved as it was: no revision.
        call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend, Map.of("name", "Backend", "headline", "Lead Kafka streaming"), Map.class);
        call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend, Map.of("name", "Backend", "headline", "Architecte Kafka", "accent", "#1a73e8"),
            Map.class);
        List<Map<String, Object>> revisions = call(alice, HttpMethod.GET, history, null, List.class).getBody();
        assertThat(revisions).extracting(revision -> ((Map<String, Object>) revision.get("details")).get("headline"))
            .containsExactly("Lead Kafka streaming", "Lead Kafka");
        assertThat(revisions).extracting(revision -> revision.get("kind")).containsOnly("EDIT");

        // Restored: the profile as it was first, the one replaced kept in turn.
        long first = ((Number) revisions.get(1).get("id")).longValue();
        Map<String, Object> restored = call(alice, HttpMethod.POST, history + "/" + first + "/restore", null, Map.class).getBody();
        assertThat(restored).containsEntry("headline", "Lead Kafka").containsEntry("accent", null);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, history, null, List.class).getBody()).first()
            .satisfies(revision -> assertThat(revision).containsEntry("kind", "RESTORE")
                .extractingByKey("details").asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP).containsEntry("headline", "Architecte Kafka"));

        assertThat(call(bob, HttpMethod.GET, history, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.POST, history + "/" + first + "/restore", null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.POST, history + "/999999/restore", null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Twenty kept at most; the profile deleted takes them with it.
        for (int index = 0; index < 22; index++) {
            call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend, Map.of("name", "Backend", "headline", "Titre " + index), Map.class);
        }
        assertThat(call(alice, HttpMethod.GET, history, null, List.class).getBody()).hasSize(20);
        call(alice, HttpMethod.DELETE, "/users/cv-profiles/" + backend, null, String.class);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM cv_profile_revisions WHERE profile_id = ?", Integer.class, backend)).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsTheProfileAsItWentOutInADownloadOnce() {
        long backend = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Kafka"), Map.class));
        String history = "/users/cv-profiles/" + backend + "/history";

        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/" + backend + "/dossier", null, byte[].class).getStatusCode()).isEqualTo(HttpStatus.OK);
        // Downloaded again as it was: kept once.
        call(alice, HttpMethod.GET, "/users/cv-profiles/" + backend + "/dossier?format=DOCX", null, byte[].class);
        List<Map<String, Object>> revisions = call(alice, HttpMethod.GET, history, null, List.class).getBody();
        assertThat(revisions).singleElement().satisfies(revision -> assertThat(revision).containsEntry("kind", "EXPORT")
            .extractingByKey("details").asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP).containsEntry("headline", "Lead Kafka"));

        // Changed, then downloaded: the edit and the new download both kept; the profile by default, as the profile's own dossier draws it.
        call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend, Map.of("name", "Backend", "headline", "Architecte Kafka"), Map.class);
        call(alice, HttpMethod.PUT, "/users/cv-profiles/" + backend + "/default", null, Map.class);
        call(alice, HttpMethod.GET, "/users/dossier", null, byte[].class);
        revisions = call(alice, HttpMethod.GET, history, null, List.class).getBody();
        assertThat(revisions).extracting(revision -> revision.get("kind")).containsExactly("EXPORT", "EDIT", "EXPORT");
        assertThat((Map<String, Object>) revisions.getFirst().get("details")).containsEntry("headline", "Architecte Kafka");
    }

    /** Uploads a PDF to the opportunity as the account's, the dossier of {@code cvProfileId} when given. */
    private ResponseEntity<Map> attach(Account account, long project, Long cvProfileId) {
        org.springframework.util.MultiValueMap<String, Object> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("file", new org.springframework.core.io.ByteArrayResource("%PDF-1.7\n1 0 obj\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII)) {
            @Override
            public String getFilename() {
                return "cv-backend.pdf";
            }
        });
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setBearerAuth(account.token());
        headers.setContentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA);
        return exchange("/projects/" + project + "/attachments" + (cvProfileId == null ? "" : "?cvProfileId=" + cvProfileId), HttpMethod.POST,
            new org.springframework.http.HttpEntity<>(form, headers), Map.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void countsTheApplicationsAProfilesDossierWentWith() {
        long backend = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Kafka"), Map.class));
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 700, "status", "WON",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId(), "startDate", "2026-12-01", "durationInMonths", 6), Map.class));
        assertThat(attach(alice, project, backend).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        List<Map<String, Object>> results = call(alice, HttpMethod.GET, "/users/cv-profiles/results?months=6", null, List.class).getBody();
        assertThat(results).singleElement().satisfies(result -> assertThat(result).containsEntry("profileId", (int) backend)
            .containsEntry("sent", 0).containsEntry("applications", 1).containsEntry("won", 1).containsEntry("wonRate", 700));
        // Kept for what it was sent with: archived, not deleted.
        assertThat(call(alice, HttpMethod.DELETE, "/users/cv-profiles/" + backend, null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Another workspace's profile is not kept on Bob's file.
        long bobsClient = idOf(call(bob, HttpMethod.POST, "/clients", Map.of("companyName", "Beta", "city", "Lyon", "isFinal", true,
            "freelanceId", bob.freelanceId()), Map.class));
        long bobs = idOf(call(bob, HttpMethod.POST, "/projects", Map.of("role", "Data", "dailyRate", 500, "status", "CONTACT",
            "clientId", bobsClient, "freelanceId", bob.freelanceId()), Map.class));
        assertThat(attach(bob, bobs, backend).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(jdbcTemplate.queryForObject("SELECT cv_profile_id FROM project_attachments WHERE project_id = ?", Long.class, bobs)).isNull();
    }

    @Test
    void givesTheFormCoPilotTheProfileClosestToThePostingWhenNoCvIsKept() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java", "Kafka", "Angular")), Map.class);
        long backend = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Architecte Kafka",
            "skills", List.of("Java", "Kafka")), Map.class));
        long front = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Front", "headline", "Lead Angular",
            "skills", List.of("Angular")), Map.class));

        ResponseEntity<byte[]> forAngular = call(alice, HttpMethod.GET, "/application-profile/cv?posting=" +
            java.net.URLEncoder.encode("Mission : développeur front, Angular et TypeScript, 3 jours de télétravail", java.nio.charset.StandardCharsets.UTF_8),
            null, byte[].class);
        assertThat(forAngular.getHeaders().getContentType()).hasToString("application/pdf");
        assertThat(text(forAngular.getBody())).contains("Lead Angular");
        // Without the posting, the default profile (the first); the download kept in its history.
        assertThat(text(call(alice, HttpMethod.GET, "/application-profile/cv", null, byte[].class).getBody())).contains("Architecte Kafka");
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/" + front + "/history", null, List.class).getBody()).hasSize(1);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/" + backend + "/history", null, List.class).getBody()).hasSize(1);

        // The extension's options offer the profiles, archived ones left out; the one picked there goes whatever the posting.
        assertThat(call(alice, HttpMethod.GET, "/application-profile/cv-profiles", null, List.class).getBody())
            .extracting(choice -> ((Map<?, ?>) choice).get("name")).containsExactly("Backend", "Front");
        assertThat(text(call(alice, HttpMethod.GET, "/application-profile/cv?profileId=" + front + "&posting=Kafka", null, byte[].class).getBody()))
            .contains("Lead Angular");
        // Another workspace's profile, or one deleted since, is not asked: the usual choice instead.
        long bobs = idOf(call(bob, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Bob", "headline", "Bob's data lead"), Map.class));
        assertThat(text(call(alice, HttpMethod.GET, "/application-profile/cv?profileId=" + bobs, null, byte[].class).getBody()))
            .contains("Architecte Kafka").doesNotContain("Bob's data lead");
        assertThat(call(bob, HttpMethod.GET, "/application-profile/cv-profiles", null, List.class).getBody()).hasSize(1);
    }

    @Test
    void picksTheProfileClosestToAFeedOffer() {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java", "Kafka", "Angular")), Map.class);
        JobOffer offer = new JobOffer();
        offer.setSite(OfferSite.FREE_WORK);
        offer.setExternalId("cv-" + java.util.UUID.randomUUID());
        offer.setUrl("https://www.free-work.com/fr/tech-it/job-mission/angular/" + java.util.UUID.randomUUID());
        offer.setTitle("Lead Angular");
        offer.setSkills(List.of("Angular"));
        offer.setSearchText("lead angular");
        java.time.Instant now = java.time.Instant.now();
        offer.setPublishedAt(now);
        offer.setDatePrecision(OfferDatePrecision.EXACT);
        offer.setFirstSeenAt(now);
        offer.setLastSeenAt(now);
        long offerId = offers.save(offer).getId();
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/closest?offerId=" + offerId, null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NO_CONTENT);

        call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "skills", List.of("Java", "Kafka")), Map.class);
        call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Front", "skills", List.of("Angular")), Map.class);
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/closest?offerId=" + offerId, null, Map.class).getBody())
            .containsEntry("name", "Front");
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles/closest?offerId=0", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        offers.deleteById(offerId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void statesTheProfilesAvailabilityAndDailyRateUnderItsHeadline() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java")), Map.class);
        Map<String, Object> classic = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Backend", "headline", "Lead Java",
            "availability", " Dès le 5 janvier, 4 jours par semaine ", "dailyRate", 650), Map.class).getBody();
        assertThat(classic).containsEntry("availability", "Dès le 5 janvier, 4 jours par semaine").containsEntry("dailyRate", 650);
        String path = "/users/cv-profiles/" + classic.get("id") + "/dossier";
        assertThat(text(call(alice, HttpMethod.GET, path, null, byte[].class).getBody()))
            .contains("Lead Java", "Dès le 5 janvier, 4 jours par semaine · TJM : 650 € HT");
        // Anonymized too, and in the Word copy and the modern layout.
        assertThat(text(call(alice, HttpMethod.GET, path + "?layout=ANONYMOUS", null, byte[].class).getBody())).contains("TJM : 650 € HT");
        assertThat(new String(dev.swirlit.indezy.pdf.BillingDocxTest.parts(call(alice, HttpMethod.GET, path + "?format=DOCX", null, byte[].class)
            .getBody()).get("word/document.xml"), java.nio.charset.StandardCharsets.UTF_8)).contains("TJM : 650 € HT");
        Map<String, Object> modern = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "International", "language", "EN",
            "style", "MODERN", "dailyRate", 700), Map.class).getBody();
        assertThat(text(call(alice, HttpMethod.GET, "/users/cv-profiles/" + modern.get("id") + "/dossier", null, byte[].class).getBody()))
            .contains("Daily rate: €700 excl. VAT");
        // A copy states them as well; a profile stating neither shows no such line.
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles/" + classic.get("id") + "/duplicate", null, Map.class).getBody())
            .containsEntry("availability", "Dès le 5 janvier, 4 jours par semaine").containsEntry("dailyRate", 650);
        Map<String, Object> plain = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Sobre"), Map.class).getBody();
        assertThat(text(call(alice, HttpMethod.GET, "/users/cv-profiles/" + plain.get("id") + "/dossier", null, byte[].class).getBody()))
            .doesNotContain("TJM");
        // A rate of nothing or past 10,000 €, or a line past 120 characters, is refused.
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Zéro", "dailyRate", 0), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Cher", "dailyRate", 10_001), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Long", "availability", "x".repeat(121)), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void keepsAProfilesLayoutAndAccentAndPreviewsItUnsaved() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail, "skills",
            List.of("Java")), Map.class);
        Map<String, Object> profile = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Court", "style", "COMPACT",
            "accent", "#1a73e8"), Map.class).getBody();
        assertThat(profile).containsEntry("style", "COMPACT").containsEntry("accent", "#1A73E8");
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Faux", "accent", "bleu"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(text(call(alice, HttpMethod.GET, "/users/cv-profiles/" + profile.get("id") + "/dossier", null, byte[].class).getBody()))
            .contains("Alice Martin");

        ResponseEntity<byte[]> preview = call(alice, HttpMethod.POST, "/users/cv-profiles/preview?layout=ANONYMOUS", Map.of("name", "Essai",
            "headline", "Lead Java", "style", "CLASSIC"), byte[].class);
        assertThat(preview.getHeaders().getContentType().toString()).isEqualTo("image/png");
        assertThat(preview.getBody()).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        // A page past the last shows the last; the count says how many there are; none before the first.
        assertThat(preview.getHeaders().getFirst("X-Preview-Pages")).isEqualTo("1");
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles/preview?page=3", Map.of("name", "Essai"), byte[].class).getHeaders()
            .getFirst("X-Preview-Pages")).isEqualTo("1");
        assertThat(call(alice, HttpMethod.POST, "/users/cv-profiles/preview?page=0", Map.of("name", "Essai"), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        // Nothing was saved.
        assertThat(call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody()).hasSize(1);
    }

    private static long images(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            org.apache.pdfbox.pdmodel.PDResources resources = document.getPage(0).getResources();
            long count = 0;
            for (org.apache.pdfbox.cos.COSName name : resources.getXObjectNames()) {
                count += resources.isImageXObject(name) ? 1 : 0;
            }
            return count;
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void showsThePhotoOnTheNamedDossierOfAProfileThatAsksForItNeverOnTheAnonymizedOne() throws IOException {
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(120, 120, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", png);
        org.springframework.util.MultiValueMap<String, Object> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("file", new org.springframework.core.io.ByteArrayResource(png.toByteArray()) {
            @Override
            public String getFilename() {
                return "photo.png";
            }
        });
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setBearerAuth(alice.token());
        headers.setContentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA);
        assertThat(exchange("/users/avatar", HttpMethod.POST, new org.springframework.http.HttpEntity<>(form, headers), String.class)
            .getStatusCode().is2xxSuccessful()).isTrue();

        Map<String, Object> shown = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Avec photo", "style", "MODERN", "photo", true),
            Map.class).getBody();
        Map<String, Object> hidden = call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Sans photo"), Map.class).getBody();
        assertThat(shown).containsEntry("photo", true);
        assertThat(hidden).containsEntry("photo", false);
        String path = "/users/cv-profiles/" + shown.get("id") + "/dossier";
        assertThat(images(call(alice, HttpMethod.GET, path, null, byte[].class).getBody())).isEqualTo(1);
        assertThat(images(call(alice, HttpMethod.GET, path + "?layout=ANONYMOUS", null, byte[].class).getBody())).isZero();
        assertThat(images(call(alice, HttpMethod.GET, "/users/cv-profiles/" + hidden.get("id") + "/dossier", null, byte[].class).getBody())).isZero();
        // Its duplicate shows it too.
        Map<String, Object> copy = call(alice, HttpMethod.POST, "/users/cv-profiles/" + shown.get("id") + "/duplicate", null, Map.class).getBody();
        assertThat(copy).containsEntry("photo", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void reordersCvProfilesAndRespectsShowSummary() throws IOException {
        call(alice, HttpMethod.PUT, "/users/profile", Map.of("firstName", "Alice", "lastName", "Martin", "email", aliceEmail,
            "bio", "Bio principale visible par défaut."), Map.class);
        long first = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Alpha", "showSummary", false), Map.class));
        long second = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Beta"), Map.class));

        String drawn = text(call(alice, HttpMethod.GET, "/users/cv-profiles/" + first + "/dossier", null, byte[].class).getBody());
        assertThat(drawn).doesNotContain("Bio principale visible par défaut.");

        List<Map<String, Object>> reordered = call(alice, HttpMethod.PUT, "/users/cv-profiles/order",
            Map.of("ids", List.of(second, first)), List.class).getBody();
        assertThat(reordered).extracting(p -> p.get("name")).containsExactly("Beta", "Alpha");
        List<Map<String, Object>> listed = call(alice, HttpMethod.GET, "/users/cv-profiles", null, List.class).getBody();
        assertThat(listed).extracting(p -> p.get("name")).containsExactly("Beta", "Alpha");
    }
}
