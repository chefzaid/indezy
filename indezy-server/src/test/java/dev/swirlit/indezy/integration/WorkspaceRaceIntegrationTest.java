package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.InvoiceCounterRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import dev.swirlit.indezy.repository.QuoteCounterRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

/**
 * A mission's co-optation, a link between two contacts or a month's first activity report saved twice at the same moment (a double click): the second
 * save, tried once more, lands on the row the first created, kept once. The year's first invoice or quote numbered at the
 * same moment as another: tried once more, it takes the next number.
 */
@MockitoSpyBean(types = {ProjectReferralRepository.class, ContactRelationRepository.class, dev.swirlit.indezy.repository.BookingPageRepository.class,
    InvoiceCounterRepository.class, QuoteCounterRepository.class, ActivityReportRepository.class})
class WorkspaceRaceIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private ProjectReferralRepository referrals;

    @Autowired
    private ContactRelationRepository relations;

    @Test
    @SuppressWarnings("unchecked")
    void savesACooptationOnce() {
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 600, "status", "WON",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId(), "startDate", "2026-09-01", "durationInMonths", 6), Map.class));
        Map<String, Object> referral = Map.of("referrer", "@leo_m", "direction", "I_PAY", "status", "PROMISED");
        call(alice, HttpMethod.PUT, "/projects/" + project + "/referral", referral, Map.class);
        racedOnce(referrals).findByProjectId(any());

        ResponseEntity<Map> again = call(alice, HttpMethod.PUT, "/projects/" + project + "/referral",
            Map.of("referrer", "@leo_m", "direction", "I_PAY", "status", "DUE"), Map.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Map<String, Object>) again.getBody().get("referral")).containsEntry("status", "DUE");
        assertThat(referrals.findAll()).filteredOn(found -> found.getProjectId().equals(project)).hasSize(1);
    }

    @Test
    void linksTwoContactsOnce() {
        long lea = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Martin", "clientId", aliceClientId),
            Map.class));
        long paul = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Paul", "lastName", "Durand", "clientId", aliceClientId),
            Map.class));
        call(alice, HttpMethod.PUT, "/contacts/" + lea + "/relations", Map.of("otherId", paul), Map.class);
        racedOnce(relations).findByFirstIdAndSecondId(any(), any());

        ResponseEntity<Map> again = call(alice, HttpMethod.PUT, "/contacts/" + lea + "/relations", Map.of("otherId", paul, "note", "Binôme"),
            Map.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody()).containsEntry("note", "Binôme");
        assertThat(relations.findAll()).filteredOn(found -> found.getFirst().getId().equals(Math.min(lea, paul))).hasSize(1);
    }

    /** The same opportunity edited in two tabs: the second save, from the version both read, is refused, not saved over the first. */
    @Test
    @SuppressWarnings("unchecked")
    void refusesAnOpportunitySavedFromAVersionChangedMeanwhile() {
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 600, "status", "CONTACT",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class));
        Map<String, Object> read = call(alice, HttpMethod.GET, "/projects/" + project, null, Map.class).getBody();
        Number version = (Number) read.get("version");
        assertThat(version).isNotNull();

        Map<String, Object> first = new java.util.HashMap<>(read);
        first.put("role", "Lead Kafka (first tab)");
        ResponseEntity<Map> saved = call(alice, HttpMethod.PUT, "/projects/" + project, first, Map.class);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) saved.getBody().get("version")).longValue()).isGreaterThan(version.longValue());

        Map<String, Object> second = new java.util.HashMap<>(read);
        second.put("dailyRate", 700);
        ResponseEntity<Map> refused = call(alice, HttpMethod.PUT, "/projects/" + project, second, Map.class);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.GET, "/projects/" + project, null, Map.class).getBody())
            .containsEntry("role", "Lead Kafka (first tab)").containsEntry("dailyRate", 600);

        // Saved from the version answered, the next change goes through.
        Map<String, Object> next = new java.util.HashMap<>(saved.getBody());
        next.put("dailyRate", 700);
        assertThat(call(alice, HttpMethod.PUT, "/projects/" + project, next, Map.class).getBody()).containsEntry("dailyRate", 700);
    }

    /** A client, a contact or a source saved in two tabs: the second save, from the version both read, is refused. */
    @Test
    @SuppressWarnings("unchecked")
    void refusesAClientContactOrSourceSavedFromAVersionChangedMeanwhile() {
        long contact = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Léa", "lastName", "Martin", "clientId", aliceClientId,
            "freelanceId", alice.freelanceId()), Map.class));
        long source = idOf(call(alice, HttpMethod.POST, "/sources", Map.of("name", "Malt " + java.util.UUID.randomUUID(), "type", "JOB_BOARD",
            "freelanceId", alice.freelanceId()), Map.class));
        for (String path : List.of("/clients/" + aliceClientId, "/contacts/" + contact, "/sources/" + source)) {
            Map<String, Object> read = call(alice, HttpMethod.GET, path, null, Map.class).getBody();
            assertThat(read.get("version")).as(path).isNotNull();
            Map<String, Object> first = new java.util.HashMap<>(read);
            first.put("notes", "First tab");
            ResponseEntity<Map> saved = call(alice, HttpMethod.PUT, path, first, Map.class);
            assertThat(saved.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);

            Map<String, Object> second = new java.util.HashMap<>(read);
            second.put("notes", "Second tab");
            assertThat(call(alice, HttpMethod.PUT, path, second, Map.class).getStatusCode()).as(path).isEqualTo(HttpStatus.CONFLICT);
            assertThat(call(alice, HttpMethod.GET, path, null, Map.class).getBody()).as(path).containsEntry("notes", "First tab");

            Map<String, Object> next = new java.util.HashMap<>(saved.getBody());
            next.put("notes", "Second tab, read again");
            assertThat(call(alice, HttpMethod.PUT, path, next, Map.class).getBody()).as(path).containsEntry("notes", "Second tab, read again");
        }
    }

    /** A draft invoice or quote saved in two tabs: the second save, from the version both read, is refused. */
    @Test
    @SuppressWarnings("unchecked")
    void refusesADraftInvoiceOrQuoteSavedFromAVersionChangedMeanwhile() {
        Map<String, Object> draft = Map.of("clientId", aliceClientId, "lines",
            List.of(Map.of("description", "Audit", "quantity", 2, "unitPrice", 600, "vatRate", 20)));
        for (String kind : List.of("/invoices", "/quotes")) {
            Map<String, Object> read = call(alice, HttpMethod.POST, kind, draft, Map.class).getBody();
            String path = kind + "/" + read.get("id");
            assertThat(read.get("version")).as(path).isNotNull();
            Map<String, Object> first = new java.util.HashMap<>(read);
            first.put("notes", "First tab");
            ResponseEntity<Map> saved = call(alice, HttpMethod.PUT, path, first, Map.class);
            assertThat(saved.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
            assertThat(saved.getBody().get("version")).as(path).isNotEqualTo(read.get("version"));

            Map<String, Object> second = new java.util.HashMap<>(read);
            second.put("notes", "Second tab");
            assertThat(call(alice, HttpMethod.PUT, path, second, Map.class).getStatusCode()).as(path).isEqualTo(HttpStatus.CONFLICT);

            Map<String, Object> next = new java.util.HashMap<>(saved.getBody());
            next.put("notes", "Second tab, read again");
            assertThat(call(alice, HttpMethod.PUT, path, next, Map.class).getBody()).as(path).containsEntry("notes", "Second tab, read again");
        }
    }

    /** A step saved from its dialog over a status changed meanwhile (another tab) is refused; the status change answers the new version. */
    @Test
    @SuppressWarnings("unchecked")
    void refusesAnInterviewStepSavedFromAVersionChangedMeanwhile() {
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 600, "status", "INTERVIEW",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class));
        Map<String, Object> read = call(alice, HttpMethod.POST, "/interview-steps", Map.of("title", "Entretien RH", "status", "PLANNED",
            "projectId", project), Map.class).getBody();
        String path = "/interview-steps/" + read.get("id");
        assertThat(read.get("version")).isNotNull();

        ResponseEntity<Map> validated = call(alice, HttpMethod.PATCH, path + "/status?status=VALIDATED", null, Map.class);
        assertThat(validated.getBody().get("version")).isNotEqualTo(read.get("version"));

        Map<String, Object> stale = new java.util.HashMap<>(read);
        stale.put("notes", "From the other tab");
        assertThat(call(alice, HttpMethod.PUT, path, stale, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        Map<String, Object> fresh = new java.util.HashMap<>(validated.getBody());
        fresh.put("notes", "Read again");
        assertThat(call(alice, HttpMethod.PUT, path, fresh, Map.class).getBody()).containsEntry("notes", "Read again")
            .containsEntry("status", "VALIDATED");
    }

    /** A season saved in two tabs: the second save, from the version both read, is refused. */
    @Test
    @SuppressWarnings("unchecked")
    void refusesASeasonSavedFromAVersionChangedMeanwhile() {
        Map<String, Object> read = call(alice, HttpMethod.POST, "/seasons", Map.of("name", "Printemps 2001", "startDate", "2001-03-01",
            "endDate", "2001-06-30", "freelanceId", alice.freelanceId()), Map.class).getBody();
        String path = "/seasons/" + read.get("id");
        assertThat(read.get("version")).isNotNull();
        Map<String, Object> first = new java.util.HashMap<>(read);
        first.put("objective", "First tab");
        ResponseEntity<Map> saved = call(alice, HttpMethod.PUT, path, first, Map.class);
        assertThat(saved.getBody().get("version")).isNotEqualTo(read.get("version"));

        Map<String, Object> second = new java.util.HashMap<>(read);
        second.put("objective", "Second tab");
        assertThat(call(alice, HttpMethod.PUT, path, second, Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        Map<String, Object> next = new java.util.HashMap<>(saved.getBody());
        next.put("objective", "Second tab, read again");
        assertThat(call(alice, HttpMethod.PUT, path, next, Map.class).getBody()).containsEntry("objective", "Second tab, read again");
    }

    @Autowired
    private ActivityReportRepository reports;

    @Test
    void savesTheMonthsFirstActivityReportOnce() {
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Lead Kafka", "dailyRate", 600, "status", "WON",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId(), "startDate", "2026-09-01", "durationInMonths", 6), Map.class));
        String month = "/projects/" + project + "/activity-reports/2026/11";
        call(alice, HttpMethod.PUT, month, Map.of("days", List.of(Map.of("date", "2026-11-02", "type", "ONSITE", "halfDay", false))), Map.class);
        racedOnce(reports).findByProjectIdAndReportYearAndReportMonth(any(), anyInt(), anyInt());

        ResponseEntity<Map> again = call(alice, HttpMethod.PUT, month, Map.of("days", List.of(
            Map.of("date", "2026-11-02", "type", "ONSITE", "halfDay", false), Map.of("date", "2026-11-03", "type", "REMOTE", "halfDay", false))),
            Map.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody()).containsEntry("workedDays", 2.0);
        assertThat(reports.findAll()).filteredOn(report -> report.getProject().getId().equals(project)).hasSize(1);
    }

    @Autowired
    private dev.swirlit.indezy.repository.BookingPageRepository pages;

    @Test
    void setsUpTheBookingPageOnce() {
        Map<String, Object> settings = Map.of("enabled", true, "title", "Appel", "durationMinutes", 30, "bufferMinutes", 0, "minNoticeHours", 0,
            "maxDaysAhead", 14, "windows", List.of(Map.of("dayOfWeek", "MONDAY", "start", "09:00", "end", "12:00")));
        Object slug = call(alice, HttpMethod.PUT, "/users/booking-page", settings, Map.class).getBody().get("slug");
        racedOnce(pages).findByFreelanceId(alice.freelanceId());

        ResponseEntity<Map> again = call(alice, HttpMethod.PUT, "/users/booking-page", settings, Map.class);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody()).containsEntry("slug", slug);
        assertThat(pages.findAll()).filteredOn(page -> page.getFreelanceId().equals(alice.freelanceId())).hasSize(1);
    }

    @Autowired
    private InvoiceCounterRepository invoiceCounters;

    @Autowired
    private QuoteCounterRepository quoteCounters;

    /** Alice's billing identity complete and her client's address there, so her invoices and quotes can go out. */
    private void readyToBill() {
        call(alice, HttpMethod.PUT, "/users/billing", Map.of("legalName", "Alice Martin", "legalForm", "EI", "siret", "55210055400012",
            "vatExempt", true, "address", "Paris", "iban", "FR7630006000011234567890189"), Map.class);
        Map<String, Object> client = call(alice, HttpMethod.GET, "/clients/" + aliceClientId, null, Map.class).getBody();
        client.put("address", "1 place de la Bourse");
        call(alice, HttpMethod.PUT, "/clients/" + aliceClientId, client, Map.class);
    }

    private static final Map<String, Object> LINE = Map.of("description", "Audit", "quantity", 1, "unitPrice", 1200, "vatRate", 0);

    @Test
    void issuesAnInvoiceAtTheNextNumberWhenTheYearsCounterWasCreatedAtTheSameMoment() {
        readyToBill();
        long first = idOf(call(alice, HttpMethod.POST, "/invoices", Map.of("clientId", aliceClientId, "lines", List.of(LINE)), Map.class));
        long second = idOf(call(alice, HttpMethod.POST, "/invoices", Map.of("clientId", aliceClientId, "lines", List.of(LINE)), Map.class));
        String number = (String) call(alice, HttpMethod.POST, "/invoices/" + first + "/issue", null, Map.class).getBody().get("number");
        racedOnce(invoiceCounters).findByFreelanceIdAndYear(any(), anyInt());

        ResponseEntity<Map> issued = call(alice, HttpMethod.POST, "/invoices/" + second + "/issue", null, Map.class);

        assertThat(issued.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(number).endsWith("-0001");
        assertThat(issued.getBody()).containsEntry("status", "ISSUED").containsEntry("number", number.replace("-0001", "-0002"));
    }

    @Test
    void sendsAQuoteAtTheNextNumberWhenTheYearsCounterWasCreatedAtTheSameMoment() {
        readyToBill();
        long first = idOf(call(alice, HttpMethod.POST, "/quotes", Map.of("clientId", aliceClientId, "lines", List.of(LINE)), Map.class));
        long second = idOf(call(alice, HttpMethod.POST, "/quotes", Map.of("clientId", aliceClientId, "lines", List.of(LINE)), Map.class));
        String number = (String) call(alice, HttpMethod.POST, "/quotes/" + first + "/send", null, Map.class).getBody().get("number");
        racedOnce(quoteCounters).findByFreelanceIdAndYear(any(), anyInt());

        ResponseEntity<Map> sent = call(alice, HttpMethod.POST, "/quotes/" + second + "/send", null, Map.class);

        assertThat(sent.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(number).endsWith("-0001");
        assertThat(sent.getBody()).containsEntry("status", "SENT").containsEntry("number", number.replace("-0001", "-0002"));
    }
}
