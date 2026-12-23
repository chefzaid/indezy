package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.CashflowDtos;
import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.PurchaseOrder;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.LegalForm;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.PurchaseOrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end 12-Month Rolling Cashflow, Tax Provisioning & What-If Runway Simulator integration test. */
class CashflowIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private PurchaseOrderRepository purchaseOrders;

    @Autowired
    private InvoiceRepository invoices;

    @Test
    void forecastsInvoicesMissionsPoCeilingsTaxReserveAndWhatIfSimulation() {
        // Configure Alice as SASU charging 20% VAT
        Freelance f = freelances.findById(alice.freelanceId()).orElseThrow();
        BillingIdentity billing = new BillingIdentity();
        billing.setLegalForm(LegalForm.SASU);
        billing.setVatExempt(false);
        billing.setVatRate(20.0);
        f.setBilling(billing);
        freelances.save(f);

        Client client = new Client();
        client.setFreelance(f);
        client.setCompanyName("Acme Bank");
        client.setCity("Paris");
        client.setIsFinal(true);
        client = clients.save(client);

        // Active WON REGIE mission with a tight PO ceiling of 25,000 EUR
        Project regie = new Project();
        regie.setFreelance(f);
        regie.setClient(client);
        regie.setRole("Principal Architect");
        regie.setDailyRate(700);
        regie.setPricingKind(OfferPricingKind.REGIE);
        regie.setStatus(ProjectStatus.WON);
        regie = projects.save(regie);

        PurchaseOrder po = new PurchaseOrder();
        po.setProject(regie);
        po.setNumber("PO-2026-01");
        po.setAmountCeiling(new BigDecimal("25000.00"));
        purchaseOrders.save(po);

        // Active WON FORFAIT mission (must NOT be daily-rate extrapolated)
        Project forfait = new Project();
        forfait.setFreelance(f);
        forfait.setClient(client);
        forfait.setRole("Fixed Audit");
        forfait.setPricingKind(OfferPricingKind.FORFAIT);
        forfait.setDailyRate(0);
        forfait.setFixedBudget(12000);
        forfait.setStatus(ProjectStatus.WON);
        projects.save(forfait);

        // Unpaid SENT invoice of 10,000 HT + 2,000 VAT = 12,000 TTC
        Invoice inv = new Invoice();
        inv.setFreelanceId(alice.freelanceId());
        inv.setClientId(client.getId());
        inv.setProjectId(regie.getId());
        inv.setNumber("F2026-0001");
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setIssueDate(LocalDate.now().minusDays(10));
        inv.setDueDate(LocalDate.now().plusDays(20));
        inv.setLines(List.of(new InvoiceLine("Consulting", BigDecimal.TEN, new BigDecimal("1000"), new BigDecimal("20"))));
        invoices.save(inv);

        ResponseEntity<CashflowDtos.CashflowForecast> forecastRes = call(alice, HttpMethod.GET,
            "/finance/cashflow?months=12&startingBalance=20000", null, CashflowDtos.CashflowForecast.class);
        assertThat(forecastRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        CashflowDtos.CashflowForecast forecast = forecastRes.getBody();
        assertThat(forecast).isNotNull();
        assertThat(forecast.timeline()).hasSize(12);
        assertThat(forecast.vatExempt()).isFalse();
        assertThat(forecast.taxReserve().vatCollectedPending()).isEqualByComparingTo("2000.00");
        assertThat(forecast.taxReserve().safeToPayYourself()).isLessThan(new BigDecimal("20000.00"));
        // Remaining PO is 25,000 - 10,000 = 15,000 HT => max projected TTC across timeline <= 18,000 EUR
        BigDecimal totalProjected = forecast.timeline().stream()
            .map(CashflowDtos.CashflowMonth::projectedBillingIn)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(totalProjected).isPositive().isLessThanOrEqualTo(new BigDecimal("18000.01"));

        // What-if simulation with monthly draw & bench weeks lowers end balance
        CashflowDtos.SimulationRequest simReq = new CashflowDtos.SimulationRequest(
            new BigDecimal("20000"), 12, null, 0, 4, 2, new BigDecimal("3000"), null, new BigDecimal("4000"));
        ResponseEntity<CashflowDtos.SimulationResponse> simRes = call(alice, HttpMethod.POST,
            "/finance/cashflow/simulate", simReq, CashflowDtos.SimulationResponse.class);
        assertThat(simRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(simRes.getBody()).isNotNull();
        assertThat(simRes.getBody().endBalanceDelta()).isNegative();

        // Bob (Portage / default VAT-exempt) sees zero VAT reserve and zero of Alice's invoices
        Freelance bobF = freelances.findById(bob.freelanceId()).orElseThrow();
        BillingIdentity bobBilling = new BillingIdentity();
        bobBilling.setLegalForm(LegalForm.PORTAGE);
        bobF.setBilling(bobBilling);
        freelances.save(bobF);

        ResponseEntity<CashflowDtos.CashflowForecast> bobForecast = call(bob, HttpMethod.GET,
            "/finance/cashflow?months=12&startingBalance=10000", null, CashflowDtos.CashflowForecast.class);
        assertThat(bobForecast.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bobForecast.getBody()).isNotNull();
        assertThat(bobForecast.getBody().vatExempt()).isTrue();
        assertThat(bobForecast.getBody().taxReserve().netVatReserve()).isEqualByComparingTo("0.00");
        assertThat(bobForecast.getBody().taxReserve().safeToPayYourself()).isEqualByComparingTo("10000.00");
    }
}
