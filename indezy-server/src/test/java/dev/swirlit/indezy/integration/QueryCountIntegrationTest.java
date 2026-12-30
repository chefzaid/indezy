package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.service.CvProfileService;
import dev.swirlit.indezy.service.FeatureFlagService;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lists read their records' relations in batches rather than one record at a time: the queries a list costs stay about
 * the same however many records it holds.
 */
class QueryCountIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private FeatureFlagService featureFlags;

    private long statementsFor(Runnable request) {
        return QueryCounts.statementsFor(entityManagerFactory, jdbcTemplate, request);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsTheProjectsContactsAndClientsWithoutAQueryPerRecord() {
        for (int index = 0; index < 30; index++) {
            long client = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Client " + index, "city", "Lyon", "isFinal", true,
                "freelanceId", alice.freelanceId()), Map.class));
            call(alice, HttpMethod.POST, "/projects", Map.of("role", "Mission " + index, "dailyRate", 600, "status", "CONTACT", "clientId", client,
                "techStack", "Java"), Map.class);
            call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Contact", "lastName", "N" + index, "email", "c" + index + "@client.example",
                "clientId", client), Map.class);
        }
        long statements = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/projects/by-freelance/" + alice.freelanceId(), null,
            List.class).getBody()).hasSizeGreaterThanOrEqualTo(30));
        assertThat(statements).isLessThan(15);
        long board = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/projects/kanban/" + alice.freelanceId(), null, Map.class)
            .getStatusCode().is2xxSuccessful()).isTrue());
        assertThat(board).isLessThan(15);
        long contacts = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/contacts/by-freelance/" + alice.freelanceId(), null,
            List.class).getBody()).hasSizeGreaterThanOrEqualTo(30));
        long clients = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/clients/by-freelance/" + alice.freelanceId(), null,
            List.class).getBody()).hasSizeGreaterThanOrEqualTo(30));
        assertThat(contacts).isLessThan(15);
        assertThat(clients).isLessThan(15);
    }

    /** The client every seeded record also goes to, for the lists of one client; created with the first records. */
    private long shared;
    /** The seeded contact of the shared client before this one, linked to it. */
    private long sharedContact;
    private long firstProfile;
    /** The opportunity every seeded record adds an interview step to, for the list of one opportunity's steps. */
    private long sharedProject;
    /** The won mission every seeded record adds a month's activity report and a purchase order to, for their lists. */
    private long mission;

    private void seed(int from, int to) {
        if (shared == 0) {
            shared = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Client partagé", "city", "Lyon", "isFinal", true,
                "freelanceId", alice.freelanceId()), Map.class));
            sharedProject = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Mission aux étapes", "dailyRate", 600, "status", "INTERVIEW",
                "clientId", shared), Map.class));
            mission = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Mission au long cours", "dailyRate", 600, "status", "WON",
                "clientId", shared, "startDate", "2024-01-01", "durationInMonths", 36), Map.class));
        }
        for (int index = from; index < to; index++) {
            long client = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Client " + index, "city", "Lyon", "isFinal", index % 2 == 0,
                "freelanceId", alice.freelanceId()), Map.class));
            long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Mission " + index, "dailyRate", 600,
                "status", index % 3 == 0 ? "WON" : index % 3 == 1 ? "LOST" : "CONTACT", "clientId", client, "techStack", "Java, Kafka",
                "startDate", "2026-01-05", "durationInMonths", 6), Map.class));
            call(alice, HttpMethod.POST, "/interview-steps", Map.of("projectId", project, "title", "Call", "status", "PLANNED",
                "date", "2026-12-10T10:00:00"), Map.class);
            call(alice, HttpMethod.POST, "/projects/" + project + "/notes", Map.of("content", "Note " + index), Map.class);
            call(alice, HttpMethod.POST, "/interview-steps", Map.of("projectId", sharedProject, "title", "Étape " + index, "status", "PLANNED",
                "date", "2026-12-" + (10 + index % 18) + "T10:00:00"), Map.class);
            long contact = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Contact", "lastName", "N" + index,
                "email", "c" + index + "@client.example", "clientId", client), Map.class));
            call(alice, HttpMethod.POST, "/contacts/" + contact + "/interactions", Map.of("occurredOn", "2026-10-01", "channel", "EMAIL",
                "direction", "INCOMING", "summary", "Point", "projectId", project), Map.class);
            // A CV version of the mission each time (30 at most per opportunity), each with what changed since, for their list.
            long version = idOf(call(alice, HttpMethod.POST, "/projects/" + mission + "/cv-versions", Map.of("wording", Map.of("headline", "Lead " + index,
                "skills", List.of("Kafka"), "missions", List.of(Map.of("number", 1, "description", "Texte " + index)))), Map.class));
            // A note and an exchange with a different contact on the mission each time, for the lists of one opportunity's notes and exchanges.
            idOf(call(alice, HttpMethod.POST, "/projects/" + mission + "/notes", Map.of("content", "Point " + index), Map.class));
            idOf(call(alice, HttpMethod.POST, "/contacts/" + contact + "/interactions", Map.of("occurredOn", "2026-10-01", "channel", "PHONE",
                "direction", "OUTGOING", "summary", "Suivi", "projectId", mission), Map.class));
            call(alice, HttpMethod.POST, "/expenses", Map.of("label", "Train " + index, "amount", 40, "spentOn", "2026-10-02", "category", "TRAVEL",
                "receiptId", receipt(alice)),
                Map.class);
            Map<String, Object> line = Map.of("description", "Audit " + index, "quantity", 2, "unitPrice", 600, "vatRate", 20);
            call(alice, HttpMethod.POST, "/invoices", Map.of("clientId", client, "projectId", project, "language", "FR", "lines", List.of(line)), Map.class);
            call(alice, HttpMethod.POST, "/quotes", Map.of("clientId", client, "projectId", project, "validityDays", 30, "lines", List.of(line)), Map.class);
            idOf(call(alice, HttpMethod.POST, "/trainings", Map.of("title", "Formation " + index, "hours", 21, "cost", 1800, "fund", "FIF_PL",
                "certification", "CKA"), Map.class));
            idOf(call(alice, HttpMethod.POST, "/users/experiences", Map.of("employer", "Employeur " + index, "title", "Développeuse",
                "startsOn", "2015-09-01", "endsOn", "2016-08-31"), Map.class));
            if (index < CvProfileService.PROFILES_MAX) {
                long profile = idOf(call(alice, HttpMethod.POST, "/users/cv-profiles", Map.of("name", "Profil " + index, "headline", "Lead Java"), Map.class));
                firstProfile = firstProfile == 0 ? profile : firstProfile;
            }
            // 20 links at most are open at once: one in two shares a CV version, named by its label.
            if (index < 20) {
                assertThat(call(alice, HttpMethod.POST, "/users/cv-shares", Map.of(index % 2 == 0 ? "profileId" : "versionId",
                    index % 2 == 0 ? firstProfile : version, "recipient", "ESN " + index, "days", 7), Map.class).getStatusCode().is2xxSuccessful()).isTrue();
            }
            idOf(call(alice, HttpMethod.POST, "/users/educations", Map.of("school", "École " + index, "degree", "Master"), Map.class));
            idOf(call(alice, HttpMethod.POST, "/email-templates", Map.of("name", "Relance " + index, "subject", "Point", "body", "Bonjour"), Map.class));
            // A month's activity report and a purchase order of the mission, starting in 2026 so the yearly review
            // exercises the same activity_report_days batch fetch at both 10 and 30 records.
            int reportYear = 2026 - index / 12;
            String month = "/projects/" + mission + "/activity-reports/" + reportYear + "/" + (index % 12 + 1);
            String day = String.format("%d-%02d-10", reportYear, index % 12 + 1);
            assertThat(call(alice, HttpMethod.PUT, month, Map.of("days", List.of(Map.of("date", day, "type", "ONSITE", "halfDay", false))),
                Map.class).getStatusCode().is2xxSuccessful()).as(month).isTrue();
            idOf(call(alice, HttpMethod.POST, "/projects/" + mission + "/purchase-orders", Map.of("number", "BC-" + index, "periodStart", day,
                "dayCeiling", 100), Map.class));
            // Past seasons, so that the opportunities keep joining none.
            idOf(call(alice, HttpMethod.POST, "/seasons", Map.of("name", "Saison " + index, "startDate", (2000 + index) + "-01-01",
                "endDate", (2000 + index) + "-06-30", "freelanceId", alice.freelanceId()), Map.class));
            idOf(call(alice, HttpMethod.POST, "/pipeline-templates", Map.of("name", "Parcours " + index, "projectId", project, "clientId", client),
                Map.class));
            // One in three, so that the workspace keeps fewer than 50 opportunities (the batches the lists are read by).
            if (index % 3 == 0) {
                idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Mission partagée " + index, "dailyRate", 600, "status", "CONTACT",
                    "clientId", shared), Map.class));
            }
            long colleague = idOf(call(alice, HttpMethod.POST, "/contacts", Map.of("firstName", "Collègue", "lastName", "N" + index, "clientId", shared),
                Map.class));
            if (sharedContact != 0) {
                assertThat(call(alice, HttpMethod.PUT, "/contacts/" + colleague + "/relations", Map.of("otherId", sharedContact), Map.class)
                    .getStatusCode().is2xxSuccessful()).isTrue();
            }
            sharedContact = colleague;
            // Wave 1-5 & Mission Ops records so their lists are measured under growing data too.
            call(alice, HttpMethod.POST, "/expenses/recurring", Map.of("label", "SaaS " + index, "category", "SOFTWARE",
                "amountTtc", 30, "vatRate", 20, "frequency", "MONTHLY", "dayOfMonth", 5, "active", true), Map.class);
            call(alice, HttpMethod.POST, "/calendar/unavailability", Map.of("startDate", "2027-01-" + String.format("%02d", 1 + index % 20),
                "endDate", "2027-01-" + String.format("%02d", 2 + index % 20), "kind", "VACATION", "label", "Off " + index), Map.class);
            if (index < 20) {
                call(alice, HttpMethod.POST, "/simulators/scenarios", Map.of("name", "Scenario " + index, "taxYear", 2026,
                    "input", Map.of("status", "SASU_IS", "tjm", 600 + index, "billedDays", 210)), Map.class);
            }
            call(alice, HttpMethod.POST, "/projects/" + mission + "/milestones", Map.of("title", "Jalons " + index,
                "amountHt", 1000, "status", "PLANNED"), Map.class);
            call(alice, HttpMethod.POST, "/projects/" + mission + "/time-entries", Map.of(
                "workedOn", "2026-06-" + String.format("%02d", 1 + index % 25), "days", 1.0, "note", "Work " + index), Map.class);
            call(alice, HttpMethod.POST, "/projects/" + mission + "/mission-log", Map.of(
                "weekStart", "2026-06-08", "summary", "Shipped " + index, "impactTags", List.of("perf", "ci"), "includeInCra", true), Map.class);
            call(alice, HttpMethod.POST, "/projects/" + mission + "/subcontractors", Map.of(
                "partnerName", "Partner " + index, "dailyCostHt", 450), Map.class);
            if (index < 8) {
                call(alice, HttpMethod.POST, "/projects/" + mission + "/portal-links", Map.of(
                    "label", "Portal " + index, "showCras", true), Map.class);
            }
        }
    }

    /** A session last noted over five minutes ago is noted by the next request: one statement no count may hold. */
    @Test
    void leavesTheSessionsNoteOfActivityOutOfTheCounts() {
        String path = "/clients/by-freelance/" + alice.freelanceId();
        call(alice, HttpMethod.GET, path, null, String.class);
        long counted = statementsFor(() -> call(alice, HttpMethod.GET, path, null, String.class));
        jdbcTemplate.update("UPDATE account_sessions SET last_seen_at = ?", java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(6));
        org.hibernate.stat.Statistics statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        call(alice, HttpMethod.GET, path, null, String.class);
        long noted = statistics.getPrepareStatementCount();
        statistics.setStatisticsEnabled(false);
        assertThat(noted).isEqualTo(counted + 1);
        jdbcTemplate.update("UPDATE account_sessions SET last_seen_at = ?", java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(6));
        assertThat(statementsFor(() -> call(alice, HttpMethod.GET, path, null, String.class))).isEqualTo(counted);
    }

    @Test
    void costsTheSameQueriesWithTenOrThirtyOfEachRecord() {
        long fid = alice.freelanceId();
        List<String> paths = List.of("/projects/by-freelance/" + fid, "/projects/kanban/" + fid, "/projects/stats/dashboard/" + fid,
            "/projects/export/csv/" + fid, "/contacts/by-freelance/" + fid, "/clients/by-freelance/" + fid, "/interview-steps/by-freelance/" + fid,
            "/contacts/emails/availability-recipients", "/invoices/by-freelance/" + fid, "/invoices/payment-delays", "/invoices/invoiceable-reports",
            "/quotes", "/expenses", "/expenses/summary/2026", "/projects/non-solicitation/" + fid, "/projects/referrals/" + fid,
            "/projects/review/" + fid + "?year=2026", "/commute/projects/" + fid, "/contacts/emails/campaigns", "/invoices/ceilings", "/invoices/contributions",
            "/invoices/tax-calendar", "/search?q=Mission", "/sources/by-freelance/" + fid, "/seasons/by-freelance/" + fid, "/users/activity",
            "/users/dossier", "/invoices/export/2026", "/contacts/emails/scheduled", "/users/cv-profiles", "/trainings", "/testimonials",
            "/users/experiences", "/compliance-documents", "/users/webhooks", "/users/educations", "/email-templates", "/pipeline-templates",
            "/users/cv-shares", "/users/cv-profiles/results", "/users/sessions", "/users/api-tokens", "/compliance-packs", "/bookings",
            "/commute/map/" + fid, "/commute/kilometres/" + fid + "/2026", "/users/export", "/users/cv-profiles/sources", "/users/notifications",
            "/expenses/report/2026/10", "/application-profile/cv-profiles",
            "/finance/cashflow", "/expenses/recurring", "/expenses/forwarded", "/expenses/meal-allowance?amount=18.50",
            "/calendar/unavailability", "/calendar/export.ics", "/simulators/scenarios", "/simulators/prefill",
            "/projects/transition-plans/active", "/prospection-sequences", "/analytics/skill-roi",
            "/invoices/des/2026/10", "/users/billing/templates", "/ai/autopilot", "/ai/inbox-watcher",
            "/push/subscriptions", "/support/requests");
        seed(0, 10);
        List<String> ofOneClient = List.of("/contacts/by-client/" + shared, "/projects/by-client/" + shared, "/clients/" + shared + "/contact-relations",
            "/interview-steps/by-project/" + sharedProject + "/ordered", "/projects/" + mission + "/activity-reports",
            "/projects/" + mission + "/purchase-orders", "/projects/" + mission + "/notes", "/projects/" + mission + "/interactions",
            "/projects/" + mission + "/cv-versions", "/clients/" + shared + "/scorecard", "/projects/" + mission + "/attachments",
            "/projects/" + mission + "/portal-links", "/projects/" + mission + "/mission-log", "/projects/" + mission + "/transition-plan",
            "/projects/" + mission + "/milestones", "/projects/" + mission + "/time-entries", "/projects/" + mission + "/subcontractors",
            "/clients/" + shared + "/external-benchmarks");
        paths = java.util.stream.Stream.concat(paths.stream(), ofOneClient.stream()).toList();
        // Each path read as a page reads it: a refusal would count nothing.
        paths.forEach(path -> assertThat(call(alice, HttpMethod.GET, path, null, String.class).getStatusCode().is2xxSuccessful()).as(path).isTrue());
        // Refresh feature-flag cache right before each measurement pass so its 30s TTL never expires mid-run under load.
        featureFlags.set(FeatureFlag.YEARLY_REVIEW, true);
        Map<String, Long> ten = new java.util.LinkedHashMap<>();
        paths.forEach(path -> ten.put(path, statementsFor(() -> call(alice, HttpMethod.GET, path, null, String.class))));
        // The CV each contact's email would carry, asked for every contact at once (as the prospection list asks).
        long fewContacts = statementsFor(() -> assertThat(call(alice, HttpMethod.GET, "/contacts/emails/cv-profiles?contactIds=" + contactIds(),
            null, String.class).getStatusCode().is2xxSuccessful()).isTrue());
        seed(10, 30);
        featureFlags.set(FeatureFlag.YEARLY_REVIEW, true);
        paths.forEach(path -> assertThat(statementsFor(() -> call(alice, HttpMethod.GET, path, null, String.class)))
            .as(path).isLessThanOrEqualTo(ten.get(path) + 1));
        assertThat(statementsFor(() -> call(alice, HttpMethod.GET, "/contacts/emails/cv-profiles?contactIds=" + contactIds(), null, String.class)))
            .as("/contacts/emails/cv-profiles").isLessThanOrEqualTo(fewContacts + 1);
    }

    @SuppressWarnings("unchecked")
    private String contactIds() {
        List<Map<String, Object>> contacts = call(alice, HttpMethod.GET, "/contacts/by-freelance/" + alice.freelanceId(), null, List.class).getBody();
        return contacts.stream().map(contact -> String.valueOf(contact.get("id"))).collect(java.util.stream.Collectors.joining(","));
    }
}
