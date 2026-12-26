package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.RegisterRequest;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A freelancer's year in review, as figures and as a PDF, for their own workspace only. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "indezy.security.permit-all=false")
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class YearlyReviewIntegrationTest {

    private static final int YEAR = LocalDate.now(ZoneId.of("Europe/Paris")).getYear();

    @Autowired
    private RestTestClient restClient;

    @Test
    @SuppressWarnings("unchecked")
    void summarizesTheYearAndExportsItAsAPdfForItsOwnerOnly() throws IOException {
        Account alice = register("Alice");
        Account bob = register("Bob");
        long client = idOf(call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Acme", "city", "Paris", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class));
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java Lead", "status", "WON", "dailyRate", 600,
            "clientId", client, "techStack", "Java, Kafka", "startDate", LocalDate.of(YEAR, 1, 1).toString(),
            "durationInMonths", 12, "daysPerYear", 200), Map.class);
        call(alice, HttpMethod.POST, "/projects", Map.of("role", "Go Dev", "status", "LOST", "lostReason", "RATE_TOO_LOW",
            "dailyRate", 700, "clientId", client, "techStack", "Go, Kafka"), Map.class);

        EntityExchangeResult<Map> review = call(alice, HttpMethod.GET, review(alice) + "?year=" + YEAR, null, Map.class);
        assertThat(review.getStatus()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = review.getResponseBody();
        assertThat(body).containsEntry("year", YEAR).containsEntry("name", "Alice Test");
        List<Map<String, Object>> missions = (List<Map<String, Object>>) body.get("missions");
        assertThat(missions).singleElement().satisfies(mission -> assertThat(mission)
            .containsEntry("role", "Java Lead").containsEntry("clientName", "Acme")
            .containsEntry("days", 200.0).containsEntry("reported", false).containsEntry("revenue", 120_000));
        assertThat((Map<String, Object>) body.get("totals")).containsEntry("revenue", 120_000).containsEntry("averageDailyRate", 600);
        assertThat((Map<String, Object>) body.get("pipeline")).containsEntry("opened", 2).containsEntry("won", 1)
            .containsEntry("lost", 1).containsEntry("conversionRate", 50);
        assertThat((List<Map<String, Object>>) body.get("topSkills")).first()
            .satisfies(skill -> assertThat(skill).containsEntry("skill", "Kafka").containsEntry("count", 2));
        assertThat((Map<String, Object>) body.get("network")).containsEntry("clients", 1).containsEntry("esns", 0);

        EntityExchangeResult<byte[]> pdf = call(alice, HttpMethod.GET, review(alice) + "/pdf?year=" + YEAR + "&language=EN", null,
            byte[].class);
        assertThat(pdf.getResponseHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(pdf.getResponseHeaders().getContentDisposition().getFilename()).isEqualTo("indezy-year-in-review-" + YEAR + ".pdf");
        try (PDDocument document = Loader.loadPDF(pdf.getResponseBody())) {
            assertThat(new PDFTextStripper().getText(document).replaceAll("[ \\t]+", " "))
                .contains(YEAR + " in review", "Alice Test", "Java Lead", "Acme", "Kafka");
        }
        assertThat(call(alice, HttpMethod.GET, review(alice) + "/pdf?year=" + YEAR, null, byte[].class)
            .getResponseHeaders().getContentDisposition().getFilename()).isEqualTo("indezy-bilan-" + YEAR + ".pdf");

        assertThat(call(alice, HttpMethod.GET, review(alice) + "?year=1999", null, String.class).getStatus())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(bob, HttpMethod.GET, review(alice) + "?year=" + YEAR, null, String.class).getStatus())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(bob, HttpMethod.GET, review(alice) + "/pdf?year=" + YEAR, null, String.class).getStatus())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat((List<?>) call(bob, HttpMethod.GET, review(bob) + "?year=" + YEAR, null, Map.class).getResponseBody().get("missions"))
            .isEmpty();
    }

    private record Account(String token, Long freelanceId) {
    }

    private static String review(Account account) {
        return "/projects/review/" + account.freelanceId();
    }

    private Account register(String name) {
        RegisterRequest request = new RegisterRequest();
        request.setFirstName(name);
        request.setLastName("Test");
        request.setEmail(name.toLowerCase() + "." + UUID.randomUUID() + "@example.com");
        request.setPassword("Password123!");
        EntityExchangeResult<Map> response = restClient.post().uri("/auth/register").body(request).exchange().returnResult(Map.class);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK);
        Map<?, ?> user = (Map<?, ?>) response.getResponseBody().get("user");
        return new Account((String) response.getResponseBody().get("token"), ((Number) user.get("id")).longValue());
    }

    private <T> EntityExchangeResult<T> call(Account account, HttpMethod method, String path, Object body, Class<T> type) {
        RestTestClient.RequestBodySpec spec = restClient.method(method).uri(path)
            .headers(headers -> {
                headers.setBearerAuth(account.token());
                headers.setContentType(MediaType.APPLICATION_JSON);
            });
        if (body != null) {
            spec.body(body);
        }
        return spec.exchange().returnResult(type);
    }

    private static long idOf(EntityExchangeResult<Map> response) {
        assertThat(response.getStatus()).isEqualTo(HttpStatus.CREATED);
        return ((Number) response.getResponseBody().get("id")).longValue();
    }
}
