package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pure monthly Déclaration Européenne de Services (DES) aggregator for intra-EU reverse-charge invoices. */
final class InvoiceDesCalculator {

    private InvoiceDesCalculator() {
    }

    static InvoiceDtos.DesSummary summarize(List<Invoice> workspaceInvoices, int year, int month) {
        YearMonth ym = YearMonth.of(year, month);
        LocalDate dueOn = TaxCalendarService.tenthWorkingDay(ym.plusMonths(1));
        Map<String, Object[]> byBuyerVat = new LinkedHashMap<>();
        for (Invoice inv : workspaceInvoices) {
            // Keep CREDITED originals so same-month credit notes net to 0 and cross-month originals stay declared in their issue month.
            if (inv.getStatus() == InvoiceStatus.DRAFT) {
                continue;
            }
            if (inv.getVatTreatment() != VatTreatment.EU_REVERSE_CHARGE || inv.getIssueDate() == null) {
                continue;
            }
            if (!YearMonth.from(inv.getIssueDate()).equals(ym)) {
                continue;
            }
            String vatNum = inv.getBuyer() != null && inv.getBuyer().getVatNumber() != null && !inv.getBuyer().getVatNumber().isBlank() ?
                inv.getBuyer().getVatNumber().strip().toUpperCase(Locale.ROOT) : "UNKNOWN";
            String buyerName = inv.getBuyer() != null && inv.getBuyer().getName() != null ? inv.getBuyer().getName() : "";
            String country = !"UNKNOWN".equals(vatNum) && vatNum.length() >= 2 ? vatNum.substring(0, 2) : "EU";
            BigDecimal eur = inEuros(inv, InvoiceTotals.of(inv.getLines()).excludingVat());
            if (inv.isCreditNote()) {
                eur = eur.negate();
            }
            byBuyerVat.merge(vatNum, new Object[]{buyerName, country, eur, 1}, (a, b) -> new Object[]{
                a[0], a[1], ((BigDecimal) a[2]).add((BigDecimal) b[2]), (Integer) a[3] + (Integer) b[3]
            });
        }
        List<InvoiceDtos.DesLine> lines = byBuyerVat.entrySet().stream()
            .map(e -> new InvoiceDtos.DesLine(
                (String) e.getValue()[0],
                e.getKey(),
                (String) e.getValue()[1],
                ((BigDecimal) e.getValue()[2]).setScale(2, RoundingMode.HALF_UP),
                (Integer) e.getValue()[3]))
            .filter(l -> l.amountEur().signum() != 0)
            .toList();
        BigDecimal totalEur = lines.stream().map(InvoiceDtos.DesLine::amountEur)
            .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        return new InvoiceDtos.DesSummary(year, month, dueOn, lines, totalEur);
    }

    static BigDecimal inEuros(Invoice invoice, BigDecimal amount) {
        return invoice.getCurrency() == InvoiceCurrency.EUR || invoice.getExchangeRate() == null ? amount :
            InvoiceTotals.euros(amount, invoice.getExchangeRate());
    }
}
