package dev.swirlit.indezy.integration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Alice invoices the month her ESN validated, over HTTP: a draft of the report, issued once her billing identity and the
 * client's address are there, numbered without gaps, frozen once issued, paid, and out of Bob's reach.
 */
class InvoiceIntegrationTest extends TwoAccountsIntegrationTest {

    /** A month no calendar has is refused as such, not as an error of the server reckoning it. */
    @Test
    void refusesToInvoiceAMonthNoCalendarHas() {
        for (Map<String, Object> month : List.<Map<String, Object>>of(Map.of("projectId", 1, "year", 2026, "month", 13),
                Map.of("projectId", 1, "year", 2_000_000_000, "month", 1))) {
            assertThat(call(alice, HttpMethod.POST, "/invoices/from-report", month, String.class).getStatusCode())
                .as(month.toString()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    /** A seller liable to VAT invoices a French client's month in French, with VAT at the seller's rate on the line. */
    @Test
    @SuppressWarnings("unchecked")
    void invoicesAMonthInFrenchWithTheSellersVat() {
        call(alice, HttpMethod.PUT, "/users/billing", Map.of("legalName", "Alice Martin SASU", "legalForm", "SASU", "siret", "55210055400012",
            "vatExempt", false, "vatRate", 10, "vatNumber", "FR40552100554", "address", "18 rue du Sentier\n75002 Paris",
            "iban", "FR7630006000011234567890189"), Map.class);
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Architecte", "dailyRate", 700, "status", "WON",
            "clientId", aliceClientId, "startDate", "2026-09-01", "durationInMonths", 6), Map.class));
        call(alice, HttpMethod.PUT, "/projects/" + project + "/activity-reports/2026/10", Map.of("days", List.of(
            Map.of("date", "2026-10-01", "type", "ONSITE", "halfDay", false), Map.of("date", "2026-10-02", "type", "REMOTE", "halfDay", false))),
            Map.class);
        // The month's expenses to rebill follow the days, before VAT at the invoice's rate; not those kept, nor another month's.
        Map<String, Object> train = new HashMap<>(Map.of("spentOn", "2026-10-05", "category", "TRAIN", "amount", 84, "vatRate", 10,
            "projectId", project, "rebillable", true, "receiptId", receipt(alice)));
        long trainId = idOf(call(alice, HttpMethod.POST, "/expenses", train, Map.class));
        call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-10-06", "category", "ACCOMMODATION", "amount", 110, "vatRate", 10,
            "projectId", project, "receiptId", receipt(alice)), Map.class);
        call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-11-02", "category", "TAXI", "amount", 30, "vatRate", 10,
            "projectId", project, "rebillable", true, "receiptId", receipt(alice)), Map.class);
        assertThat(call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-10-07", "category", "PARKING", "amount", 12,
            "rebillable", true, "receiptId", receipt(alice)), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        // Unbilled rebillable expenses are tracked in toRebill until attached to an invoice; only invoiced ones leave netCost.
        Map<String, Object> summaryBefore = call(alice, HttpMethod.GET, "/expenses/summary/2026", null, Map.class).getBody();
        assertThat(summaryBefore).containsEntry("total", 224.0).containsEntry("rebilled", 0.0).containsEntry("toRebill", 114.0)
            .containsEntry("deductible", 203.63);
        Map<String, Object> fromReport = Map.of("projectId", project, "year", 2026, "month", 10);
        Map<String, Object> draft = call(alice, HttpMethod.POST, "/invoices/from-report", fromReport, Map.class).getBody();
        // Once attached to the draft invoice, the 84 € train expense moves from toRebill to rebilled.
        Map<String, Object> summaryAfter = call(alice, HttpMethod.GET, "/expenses/summary/2026", null, Map.class).getBody();
        assertThat(summaryAfter).containsEntry("rebilled", 84.0).containsEntry("toRebill", 30.0);
        assertThat(draft).containsEntry("language", "FR").containsEntry("totalExcludingVat", 1476.36);
        assertThat((List<Map<String, Object>>) draft.get("lines")).satisfiesExactly(line -> assertThat(line)
            .containsEntry("description", "Prestation : Architecte — octobre 2026").containsEntry("quantity", 2.0)
            .containsEntry("unitPrice", 700.0).containsEntry("vatRate", 10.0), line -> assertThat(line)
            .containsEntry("description", "Frais refacturés : Train du 5 octobre 2026").containsEntry("quantity", 1.0)
            .containsEntry("unitPrice", 76.36).containsEntry("vatRate", 10.0));

        // Rebilled, it stays as invoiced until the draft is deleted, which frees it for the next one.
        long invoice = ((Number) draft.get("id")).longValue();
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/expenses?year=2026", null, List.class).getBody())
            .filteredOn(expense -> expense.get("id").equals((int) trainId)).singleElement()
            .satisfies(expense -> assertThat(expense).containsEntry("rebillable", true).containsEntry("invoiceId", (int) invoice));
        assertThat(call(alice, HttpMethod.PUT, "/expenses/" + trainId, train, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.DELETE, "/expenses/" + trainId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        call(alice, HttpMethod.DELETE, "/invoices/" + invoice, null, String.class);
        assertThat(call(alice, HttpMethod.PUT, "/expenses/" + trainId, train, Map.class).getBody()).containsEntry("invoiceId", null);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.POST, "/invoices/from-report", fromReport, Map.class).getBody().get("lines"))
            .hasSize(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void invoicesAMonthThenNumbersFreezesAndSettlesIt() throws IOException {
        long esn = idOf(call(alice, HttpMethod.POST, "/clients", Map.of("companyName", "Capgemini", "city", "Paris", "isFinal", false,
            "freelanceId", alice.freelanceId(), "activityReportLanguage", "EN"), Map.class));
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Développeur Java", "dailyRate", 600,
            "status", "WON", "clientId", aliceClientId, "middlemanId", esn, "startDate", "2026-09-01", "durationInMonths", 6), Map.class));
        String reports = "/projects/" + project + "/activity-reports/2026/11";
        call(alice, HttpMethod.PUT, reports, Map.of("days", List.of(Map.of("date", "2026-11-02", "type", "ONSITE", "halfDay", false),
            Map.of("date", "2026-11-03", "type", "REMOTE", "halfDay", false), Map.of("date", "2026-11-04", "type", "ONSITE", "halfDay", true))),
            Map.class);
        Map<String, Object> fromReport = Map.of("projectId", project, "year", 2026, "month", 11);
        // A month without days worked cannot be invoiced; one with days can, validated or not, and is listed until it is.
        assertThat(call(alice, HttpMethod.POST, "/invoices/from-report", Map.of("projectId", project, "year", 2026, "month", 12),
            String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/invoices/invoiceable-reports", null, List.class).getBody())
            .singleElement().satisfies(month -> assertThat(month).containsEntry("projectId", (int) project)
                .containsEntry("projectRole", "Développeur Java").containsEntry("clientName", "Capgemini").containsEntry("year", 2026)
                .containsEntry("month", 11).containsEntry("status", "DRAFT").containsEntry("workedDays", 2.5)
                .containsEntry("dailyRate", 600).containsEntry("amount", 1500.0));
        assertThat(call(bob, HttpMethod.GET, "/invoices/invoiceable-reports", null, List.class).getBody()).isEmpty();
        String token = (String) call(alice, HttpMethod.POST, reports + "/submit", null, Map.class).getBody().get("token");
        HttpHeaders link = new HttpHeaders();
        link.set("X-Report-Token", token);
        link.setContentType(MediaType.APPLICATION_JSON);
        exchange("/public/activity-reports/decision", HttpMethod.POST, new HttpEntity<>(Map.of("approved", true, "validatorName",
            "Jean Dupont"), link), Map.class);

        // A draft of the validated month, billed to the ESN in its language; one per report, out of Bob's reach.
        assertThat(call(bob, HttpMethod.POST, "/invoices/from-report", fromReport, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        Map<String, Object> draft = call(alice, HttpMethod.POST, "/invoices/from-report", fromReport, Map.class).getBody();
        long first = ((Number) draft.get("id")).longValue();
        assertThat(draft).containsEntry("status", "DRAFT").containsEntry("number", null).containsEntry("clientId", (int) esn)
            .containsEntry("language", "EN").containsEntry("totalExcludingVat", 1500.0).containsEntry("total", 1500.0);
        assertThat((List<Map<String, Object>>) draft.get("lines")).singleElement().satisfies(line -> assertThat(line)
            .containsEntry("description", "Services: Développeur Java — November 2026").containsEntry("quantity", 2.5)
            .containsEntry("unitPrice", 600.0).containsEntry("vatRate", 0.0));
        assertThat(call(alice, HttpMethod.POST, "/invoices/from-report", fromReport, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.GET, "/invoices/invoiceable-reports", null, List.class).getBody()).isEmpty();
        assertThat(pdf(alice, first)).contains("DRAFT — this document is not an invoice");

        // Issued only with a complete billing identity and the client's address.
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + first + "/issue", null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        Map<String, Object> billing = new HashMap<>(Map.of("legalName", "Alice Martin", "legalForm", "MICRO_ENTREPRISE",
            "siret", "55210055400012", "vatExempt", true, "address", "18 rue du Sentier\n75002 Paris", "iban", "FR7630006000011234567890189"));
        // The late-payment rate Alice's terms state.
        billing.put("latePaymentRate", 12.15);
        call(alice, HttpMethod.PUT, "/users/billing", billing, Map.class);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + first + "/issue", null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        Map<String, Object> client = call(alice, HttpMethod.GET, "/clients/" + esn, null, Map.class).getBody();
        client.put("address", "145 quai du Président Roosevelt");
        client.put("siren", "330703844");
        call(alice, HttpMethod.PUT, "/clients/" + esn, client, Map.class);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + first + "/issue", Map.of("issueDate", LocalDate.now().plusDays(2).toString()),
            String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> issued = call(alice, HttpMethod.POST, "/invoices/" + first + "/issue", Map.of("issueDate", "2026-09-01"),
            Map.class).getBody();
        assertThat(issued).containsEntry("status", "ISSUED").containsEntry("number", "F2026-0001").containsEntry("issueDate", "2026-09-01")
            .containsEntry("dueDate", "2026-10-01").containsEntry("overdue", true);
        // Overdue: owed interest at the rate it states, per day late, and the €40 indemnity.
        long daysLate = ChronoUnit.DAYS.between(LocalDate.of(2026, 10, 1), LocalDate.now(ZoneId.of("Europe/Paris")));
        assertThat((Map<String, Object>) issued.get("lateFees")).containsEntry("daysLate", (int) daysLate).containsEntry("amountDue", 1500.0)
            .containsEntry("rate", 12.15).containsEntry("indemnity", 40.0)
            .containsEntry("interest", new BigDecimal("1500").multiply(new BigDecimal("12.15")).multiply(BigDecimal.valueOf(daysLate))
                .divide(BigDecimal.valueOf(36_500), 2, RoundingMode.HALF_UP).doubleValue());
        List<Map<String, Object>> alerts = (List<Map<String, Object>>) call(alice, HttpMethod.GET, "/projects/stats/dashboard/" +
            alice.freelanceId(), null, Map.class).getBody().get("overdueInvoices");
        assertThat(alerts).singleElement().satisfies(alert -> assertThat(alert).containsEntry("number", "F2026-0001")
            .containsEntry("clientName", "Capgemini").containsEntry("total", 1500.0));

        // Frozen: no change, no deletion, and later identity changes leave its PDF as it was.
        assertThat(call(alice, HttpMethod.DELETE, "/invoices/" + first, null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        billing.put("legalName", "Alice Martin Conseil");
        billing.put("latePaymentRate", null);
        call(alice, HttpMethod.PUT, "/users/billing", billing, Map.class);
        String text = pdf(alice, first);
        assertThat(text).contains("Invoice", "No. F2026-0001", "Alice Martin EI", "SIRET: 55210055400012", "Capgemini",
            "145 quai du Président Roosevelt", "SIREN: 330703844", "Services: Développeur Java — November 2026", "€1,500.00",
            "Amount due", "VAT not applicable, art. 293 B", "Payment within 30 days, by 1 October 2026",
            "IBAN: FR76 3000 6000 0112 3456 7890 189", "No discount for early payment", "at an annual rate of 12.15%",
            "fixed recovery fee of", "€40 (art. L441-10")
            .doesNotContain("Alice Martin Conseil", "DRAFT", "European Central Bank");

        // A draft by hand in French, numbered next, without a gap.
        Map<String, Object> written = call(alice, HttpMethod.POST, "/invoices", Map.of("clientId", aliceClientId, "language", "FR",
            "lines", List.of(Map.of("description", "Audit", "quantity", 1, "unitPrice", 1200.5, "vatRate", 0),
                Map.of("description", "Formation", "quantity", 0.5, "unitPrice", 800, "vatRate", 0))), Map.class).getBody();
        long second = ((Number) written.get("id")).longValue();
        assertThat(written).containsEntry("totalExcludingVat", 1600.5);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + second + "/reminded", null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + second, Map.of("clientId", aliceClientId, "lines", List.of()),
            String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> client2 = call(alice, HttpMethod.GET, "/clients/" + aliceClientId, null, Map.class).getBody();
        client2.put("address", "1 place de la Bourse");
        call(alice, HttpMethod.PUT, "/clients/" + aliceClientId, client2, Map.class);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + second + "/issue", Map.of("issueDate", "2026-08-31"), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        int year = LocalDate.now().getYear();
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + second + "/issue", null, Map.class).getBody())
            .containsEntry("number", year == 2026 ? "F2026-0002" : "F" + year + "-0001");
        // Issued once the rate was taken off: the statutory rate, without a figure.
        assertThat(pdf(alice, second)).contains("Facture", "Net à payer", "1 600,50 €", "TVA non applicable, art. 293 B du CGI",
            "Banque centrale européenne").doesNotContain("taux annuel");
        // The Word copy says the same; Bob gets none of it.
        ResponseEntity<byte[]> word = call(alice, HttpMethod.GET, "/invoices/" + second + "/docx", null, byte[].class);
        assertThat(word.getHeaders().getContentType()).hasToString("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(word.getHeaders().getContentDisposition().getFilename()).endsWith(".docx").startsWith("facture-F");
        assertThat(dev.swirlit.indezy.pdf.BillingDocxTest.text(dev.swirlit.indezy.pdf.BillingDocxTest.parts(word.getBody())))
            .contains("Net à payer", "TVA non applicable, art. 293 B du CGI");
        assertThat(call(bob, HttpMethod.GET, "/invoices/" + second + "/docx", null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Paid, then not after all: payment before the issue date or in the future is rejected.
        assertPaymentValidationAndSettlement(first);
        assertThat((List<?>) call(alice, HttpMethod.GET, "/projects/stats/dashboard/" + alice.freelanceId(), null, Map.class).getBody()
            .get("overdueInvoices")).isEmpty();
        // How the client pays: one paid invoice; Bob sees nothing of it.
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/invoices/payment-delays", null, List.class).getBody())
            .singleElement().satisfies(delay -> assertThat(delay).containsEntry("paidInvoices", 1).containsKeys("averageDays", "averageDaysLate"));
        assertThat((List<?>) call(bob, HttpMethod.GET, "/invoices/payment-delays", null, List.class).getBody()).isEmpty();
        // The year it was paid counts it against the ceilings; Bob's revenue is his own.
        assertThat(new java.math.BigDecimal(call(alice, HttpMethod.GET, "/invoices/ceilings?year=2026", null, Map.class).getBody()
            .get("received").toString())).isPositive();
        assertThat(call(bob, HttpMethod.GET, "/invoices/ceilings?year=2026", null, Map.class).getBody()).containsEntry("received", 0.0);
        // Exempt from VAT, Bob's calendar holds the CFE alone.
        assertThat((List<Map<String, Object>>) call(bob, HttpMethod.GET, "/invoices/tax-calendar", null, List.class).getBody())
            .isNotEmpty().allSatisfy(deadline -> assertThat(deadline).containsEntry("kind", "CFE"));
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + first + "/payment", new HashMap<>(), Map.class).getBody())
            .containsEntry("status", "ISSUED").containsEntry("paidOn", null);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + first + "/reminded", null, Map.class).getBody()).containsEntry("remindedOn", LocalDate.now(ZoneId.of("Europe/Paris")).toString());
        assertThat(call(alice, HttpMethod.GET, "/projects/stats/dashboard/" + alice.freelanceId(), null, Map.class).getBody().get("overdueInvoices").toString()).contains("remindedOn=20");
        assertThat(call(bob, HttpMethod.POST, "/invoices/" + first + "/reminded", null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // A partial credit lowers what the overdue alert says is due.
        long note = idOf(call(alice, HttpMethod.POST, "/invoices/" + first + "/credit-note", null, Map.class));
        call(alice, HttpMethod.PUT, "/invoices/" + note, Map.of("clientId", (int) esn, "lines", List.of(Map.of("description", "Correction",
            "quantity", 1, "unitPrice", 600, "vatRate", 0))), Map.class);
        call(alice, HttpMethod.POST, "/invoices/" + note + "/issue", null, Map.class);
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/projects/stats/dashboard/" + alice.freelanceId(), null,
            Map.class).getBody().get("overdueInvoices")).singleElement().satisfies(alert -> assertThat(alert).containsEntry("total", 900.0));

        // Bob sees none of them; the mission's deletion leaves the issued invoice.
        assertThat(call(bob, HttpMethod.GET, "/invoices/" + first, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.GET, "/invoices/by-freelance/" + alice.freelanceId(), null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(bob, HttpMethod.GET, "/invoices/by-freelance/" + bob.freelanceId(), null, List.class).getBody()).isEmpty();
        call(alice, HttpMethod.DELETE, "/projects/" + project, null, String.class);
        assertThat(call(alice, HttpMethod.GET, "/invoices/by-freelance/" + alice.freelanceId(), null, List.class).getBody()).hasSize(3);
    }

    private void assertPaymentValidationAndSettlement(long invoiceId) {
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + invoiceId + "/payment", Map.of("paidOn", "2026-08-31"), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + invoiceId + "/payment", Map.of("paidOn", LocalDate.now().plusDays(2).toString()),
            String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + invoiceId + "/payment", Map.of("paidOn", "2026-10-05"), Map.class).getBody())
            .containsEntry("status", "PAID").containsEntry("paidOn", "2026-10-05").containsEntry("overdue", false)
            .containsEntry("lateFees", null);
    }

    @Test
    void writesChangesAndDeletesADraftOfAMission() {
        long project = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Architecte", "dailyRate", 700, "status", "WON",
            "clientId", aliceClientId), Map.class));
        Map<String, Object> line = Map.of("description", "Architecture", "quantity", 3, "unitPrice", 700, "vatRate", 20);
        Map<String, Object> draft = new HashMap<>(Map.of("clientId", aliceClientId, "projectId", project, "periodStart", "2026-10-01",
            "periodEnd", "2026-10-31", "notes", " PO 12 ", "lines", List.of(line)));
        long id = idOf(call(alice, HttpMethod.POST, "/invoices", draft, Map.class));
        assertThat(call(alice, HttpMethod.GET, "/invoices/" + id, null, Map.class).getBody()).containsEntry("projectRole", "Architecte")
            .containsEntry("notes", "PO 12").containsEntry("vat", 420.0).containsEntry("total", 2520.0).containsEntry("language", "FR");

        draft.put("periodEnd", "2026-09-30");
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + id, draft, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        draft.put("periodEnd", "2026-10-31");
        draft.remove("projectId");
        draft.put("notes", " ");
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + id, draft, Map.class).getBody()).containsEntry("projectId", null)
            .containsEntry("projectRole", null).containsEntry("notes", null);
        // Bob's client and mission cannot be named; a draft cannot be paid.
        long bobClient = idOf(call(bob, HttpMethod.POST, "/clients", Map.of("companyName", "Bob Corp", "city", "Lyon", "isFinal", true,
            "freelanceId", bob.freelanceId()), Map.class));
        draft.put("clientId", bobClient);
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + id, draft, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + id + "/payment", Map.of("paidOn", "2026-10-02"), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        assertThat(call(bob, HttpMethod.DELETE, "/invoices/" + id, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(alice, HttpMethod.DELETE, "/invoices/" + id, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.GET, "/invoices/" + id, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void refusesAnInvoiceBelowZeroAndASecondCancellation() {
        call(alice, HttpMethod.PUT, "/users/billing", Map.of("legalName", "Alice Martin", "legalForm", "EI", "siret", "55210055400012",
            "vatExempt", true, "address", "Paris", "iban", "FR7630006000011234567890189"), Map.class);
        Map<String, Object> client = call(alice, HttpMethod.GET, "/clients/" + aliceClientId, null, Map.class).getBody();
        client.put("address", "1 place de la Bourse");
        call(alice, HttpMethod.PUT, "/clients/" + aliceClientId, client, Map.class);

        // Below zero, an invoice is a credit note: it stays a draft.
        long negative = idOf(call(alice, HttpMethod.POST, "/invoices", Map.of("clientId", aliceClientId, "lines", List.of(
            Map.of("description", "Audit", "quantity", 1, "unitPrice", 300, "vatRate", 0),
            Map.of("description", "Remise", "quantity", -2, "unitPrice", 200, "vatRate", 0))), Map.class));
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + negative + "/issue", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.GET, "/invoices/" + negative, null, Map.class).getBody()).containsEntry("status", "DRAFT");

        // Two credit notes drafted at once: the first cancels the invoice, the second cannot cancel it again.
        long invoice = idOf(call(alice, HttpMethod.POST, "/invoices", Map.of("clientId", aliceClientId, "lines", List.of(
            Map.of("description", "Audit", "quantity", 1, "unitPrice", 500, "vatRate", 0))), Map.class));
        call(alice, HttpMethod.POST, "/invoices/" + invoice + "/issue", null, Map.class);
        long first = idOf(call(alice, HttpMethod.POST, "/invoices/" + invoice + "/credit-note", null, Map.class));
        long second = idOf(call(alice, HttpMethod.POST, "/invoices/" + invoice + "/credit-note", null, Map.class));
        call(alice, HttpMethod.POST, "/invoices/" + first + "/issue", null, Map.class);
        assertThat(call(alice, HttpMethod.GET, "/invoices/" + invoice, null, Map.class).getBody()).containsEntry("status", "CREDITED");
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + second + "/issue", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.GET, "/invoices/" + second, null, Map.class).getBody()).containsEntry("status", "DRAFT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void creditsAnIssuedInvoiceInPartThenInFull() throws IOException {
        call(alice, HttpMethod.PUT, "/users/billing", Map.of("legalName", "Alice Martin", "legalForm", "EI", "siret", "55210055400012",
            "vatExempt", true, "address", "Paris", "iban", "FR7630006000011234567890189"), Map.class);
        Map<String, Object> client = call(alice, HttpMethod.GET, "/clients/" + aliceClientId, null, Map.class).getBody();
        client.put("address", "1 place de la Bourse");
        call(alice, HttpMethod.PUT, "/clients/" + aliceClientId, client, Map.class);
        Map<String, Object> audit = Map.of("description", "Audit", "quantity", 1, "unitPrice", 1200.5, "vatRate", 0);
        Map<String, Object> training = Map.of("description", "Formation", "quantity", 0.5, "unitPrice", 800, "vatRate", 0);
        long invoice = idOf(call(alice, HttpMethod.POST, "/invoices", Map.of("clientId", aliceClientId, "lines", List.of(audit, training)),
            Map.class));
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invoice + "/credit-note", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        String number = (String) call(alice, HttpMethod.POST, "/invoices/" + invoice + "/issue", null, Map.class).getBody().get("number");

        // A partial credit: the copy reduced to the audit, numbered next, with no due date and not payable.
        Map<String, Object> note = call(alice, HttpMethod.POST, "/invoices/" + invoice + "/credit-note", null, Map.class).getBody();
        long first = ((Number) note.get("id")).longValue();
        assertThat(note).containsEntry("kind", "CREDIT_NOTE").containsEntry("creditedInvoiceId", (int) invoice)
            .containsEntry("creditedNumber", number).containsEntry("total", 1600.5);
        Map<String, Object> reduced = new HashMap<>(Map.of("clientId", aliceClientId, "lines", List.of(audit)));
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + first, Map.of("clientId", idOf(call(alice, HttpMethod.POST, "/clients",
            Map.of("companyName", "Other", "city", "Lyon", "isFinal", true, "freelanceId", alice.freelanceId()), Map.class)),
            "lines", List.of(audit)), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        call(alice, HttpMethod.PUT, "/invoices/" + first, reduced, Map.class);
        Map<String, Object> issued = call(alice, HttpMethod.POST, "/invoices/" + first + "/issue", null, Map.class).getBody();
        assertThat(issued).containsEntry("status", "ISSUED").containsEntry("dueDate", null).containsEntry("overdue", false);
        assertThat(issued.get("number")).isNotNull().isNotEqualTo(number);
        assertThat(call(alice, HttpMethod.GET, "/invoices/" + invoice, null, Map.class).getBody()).containsEntry("status", "ISSUED");
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + first + "/payment", Map.of("paidOn", LocalDate.now().toString()), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + first + "/credit-note", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(pdf(alice, first)).contains("Avoir", "Avoir sur la facture N° " + number, "-1 200,50 €", "Total TTC")
            .doesNotContain("Échéance", "IBAN", "pénalités");

        // The rest: more than what is left is refused; the remainder cancels the invoice.
        long second = idOf(call(alice, HttpMethod.POST, "/invoices/" + invoice + "/credit-note", null, Map.class));
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + second + "/issue", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        call(alice, HttpMethod.PUT, "/invoices/" + second, Map.of("clientId", aliceClientId, "lines", List.of(training)), Map.class);
        call(alice, HttpMethod.POST, "/invoices/" + second + "/issue", null, Map.class);
        assertThat(call(alice, HttpMethod.GET, "/invoices/" + invoice, null, Map.class).getBody()).containsEntry("status", "CREDITED")
            .containsEntry("overdue", false);
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + invoice + "/payment", Map.of("paidOn", LocalDate.now().toString()), String.class)
            .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + invoice + "/credit-note", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.CONFLICT);
        assertThat(pdf(alice, invoice)).contains("Facture");
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/invoices/by-freelance/" + alice.freelanceId(), null, List.class)
            .getBody()).extracting(item -> item.get("kind")).containsExactlyInAnyOrder("INVOICE", "CREDIT_NOTE", "CREDIT_NOTE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void invoicesAnInternationalClientInItsCurrencyAtTheRateTyped() throws IOException {
        call(alice, HttpMethod.PUT, "/users/billing", Map.of("legalName", "Alice Martin", "legalForm", "EI", "siret", "55210055400012",
            "vatExempt", false, "vatNumber", "FR40552100554", "vatRate", 20, "address", "Paris", "iban", "FR7630006000011234567890189"),
            Map.class);
        Map<String, Object> client = call(alice, HttpMethod.GET, "/clients/" + aliceClientId, null, Map.class).getBody();
        client.put("address", "350 Fifth Avenue, New York");
        call(alice, HttpMethod.PUT, "/clients/" + aliceClientId, client, Map.class);
        Map<String, Object> draft = new HashMap<>(Map.of("clientId", aliceClientId, "language", "EN", "currency", "USD",
            "lines", List.of(Map.of("description", "Architecture review", "quantity", 1, "unitPrice", 1000, "vatRate", 20))));

        // Without a rate to the euro: written, but not issued, and no euro totals yet.
        Map<String, Object> written = call(alice, HttpMethod.POST, "/invoices", draft, Map.class).getBody();
        long id = ((Number) written.get("id")).longValue();
        assertThat(written).containsEntry("currency", "USD").containsEntry("exchangeRate", null).containsEntry("total", 1200.0)
            .containsEntry("totalInEuros", null);
        assertThat(call(alice, HttpMethod.POST, "/invoices/" + id + "/issue", null, String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        draft.put("exchangeRate", 0);
        assertThat(call(alice, HttpMethod.PUT, "/invoices/" + id, draft, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // With the rate of the issue date: the euro totals to the cent, the VAT what the total leaves.
        draft.put("exchangeRate", 0.923456);
        call(alice, HttpMethod.PUT, "/invoices/" + id, draft, Map.class);
        Map<String, Object> issued = call(alice, HttpMethod.POST, "/invoices/" + id + "/issue", null, Map.class).getBody();
        assertThat(issued).containsEntry("status", "ISSUED").containsEntry("currency", "USD").containsEntry("exchangeRate", 0.923456)
            .containsEntry("totalExcludingVatInEuros", 923.46).containsEntry("totalInEuros", 1108.15);
        assertThat(pdf(alice, id)).contains("1,000.00", "1,200.00", "Exchange rate at the issue date: 1 USD = €0.923456.",
            "Equivalent in euros: €923.46 excluding VAT, VAT €184.69, €1,108.15 including VAT.").doesNotContain("€1,000.00");

        // The accounting entries are in euros, each with its amount in dollars.
        int year = LocalDate.now(ZoneId.of("Europe/Paris")).getYear();
        String fec = new String(call(alice, HttpMethod.GET, "/invoices/export/" + year, null, byte[].class).getBody(), StandardCharsets.UTF_8);
        assertThat(fec.lines().filter(line -> line.contains(issued.get("number") + "\t")).toList()).hasSize(3)
            .anySatisfy(line -> assertThat(line).startsWith("VE\t").contains("\t411000\t").contains("\t1108,15\t0,00\t").endsWith("\t1200,00\tUSD"))
            .anySatisfy(line -> assertThat(line).contains("\t706000\t").contains("\t0,00\t923,46\t").endsWith("\t1000,00\tUSD"))
            .anySatisfy(line -> assertThat(line).contains("\t445710\t").contains("\t0,00\t184,69\t").endsWith("\t200,00\tUSD"));
        String register = new String(call(alice, HttpMethod.GET, "/invoices/export/" + year + "?format=REGISTER&language=EN", null,
            byte[].class).getBody(), StandardCharsets.UTF_8);
        assertThat(register).contains(",923.46,184.69,1108.15,").contains(",USD,1200.00");

        // Its credit note is in dollars at the same rate.
        Map<String, Object> note = call(alice, HttpMethod.POST, "/invoices/" + id + "/credit-note", null, Map.class).getBody();
        assertThat(note).containsEntry("currency", "USD").containsEntry("exchangeRate", 0.923456).containsEntry("totalInEuros", 1108.15);
    }

    private String pdf(Account account, long invoice) throws IOException {
        ResponseEntity<byte[]> response = call(account, HttpMethod.GET, "/invoices/" + invoice + "/pdf", null, byte[].class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        try (PDDocument document = Loader.loadPDF(response.getBody())) {
            return new PDFTextStripper().getText(document).replaceAll("[ \\t]+", " ");
        }
    }
}
