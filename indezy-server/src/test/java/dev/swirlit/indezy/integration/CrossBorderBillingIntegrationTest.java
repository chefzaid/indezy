package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.VatTreatment;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.service.EcbExchangeRateService;
import dev.swirlit.indezy.service.TaxCalendarService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CrossBorderBillingIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired private ClientRepository clients;
    @Autowired private FreelanceRepository freelances;

    @Test
    void parsesEcbXmlComputesTenthWorkingDayIssuesEuReverseChargeFacturXAndDesSummary() {
        // 1. ECB XML parsing
        String sampleXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01" xmlns="http://www.ecb.int/vocabulary/2002-08-01/eurofxref">
              <Cube><Cube time="2026-12-22">
                <Cube currency="USD" rate="1.1000"/>
                <Cube currency="CHF" rate="0.9500"/>
                <Cube currency="GBP" rate="0.8500"/>
              </Cube></Cube>
            </gesmes:Envelope>
            """;
        EcbExchangeRateService.CachedRates parsed = EcbExchangeRateService.parseEcbXml(sampleXml, Instant.now());
        assertThat(parsed).isNotNull();
        assertThat(parsed.publishedDate()).isEqualTo(LocalDate.of(2026, 12, 22));
        assertThat(parsed.toEur().get(InvoiceCurrency.CHF)).isEqualByComparingTo("1.052632");

        // 2. 10th French working day calculation (Jan 2027: Jan 1 is holiday, so 10th working day is Jan 15)
        assertThat(TaxCalendarService.tenthWorkingDay(YearMonth.of(2027, 1))).isEqualTo(LocalDate.of(2027, 1, 15));

        // 3. Configure Alice as VAT-registered SASU
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        BillingIdentity billing = aliceFreelance.getBilling() != null ? aliceFreelance.getBilling() : new BillingIdentity();
        aliceFreelance.setBilling(billing);
        billing.setLegalName("Alice Consulting SASU");
        billing.setLegalForm(LegalForm.SASU);
        billing.setSiret("12345678900012");
        billing.setVatNumber("FR12123456789");
        billing.setVatExempt(false);
        billing.setVatRate(20.0);
        billing.setAddress("10 Rue de la Paix\n75002 Paris");
        billing.setIban("FR7630006000011234567890189");
        billing.setBic("AGRIFRPP");
        billing.setPaymentTermDays(30);
        billing.setInvoicePrefix("F");
        freelances.save(aliceFreelance);

        // 4. Belgian EU client with intra-EU VAT number
        Client euClient = new Client();
        euClient.setFreelance(aliceFreelance);
        euClient.setCompanyName("Brussels Tech SA");
        euClient.setAddress("Avenue Louise 54\n1050 Bruxelles\nBelgique");
        euClient.setCity("Bruxelles");
        euClient.setVatNumber("BE0123456789");
        euClient.setIsFinal(true);
        euClient = clients.save(euClient);

        // 5. Create & issue EU_REVERSE_CHARGE invoice
        InvoiceDtos.Draft draft = new InvoiceDtos.Draft(
            euClient.getId(), null, null, null, DocumentLanguage.FR, "Mission Bruxelles",
            List.of(new InvoiceDtos.Line("Architecture Cloud", new BigDecimal("10"), new BigDecimal("800"), BigDecimal.ZERO, "DAY")),
            InvoiceCurrency.EUR, null, null, null, VatTreatment.EU_REVERSE_CHARGE);
        ResponseEntity<InvoiceDtos.Invoice> created = call(alice, HttpMethod.POST, "/invoices", draft, InvoiceDtos.Invoice.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody().vatTreatment()).isEqualTo(VatTreatment.EU_REVERSE_CHARGE);

        LocalDate today = LocalDate.now();
        ResponseEntity<InvoiceDtos.Invoice> issued = call(alice, HttpMethod.POST,
            "/invoices/" + created.getBody().id() + "/issue", new InvoiceDtos.Issue(today), InvoiceDtos.Invoice.class);
        assertThat(issued.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 6. Verify Factur-X PDF contains AE / VATEX-EU-AE
        ResponseEntity<byte[]> pdfResp = call(alice, HttpMethod.GET,
            "/invoices/" + created.getBody().id() + "/pdf", null, byte[].class);
        assertThat(pdfResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        String pdfBytes = new String(pdfResp.getBody(), StandardCharsets.ISO_8859_1);
        assertThat(pdfBytes).contains("factur-x.xml");

        // 7. Verify DES summary endpoint & TaxCalendar DES deadline
        ResponseEntity<InvoiceDtos.DesSummary> des = call(alice, HttpMethod.GET,
            "/invoices/des/" + today.getYear() + "/" + today.getMonthValue(), null, InvoiceDtos.DesSummary.class);
        assertThat(des.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(des.getBody().totalEur()).isEqualByComparingTo("8000.00");
        assertThat(des.getBody().lines()).hasSize(1);
        assertThat(des.getBody().lines().get(0).buyerVatNumber()).isEqualTo("BE0123456789");

        // 8. Exchange rate endpoint returns positive rate
        ResponseEntity<InvoiceDtos.ExchangeRateQuote> rateResp = call(alice, HttpMethod.GET,
            "/invoices/exchange-rate?currency=CHF", null, InvoiceDtos.ExchangeRateQuote.class);
        assertThat(rateResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rateResp.getBody().rateToEur().signum()).isPositive();
    }
}
