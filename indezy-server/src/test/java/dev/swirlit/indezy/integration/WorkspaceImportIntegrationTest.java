package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** An account export brought into another workspace: previewed, imported, imported again, and refused when broken. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "indezy.security.permit-all=false")
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class WorkspaceImportIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @SuppressWarnings("unchecked")
    void previewsThenImportsAnExportOnceAndKeepsWhatIsAlreadyThere() throws Exception {
        Account alice = register("alice");
        Account bob = register("bob");
        long acme = id(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Acme", "city", "Paris", "isFinal", true,
            "freelanceId", alice.freelanceId()), Map.class));
        long alten = id(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Alten", "city", "Lyon", "isFinal", false,
            "freelanceId", alice.freelanceId()), Map.class));
        call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Martin", "email", "lea@acme.example",
            "clientId", acme, "freelanceId", alice.freelanceId()), Map.class);
        call(alice, HttpMethod.POST, "/seasons", Map.of("name", "Autumn 2026", "startDate", "2026-09-01"), Map.class);
        long project = id(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java lead", "dailyRate", 650, "clientId", acme,
            "middlemanId", alten, "startDate", "2026-11-02", "status", "INTERVIEW"), Map.class));
        call(alice, HttpMethod.POST, "/interview-steps", Map.of("title", "Client interview", "status", "PLANNED",
            "date", "2026-10-30T10:00:00", "projectId", project, "checklist", List.of(Map.of("label", "References ready", "done", false))),
            Map.class);
        call(alice, HttpMethod.POST, "/projects/" + project + "/notes", Map.of("content", "Called Léa about the rate"), Map.class);
        call(alice, HttpMethod.PUT, "/projects/" + project + "/contract-checks", Map.of("checks", List.of(
            Map.of("point", "NOTICE_PERIOD", "checked", true, "note", "15 jours"))), Map.class);
        byte[] export = call(alice, HttpMethod.GET, "/users/export", null, byte[].class).getBody();

        Map<String, Object> preview = upload(bob, "/users/import/preview", export, Map.class).getBody();
        assertThat(preview).containsEntry("applied", false);
        assertThat(section(preview, "CLIENTS")).containsEntry("added", 2).containsEntry("duplicates", 0);
        assertThat(section(preview, "CONTACTS")).containsEntry("added", 1);
        assertThat(section(preview, "SEASONS")).containsEntry("added", 1);
        assertThat(section(preview, "PROJECTS")).containsEntry("added", 1);
        assertThat(section(preview, "PROJECT_NOTES")).containsEntry("added", 1);
        // Both workspaces start with the same job board sources: they are already there.
        assertThat(section(preview, "SOURCES")).containsEntry("added", 0);
        assertThat((List<?>) call(bob, HttpMethod.GET, "/clients/by-freelance/" + bob.freelanceId(), null, List.class).getBody()).isEmpty();

        Map<String, Object> imported = upload(bob, "/users/import", export, Map.class).getBody();
        assertThat(imported).containsEntry("applied", true);
        assertThat(section(imported, "PROJECTS")).containsEntry("added", 1);
        List<Map<String, Object>> bobProjects = call(bob, HttpMethod.GET, "/projects/by-freelance/" + bob.freelanceId(), null,
            List.class).getBody();
        assertThat(bobProjects).singleElement().satisfies(copy -> assertThat(copy).containsEntry("role", "Java lead")
            .containsEntry("clientName", "Acme").containsEntry("middlemanName", "Alten").containsEntry("status", "INTERVIEW")
            .containsEntry("seasonName", "Autumn 2026")
            .containsEntry("contractChecks", List.of(Map.of("point", "NOTICE_PERIOD", "checked", true, "note", "15 jours"))));
        long copy = ((Number) bobProjects.get(0).get("id")).longValue();
        assertThat(copy).isNotEqualTo(project);
        List<Map<String, Object>> steps = call(bob, HttpMethod.GET, "/interview-steps/by-project/" + copy + "/ordered", null, List.class).getBody();
        assertThat(steps).singleElement().satisfies(step -> assertThat(step).containsEntry("title", "Client interview")
            .extracting("checklist").asList().hasSize(1));
        assertThat(call(bob, HttpMethod.GET, "/projects/" + copy + "/notes", null, List.class).getBody()).singleElement()
            .satisfies(note -> assertThat((Map<String, Object>) note).containsEntry("content", "Called Léa about the rate"));
        assertThat(call(bob, HttpMethod.GET, "/contacts/by-freelance/" + bob.freelanceId(), null, List.class).getBody())
            .singleElement().satisfies(contact -> assertThat((Map<String, Object>) contact).containsEntry("clientName", "Acme"));

        // A second import finds everything there.
        Map<String, Object> again = upload(bob, "/users/import", export, Map.class).getBody();
        for (String kind : List.of("SOURCES", "CLIENTS", "CONTACTS", "SEASONS", "PROJECTS", "PROJECT_NOTES")) {
            assertThat(section(again, kind)).as(kind).containsEntry("added", 0).containsEntry("invalid", 0);
        }
        assertThat(section(again, "PROJECT_NOTES")).containsEntry("duplicates", 1);
        assertThat((List<?>) call(bob, HttpMethod.GET, "/projects/by-freelance/" + bob.freelanceId(), null, List.class).getBody())
            .hasSize(1);
        assertThat((List<?>) call(alice, HttpMethod.GET, "/projects/by-freelance/" + alice.freelanceId(), null, List.class)
            .getBody()).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void leavesOutBrokenRecordsAndRefusesAFileThatIsNoExport() throws Exception {
        Account carol = register("carol");
        Map<String, Object> file = Map.of(
            "clients", List.of(Map.of("id", 1, "companyName", "Globex", "city", "Paris", "isFinal", true)),
            "contacts", List.of(Map.of("id", 2, "firstName", "Ana", "lastName", "Lopez", "clientId", 99)),
            "seasons", List.of(Map.of("id", 3, "name", "Backwards", "startDate", "2026-10-01", "endDate", "2026-09-01")),
            "projects", new ArrayList<>(List.of(Map.of("id", 4, "role", " ", "dailyRate", 500, "clientId", 1),
                // A section can be null, as a file edited by hand may say.
                with(Map.of("id", 5, "role", "Go dev", "dailyRate", 600, "clientId", 1), "steps", null),
                Map.of("id", 6, "role", "Ops", "dailyRate", 550, "clientId", 1, "steps", List.of(Map.of("title", " "))),
                Map.of("id", 7, "role", "SRE", "dailyRate", 600, "clientId", 1, "contractChecks", List.of(
                    Map.of("point", "NOTICE_PERIOD", "checked", true), Map.of("point", "NOTICE_PERIOD", "checked", false))),
                Map.of("id", 8, "role", "QA", "dailyRate", 500, "clientId", 1, "contractChecks", List.of(
                    Map.of("point", "PAYMENT_TERMS", "checked", true, "note", "x".repeat(501)))))),
            "projectNotes", List.of(Map.of("projectId", 4, "content", "Lost with its opportunity")));

        Map<String, Object> report = upload(carol, "/users/import", json.writeValueAsBytes(file), Map.class).getBody();
        assertThat(section(report, "CLIENTS")).containsEntry("added", 1);
        assertThat((List<Map<String, Object>>) section(report, "PROJECTS").get("items")).first()
            .satisfies(item -> assertThat(item).containsEntry("label", "—").containsKey("reason"));
        assertThat(section(report, "CONTACTS")).containsEntry("invalid", 1);
        assertThat(section(report, "SEASONS")).containsEntry("invalid", 1);
        assertThat(section(report, "PROJECTS")).containsEntry("added", 1).containsEntry("invalid", 4);
        List<Map<String, Object>> projects = (List<Map<String, Object>>) section(report, "PROJECTS").get("items");
        assertThat(projects).extracting(item -> item.get("status")).containsExactly("INVALID", "NEW", "INVALID", "INVALID", "INVALID");
        assertThat(projects.get(3)).containsEntry("reason", "Its contract checklist: each point at most once");
        assertThat((String) projects.get(4).get("reason")).startsWith("Its contract checklist: ");
        assertThat(section(report, "PROJECT_NOTES")).containsEntry("invalid", 1);

        assertThat(upload(carol, "/users/import/preview", "not json".getBytes(StandardCharsets.UTF_8), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(upload(carol, "/users/import", "{\"profile\": {}}".getBytes(StandardCharsets.UTF_8), String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(restClient.post().uri("/users/import/preview").exchange().returnResult(String.class).getStatus())
            .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void roundTripsExtendedSectionsIdempotentlyAcrossWorkspaces() {
        Account alice = register("ext-alice");
        Account bob = register("ext-bob");
        long acme = id(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Extended Corp", "city", "Paris", "isFinal", true,
            "freelanceId", alice.freelanceId()), Map.class));
        long project = id(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Forfait Lead", "pricingKind", "FORFAIT",
            "fixedBudget", 25000, "dailyRate", 700, "status", "WON", "startDate", "2026-10-01", "durationInMonths", 4,
            "clientId", acme), Map.class));
        call(alice, HttpMethod.POST, "/email-templates", Map.of("name", "Relance courte", "subject", "Bonjour", "body", "Disponible"), Map.class);
        call(alice, HttpMethod.POST, "/users/experiences", Map.of("employer", "TechCorp", "title", "Staff Eng",
            "startsOn", "2023-01-01", "shownPublicly", false), Map.class);
        call(alice, HttpMethod.POST, "/users/educations", Map.of("school", "INSA Lyon", "degree", "Ingénieur",
            "startYear", 2015, "endYear", 2020, "shownPublicly", false), Map.class);
        call(alice, HttpMethod.POST, "/trainings", Map.of("title", "CKA", "provider", "CNCF", "certification", "CKA"), Map.class);
        call(alice, HttpMethod.POST, "/expenses/recurring", Map.of("label", "GitHub Pro", "category", "SOFTWARE",
            "amountTtc", 20, "vatRate", 20, "frequency", "MONTHLY", "dayOfMonth", 5, "active", true), Map.class);
        call(alice, HttpMethod.POST, "/calendar/unavailability", Map.of("kind", "VACATION", "label", "Congés",
            "startDate", "2026-08-01", "endDate", "2026-08-15", "blockBooking", true), Map.class);
        call(alice, HttpMethod.POST, "/projects/" + project + "/milestones", Map.of("title", "Cadrage", "percentage", 30,
            "amountHt", 7500, "status", "PLANNED"), Map.class);
        call(alice, HttpMethod.POST, "/projects/" + project + "/time-entries", Map.of("workedOn", "2026-10-10", "days", 1.0,
            "note", "Architecture"), Map.class);
        call(alice, HttpMethod.POST, "/projects/" + project + "/mission-log", Map.of("weekStart", "2026-10-05",
            "summary", "Livraison API v1", "impactTags", List.of("DELIVERY"), "includeInCra", true), Map.class);
        call(alice, HttpMethod.PUT, "/projects/" + project + "/transition-plan", Map.of("stepRenewalDone", true), Map.class);

        byte[] export = call(alice, HttpMethod.GET, "/users/export", null, byte[].class).getBody();
        Map<String, Object> preview = upload(bob, "/users/import/preview", export, Map.class).getBody();
        assertThat(preview).containsEntry("applied", false);
        assertThat(section(preview, "EMAIL_TEMPLATES")).containsEntry("added", 1);
        assertThat(section(preview, "EXPERIENCES")).containsEntry("added", 1);
        assertThat(section(preview, "EDUCATIONS")).containsEntry("added", 1);
        assertThat(section(preview, "TRAININGS")).containsEntry("added", 1);
        assertThat(section(preview, "RECURRING_EXPENSES")).containsEntry("added", 1);
        assertThat(section(preview, "UNAVAILABILITY_PERIODS")).containsEntry("added", 1);
        assertThat(section(preview, "PROJECT_MILESTONES")).containsEntry("added", 1);
        assertThat(section(preview, "PROJECT_TIME_ENTRIES")).containsEntry("added", 1);
        assertThat(section(preview, "MISSION_LOG_ENTRIES")).containsEntry("added", 1);
        assertThat(section(preview, "MISSION_TRANSITION_PLANS")).containsEntry("added", 1);

        Map<String, Object> imported = upload(bob, "/users/import", export, Map.class).getBody();
        assertThat(imported).containsEntry("applied", true);
        assertThat(section(imported, "PROJECT_MILESTONES")).containsEntry("added", 1);
        assertThat(section(imported, "MISSION_LOG_ENTRIES")).containsEntry("added", 1);
        assertThat(section(imported, "MISSION_TRANSITION_PLANS")).containsEntry("added", 1);

        // Re-importing the exact same export adds nothing across all extended sections
        Map<String, Object> again = upload(bob, "/users/import", export, Map.class).getBody();
        for (String kind : List.of("EMAIL_TEMPLATES", "EXPERIENCES", "EDUCATIONS", "TRAININGS",
            "RECURRING_EXPENSES", "UNAVAILABILITY_PERIODS", "PROJECT_MILESTONES", "PROJECT_TIME_ENTRIES",
            "MISSION_LOG_ENTRIES", "MISSION_TRANSITION_PLANS")) {
            assertThat(section(again, kind)).as(kind).containsEntry("added", 0).containsEntry("invalid", 0);
        }
    }

    /**
     * A file exported before the display settings went, pretty-printed as exports are, still imports: what it holds and
     * the import does not read is skipped.
     */
    @Test
    void importsAnExportThatStillHoldsTheRemovedDisplaySettings() {
        Account dave = register("dave");
        String export = """
            {
              "profile" : {
                "id" : 1,
                "firstName" : "Dave",
                "lastName" : "Test",
                "timezone" : "Europe/Paris",
                "currency" : "EUR",
                "preferences" : {
                  "theme" : "light",
                  "language" : "fr",
                  "dateFormat" : "DD/MM/YYYY",
                  "timeFormat" : "24h",
                  "currency" : "EUR",
                  "timezone" : "Europe/Paris",
                  "defaultView" : "dashboard",
                  "itemsPerPage" : 25,
                  "autoSave" : true
                }
              },
              "clients" : [ {
                "id" : 1,
                "companyName" : "Initech",
                "city" : "Paris",
                "isFinal" : true,
                "currency" : "EUR",
                "createdAt" : "2026-01-05T09:30:00.123456"
              } ],
              "seasons" : [ {
                "id" : 2,
                "name" : "Spring 2026",
                "startDate" : "2026-03-01",
                "targetDailyRate" : 600,
                "createdAt" : "2026-02-20T18:00:00"
              } ],
              "sessions" : [ ]
            }
            """;

        Map<String, Object> report = upload(dave, "/users/import", export.getBytes(StandardCharsets.UTF_8), Map.class).getBody();
        assertThat(report).containsEntry("applied", true);
        assertThat(section(report, "CLIENTS")).containsEntry("added", 1).containsEntry("invalid", 0);
        assertThat(section(report, "SEASONS")).containsEntry("added", 1).containsEntry("invalid", 0);
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
        Map<String, Object> copy = new java.util.HashMap<>(base);
        copy.put(key, value);
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> section(Map<String, Object> report, String kind) {
        return ((List<Map<String, Object>>) report.get("sections")).stream().filter(section -> kind.equals(section.get("kind")))
            .findFirst().orElseThrow();
    }

    private record Account(String token, Long freelanceId) {
    }

    private Account register(String name) {
        RegisterRequest request = new RegisterRequest();
        request.setFirstName(name);
        request.setLastName("Test");
        request.setEmail(name + "." + UUID.randomUUID() + "@example.com");
        request.setPassword("Password123!");
        EntityExchangeResult<Map> response = restClient.post().uri("/auth/register").body(request).exchange().returnResult(Map.class);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK);
        Map<?, ?> user = (Map<?, ?>) response.getResponseBody().get("user");
        return new Account((String) response.getResponseBody().get("token"), ((Number) user.get("id")).longValue());
    }

    private <T> ResponseEntity<T> upload(Account account, String path, byte[] content, Class<T> type) {
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return "user-data.json";
            }
        });
        EntityExchangeResult<T> result = restClient.post().uri(path)
            .headers(headers -> {
                headers.setBearerAuth(account.token());
                headers.setContentType(MediaType.MULTIPART_FORM_DATA);
            })
            .body(form).exchange().returnResult(type);
        return ResponseEntity.status(result.getStatus()).headers(result.getResponseHeaders()).body(result.getResponseBody());
    }

    private <T> ResponseEntity<T> call(Account account, HttpMethod method, String path, Object body, Class<T> type) {
        RestTestClient.RequestBodySpec spec = restClient.method(method).uri(path)
            .headers(headers -> {
                headers.setBearerAuth(account.token());
                headers.setContentType(MediaType.APPLICATION_JSON);
            });
        if (body != null) {
            spec.body(body);
        }
        EntityExchangeResult<T> result = spec.exchange().returnResult(type);
        return ResponseEntity.status(result.getStatus()).headers(result.getResponseHeaders()).body(result.getResponseBody());
    }

    private static long id(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return ((Number) response.getBody().get("id")).longValue();
    }
}
