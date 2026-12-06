package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.service.ExpenseService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A workspace's expenses and what they change in its net income by its status, over HTTP. */
class ExpenseIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private ExpenseService expenseService;

    /** A year no calendar reaches is refused as such, not as an error of the server reckoning its dates. */
    @Test
    void refusesAYearOutOfReach() {
        for (String path : List.of("/expenses?year=2000000000", "/expenses/summary/2000000000", "/invoices/ceilings?year=2000000000",
                "/invoices/contributions?year=-5", "/projects/export/csv/" + alice.freelanceId() + "?year=2000000000",
                "/commute/kilometres/" + alice.freelanceId() + "/2000000000")) {
            assertThat(call(alice, HttpMethod.GET, path, null, String.class).getStatusCode().value()).as(path).isEqualTo(400);
        }
        assertThat(call(alice, HttpMethod.GET, "/expenses?year=2026", null, String.class).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordsExpensesAndCountsThemAsTheStatusDoes() {
        long mission = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java lead", "dailyRate", 600, "status", "WON",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class));
        Map<String, Object> train = new HashMap<>(Map.of("spentOn", "2026-03-12", "label", " Train to Lyon ", "category", "TRAVEL",
            "amount", 120, "vat", 20, "projectId", mission, "receiptId", receipt(alice)));
        // Written without a label, as the month and the category now organize them.
        Map<String, Object> laptop = Map.of("spentOn", "2026-03-02", "label", " ", "category", "EQUIPMENT", "amount", 1200, "vat", 200,
            "receiptId", receipt(alice));
        Map<String, Object> created = call(alice, HttpMethod.POST, "/expenses", train, Map.class).getBody();
        long trainId = ((Number) created.get("id")).longValue();
        assertThat(created).containsEntry("label", "Train to Lyon").containsEntry("amount", 120.0).containsEntry("projectRole", "Java lead");
        call(alice, HttpMethod.POST, "/expenses", laptop, Map.class);
        // One of the categories added since the first seven, in a schema whose check constraint predates it.
        assertThat(call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2025-12-30", "category", "TELEWORK", "amount", 40,
            "receiptId", receipt(alice)), Map.class)
            .getBody()).containsEntry("category", "TELEWORK");

        // More VAT than the amount, or a mission of another workspace, is refused; Bob sees nothing of Alice's.
        Map<String, Object> wrong = new HashMap<>(train);
        wrong.put("vat", 500);
        wrong.put("receiptId", receipt(alice));
        assertThat(call(alice, HttpMethod.POST, "/expenses", wrong, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        long bobClient = idOf(call(bob, HttpMethod.POST, "/clients", Map.of("companyName", "Bob Corp", "city", "Lyon", "isFinal", true,
            "freelanceId", bob.freelanceId()), Map.class));
        long bobMission = idOf(call(bob, HttpMethod.POST, "/projects", Map.of("role", "Audit", "dailyRate", 500, "status", "WON",
            "clientId", bobClient, "freelanceId", bob.freelanceId()), Map.class));
        wrong.put("vat", 20);
        wrong.put("projectId", bobMission);
        assertThat(call(alice, HttpMethod.POST, "/expenses", wrong, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.GET, "/expenses", null, List.class).getBody()).isEmpty();
        assertThat(call(bob, HttpMethod.PUT, "/expenses/" + trainId, train, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.DELETE, "/expenses/" + trainId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // The year's list, the latest first.
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/expenses?year=2026", null, List.class).getBody())
            .extracting(expense -> expense.get("label")).containsExactly("Train to Lyon", null);
        assertThat(call(alice, HttpMethod.GET, "/expenses", null, List.class).getBody()).hasSize(3);

        // No status yet: only recorded, at their full cost.
        Map<String, Object> summary = call(alice, HttpMethod.GET, "/expenses/summary/2026", null, Map.class).getBody();
        assertThat(summary).containsEntry("treatment", "RECORDED").containsEntry("total", 1320.0).containsEntry("vat", 220.0)
            .containsEntry("deductible", 0.0).containsEntry("netCost", 1320.0).containsEntry("reversionRate", 55.0);
        assertThat((List<Number>) summary.get("months")).hasSize(12).element(2).isEqualTo(1320.0);
        assertThat((Map<String, Object>) summary.get("byCategory")).containsEntry("TRAVEL", 120.0).containsEntry("EQUIPMENT", 1200.0);

        // A micro-entreprise: not deductible, the VAT not recovered.
        Map<String, Object> billing = new HashMap<>(Map.of("legalName", "Alice Martin", "legalForm", "MICRO_ENTREPRISE", "vatExempt", true));
        call(alice, HttpMethod.PUT, "/users/billing", billing, Map.class);
        assertThat(call(alice, HttpMethod.GET, "/expenses/summary/2026", null, Map.class).getBody()).containsEntry("treatment", "FLAT_ALLOWANCE")
            .containsEntry("deductible", 0.0).containsEntry("netCost", 1320.0);

        // A SASU charging VAT: the VAT recovered, the rest lowers the profit, costing the reversion rate's share.
        jdbcTemplate.update("UPDATE freelances SET reversion_share = 60 WHERE id = ?", alice.freelanceId());
        billing.put("legalForm", "SASU");
        billing.put("vatExempt", false);
        call(alice, HttpMethod.PUT, "/users/billing", billing, Map.class);
        assertThat(call(alice, HttpMethod.GET, "/expenses/summary/2026", null, Map.class).getBody()).containsEntry("treatment", "DEDUCTIBLE")
            .containsEntry("deductible", 1100.0).containsEntry("netCost", 660.0).containsEntry("reversionRate", 60.0);

        // In portage, reimbursed out of the turnover before charges.
        billing.put("legalForm", "PORTAGE");
        billing.put("vatExempt", true);
        call(alice, HttpMethod.PUT, "/users/billing", billing, Map.class);
        assertThat(call(alice, HttpMethod.GET, "/expenses/summary/2026", null, Map.class).getBody()).containsEntry("treatment", "REIMBURSED")
            .containsEntry("deductible", 1320.0).containsEntry("netCost", 792.0);

        // With a French rate, the VAT follows from the amount, whatever VAT is sent; another rate is refused.
        Map<String, Object> hotel = new HashMap<>(Map.of("spentOn", "2025-11-04", "category", "ACCOMMODATION", "amount", 84, "vat", 50,
            "vatRate", 10, "receiptId", receipt(alice)));
        assertThat(call(alice, HttpMethod.POST, "/expenses", hotel, Map.class).getBody()).containsEntry("vat", 7.64)
            .containsEntry("vatRate", 10.0);
        hotel.put("vatRate", 7);
        assertThat(call(alice, HttpMethod.POST, "/expenses", hotel, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        hotel.put("vatRate", 25);
        assertThat(call(alice, HttpMethod.POST, "/expenses", hotel, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Changed, then deleted; the mission's deletion keeps the expense.
        train.put("amount", 150);
        train.put("projectId", null);
        train.put("vatRate", 5.5);
        assertThat(call(alice, HttpMethod.PUT, "/expenses/" + trainId, train, Map.class).getBody()).containsEntry("amount", 150.0)
            .containsEntry("projectId", null).containsEntry("vat", 7.82).containsEntry("vatRate", 5.5);
        train.remove("vatRate");
        assertThat(call(alice, HttpMethod.PUT, "/expenses/" + trainId, train, Map.class).getBody()).containsEntry("vat", 20.0)
            .containsEntry("vatRate", null);
        call(alice, HttpMethod.DELETE, "/projects/" + mission, null, String.class);
        assertThat(call(alice, HttpMethod.DELETE, "/expenses/" + trainId, null, String.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(alice, HttpMethod.GET, "/expenses?year=2026", null, List.class).getBody()).hasSize(1);
    }

    /**
     * Every expense but a mileage allowance holds its receipt, a PDF or an image uploaded first and read back as it was;
     * another workspace neither reads nor takes it, one expense's is not another's, and a receipt replaced, an expense
     * deleted or a receipt no expense took for a day goes.
     */
    @Test
    @SuppressWarnings("unchecked")
    void keepsEachExpensesReceipt() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};
        Map<String, Object> uploaded = uploadReceipt(alice, "C:\\scans\\ticket.png", png, Map.class).getBody();
        assertThat(uploaded).containsEntry("fileName", "ticket.png").containsEntry("contentType", "image/png").containsEntry("sizeBytes", 12);
        long ticket = ((Number) uploaded.get("id")).longValue();
        assertThat(uploadReceipt(alice, "notes.txt", "Train".getBytes(), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(uploadReceipt(alice, "empty.pdf", new byte[0], String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // None but for a mileage allowance; Bob takes none of Alice's.
        Map<String, Object> train = new HashMap<>(Map.of("spentOn", "2026-04-02", "category", "TRAIN", "amount", 84, "vatRate", 10));
        assertThat(call(alice, HttpMethod.POST, "/expenses", train, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-04-03", "category", "MILEAGE", "amount", 30), Map.class)
            .getBody()).containsEntry("receipt", null);
        train.put("receiptId", ticket);
        assertThat(call(bob, HttpMethod.POST, "/expenses", train, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(bob, HttpMethod.GET, "/expenses/receipts/" + ticket + "/content", null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
        Map<String, Object> created = call(alice, HttpMethod.POST, "/expenses", train, Map.class).getBody();
        long trainId = ((Number) created.get("id")).longValue();
        assertThat((Map<String, Object>) created.get("receipt")).containsEntry("id", (int) ticket).containsEntry("fileName", "ticket.png");
        assertThat((List<Map<String, Object>>) call(alice, HttpMethod.GET, "/expenses?year=2026", null, List.class).getBody())
            .extracting(expense -> expense.get("receipt") == null ? null : ((Map<String, Object>) expense.get("receipt")).get("fileName"))
            .containsExactlyInAnyOrder("ticket.png", null);
        var content = call(alice, HttpMethod.GET, "/expenses/receipts/" + ticket + "/content", null, byte[].class);
        assertThat(content.getBody()).isEqualTo(png);
        assertThat(content.getHeaders().getContentType()).hasToString("image/png");

        // Taken, it is no other expense's; replaced, the first goes; deleted with its expense.
        Map<String, Object> other = new HashMap<>(train);
        other.put("spentOn", "2026-04-05");
        assertThat(call(alice, HttpMethod.POST, "/expenses", other, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        long scan = receipt(alice);
        train.put("receiptId", scan);
        assertThat((Map<String, Object>) call(alice, HttpMethod.PUT, "/expenses/" + trainId, train, Map.class).getBody().get("receipt"))
            .containsEntry("id", (int) scan);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expense_receipts WHERE id = ?", Integer.class, ticket)).isZero();
        call(alice, HttpMethod.DELETE, "/expenses/" + trainId, null, String.class);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expense_receipts WHERE id = ?", Integer.class, scan)).isZero();

        // Twenty waiting at most; those no expense took for a day go at night.
        for (int index = 0; index < 20; index++) {
            receipt(alice);
        }
        assertThat(uploadReceipt(alice, "one-more.pdf", "%PDF-1.4".getBytes(), String.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        jdbcTemplate.update("UPDATE expense_receipts SET created_at = created_at - INTERVAL '2' DAY WHERE freelance_id = ?", alice.freelanceId());
        expenseService.dropUnattachedReceipts();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expense_receipts WHERE freelance_id = ?", Integer.class,
            alice.freelanceId())).isZero();
    }

    /** A mileage allowance written by its distance is priced from the kilometre scale for the profile's car, over the year. */
    @Test
    void pricesMileageAllowancesFromTheKilometreScale() {
        // No car in the profile: the scale cannot be applied.
        Map<String, Object> march = new HashMap<>(Map.of("spentOn", "2026-03-02", "category", "MILEAGE", "distanceKm", 4000));
        assertThat(call(alice, HttpMethod.POST, "/expenses", march, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("vehicleHorsepower", 5), Map.class);

        // 5 CV: 0.636 € a kilometre up to 5,000 km, the amount typed ignored; no VAT, no receipt.
        march.put("amount", 1);
        Map<String, Object> written = call(alice, HttpMethod.POST, "/expenses", march, Map.class).getBody();
        assertThat(written).containsEntry("amount", 2544.0).containsEntry("vat", 0.0).containsEntry("vatRate", 0.0)
            .containsEntry("distanceKm", 4000).containsEntry("vehicleHorsepower", 5).containsEntry("vehicleElectric", false);
        long marchId = ((Number) written.get("id")).longValue();
        // Past 5,000 km in the year, d × 0.357 + 1,395 for the whole distance: 3,537 € for 6,000 km, 993 € for these 2,000.
        Map<String, Object> april = new HashMap<>(Map.of("spentOn", "2026-04-01", "category", "MILEAGE", "distanceKm", 2000));
        long aprilId = idOf(call(alice, HttpMethod.POST, "/expenses", april, Map.class));
        assertThat(amounts(2026)).containsEntry(marchId, 2544.0).containsEntry(aprilId, 993.0);

        // One driven before them takes the first kilometres, the others following: 3,894 € for the year's 7,000 km.
        long januaryId = idOf(call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-01-15", "category", "MILEAGE",
            "distanceKm", 1000), Map.class));
        assertThat(amounts(2026)).containsExactlyInAnyOrderEntriesOf(Map.of(januaryId, 636.0, marchId, 2544.0, aprilId, 714.0));

        // Moved to the next year, it starts that year's distance; deleted, the others take its kilometres.
        april.put("spentOn", "2027-01-10");
        assertThat(call(alice, HttpMethod.PUT, "/expenses/" + aprilId, april, Map.class).getBody()).containsEntry("amount", 1272.0);
        call(alice, HttpMethod.DELETE, "/expenses/" + januaryId, null, String.class);
        assertThat(amounts(2026)).containsExactlyInAnyOrderEntriesOf(Map.of(marchId, 2544.0));

        // An electric car's distance counts apart, 20 % more; an allowance typed without its distance keeps its amount.
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("vehicleHorsepower", 5, "vehicleElectric", true), Map.class);
        long electricId = idOf(call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-05-04", "category", "MILEAGE",
            "distanceKm", 100), Map.class));
        long typedId = idOf(call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-05-05", "category", "MILEAGE",
            "amount", 42.5), Map.class));
        assertThat(amounts(2026)).containsExactlyInAnyOrderEntriesOf(Map.of(marchId, 2544.0, electricId, 76.32, typedId, 42.5));

        // Any other expense needs its amount, a distance or not.
        assertThat(call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-05-06", "category", "TAXI", "distanceKm", 12,
            "receiptId", receipt(alice)), String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        // Another workspace's allowances are its own.
        assertThat(amounts(bob, 2026)).isEmpty();
    }

    /** A motorcycle's or a moped's allowances follow their own scales, by 3,000 and 6,000 km, each vehicle's distance apart. */
    @Test
    void pricesTheTwoWheelersMileageAllowances() {
        // A motorcycle of 4 CV, 3 to 5 CV: d × 0.468 up to 3,000 km, then d × 0.082 + 1,158 (1,486 € for 4,000 km).
        call(bob, HttpMethod.PUT, "/users/preferences", Map.of("vehicleType", "MOTORCYCLE", "vehicleHorsepower", 4), Map.class);
        Map<String, Object> first = call(bob, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-03-02", "category", "MILEAGE",
            "distanceKm", 2000), Map.class).getBody();
        assertThat(first).containsEntry("amount", 936.0).containsEntry("vehicleType", "MOTORCYCLE").containsEntry("vehicleHorsepower", 5);
        long firstId = ((Number) first.get("id")).longValue();
        long secondId = idOf(call(bob, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-04-02", "category", "MILEAGE",
            "distanceKm", 2000), Map.class));
        // A moped needs no horsepower; its distance counts apart from the motorcycle's: 1,000 × 0.315.
        call(bob, HttpMethod.PUT, "/users/preferences", Map.of("vehicleType", "MOPED"), Map.class);
        Map<String, Object> moped = call(bob, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-05-02", "category", "MILEAGE",
            "distanceKm", 1000), Map.class).getBody();
        assertThat(moped).containsEntry("vehicleType", "MOPED").containsEntry("vehicleHorsepower", null);
        assertThat(amounts(bob, 2026)).containsExactlyInAnyOrderEntriesOf(Map.of(firstId, 936.0, secondId, 550.0,
            ((Number) moped.get("id")).longValue(), 315.0));
        // A car's allowance reads as one.
        call(bob, HttpMethod.PUT, "/users/preferences", Map.of("vehicleType", "CAR", "vehicleHorsepower", 5), Map.class);
        assertThat(call(bob, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-06-02", "category", "MILEAGE", "distanceKm", 100),
            Map.class).getBody()).containsEntry("amount", 63.6).containsEntry("vehicleType", "CAR");
    }

    private Map<Long, Double> amounts(int year) {
        return amounts(alice, year);
    }

    @SuppressWarnings("unchecked")
    private Map<Long, Double> amounts(Account account, int year) {
        Map<Long, Double> amounts = new HashMap<>();
        for (Map<String, Object> expense : (List<Map<String, Object>>) call(account, HttpMethod.GET, "/expenses?year=" + year, null, List.class).getBody()) {
            amounts.put(((Number) expense.get("id")).longValue(), ((Number) expense.get("amount")).doubleValue());
        }
        return amounts;
    }

    /**
     * A month's expense report: its expenses in the order they were spent, their totals, the mission's alone when asked,
     * each receipt after them under its expense's number, one that cannot be read said so; another workspace's mission refused.
     */
    @Test
    void writesAMonthsExpenseReportWithItsReceipts() throws IOException {
        call(alice, HttpMethod.PUT, "/users/preferences", Map.of("vehicleHorsepower", 5), Map.class);
        long mission = idOf(call(alice, HttpMethod.POST, "/projects", Map.of("role", "Java lead", "dailyRate", 600, "status", "WON",
            "clientId", aliceClientId, "freelanceId", alice.freelanceId()), Map.class));
        long twoPages = ((Number) uploadReceipt(alice, "train.pdf", pdf(2), Map.class).getBody().get("id")).longValue();
        long photo = ((Number) uploadReceipt(alice, "hotel.png", png(), Map.class).getBody().get("id")).longValue();
        call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-03-12", "category", "TRAIN", "amount", 120, "vat", 20,
            "projectId", mission, "rebillable", true, "receiptId", twoPages), Map.class);
        call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-03-05", "category", "ACCOMMODATION", "amount", 110, "vat", 10,
            "notes", "Hôtel de la gare", "receiptId", photo), Map.class);
        // A receipt PDFBox cannot open: a page says so rather than failing the report.
        call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-03-20", "category", "MEALS", "amount", 30, "vat", 0,
            "receiptId", receipt(alice)), Map.class);
        call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-03-25", "category", "MILEAGE", "distanceKm", 100), Map.class);
        call(alice, HttpMethod.POST, "/expenses", Map.of("spentOn", "2026-04-01", "category", "MEALS", "amount", 15, "vat", 0,
            "receiptId", receipt(alice)), Map.class);

        var response = call(alice, HttpMethod.GET, "/expenses/report/2026/3", null, byte[].class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("note-de-frais-2026-03.pdf");
        try (PDDocument report = Loader.loadPDF(response.getBody())) {
            // The report's page, then the receipts in the expenses' order: the hotel's photo, the train's two pages, the unreadable one.
            assertThat(report.getNumberOfPages()).isEqualTo(5);
            String first = text(report, 1, 1);
            assertThat(first).contains("Note de frais", "Mars 2026", "Hébergement", "Hôtel de la gare", "Train", "à refacturer", "mission Java lead",
                "100 km, 5 CV", "Indemnités kilométriques", "Total TTC", "323,60", "293,60", "30,00", "dont à refacturer au client", "63,60")
                .doesNotContain("15,00");
            assertThat(first.indexOf("Hébergement")).isLessThan(first.indexOf("Train"));
            assertThat(text(report, 2, 2)).contains("Justificatif n° 1 · 05/03/2026 · Hébergement");
            assertThat(text(report, 3, 3)).contains("Justificatif n° 2 · 12/03/2026 · Train");
            assertThat(text(report, 5, 5)).contains("Justificatif n° 3", "n'a pas pu être joint");
        }

        // The mission's expenses alone, in English.
        try (PDDocument report = Loader.loadPDF(call(alice, HttpMethod.GET, "/expenses/report/2026/3?language=EN&projectId=" + mission, null,
            byte[].class).getBody())) {
            assertThat(report.getNumberOfPages()).isEqualTo(3);
            assertThat(text(report, 1, 1)).contains("Expense report", "March 2026", "Java lead", "Total incl. VAT", "120.00")
                .doesNotContain("Accommodation");
            assertThat(text(report, 2, 2)).contains("Receipt no. 1");
        }
        assertThat(call(bob, HttpMethod.GET, "/expenses/report/2026/3?projectId=" + mission, null, String.class).getStatusCode())
            .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        try (PDDocument report = Loader.loadPDF(call(bob, HttpMethod.GET, "/expenses/report/2026/3", null, byte[].class).getBody())) {
            assertThat(text(report, 1, 1)).contains("Aucune dépense ce mois-ci.").doesNotContain("Hôtel");
        }
        assertThat(call(alice, HttpMethod.GET, "/expenses/report/2026/13", null, String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private static String text(PDDocument document, int from, int to) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(from);
        stripper.setEndPage(to);
        return stripper.getText(document);
    }

    private static byte[] pdf(int pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (int index = 0; index < pages; index++) {
                document.addPage(new PDPage());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(40, 60, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }
}
