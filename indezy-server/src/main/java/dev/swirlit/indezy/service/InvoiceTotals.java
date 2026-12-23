package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** An invoice's amounts: each line's price rounded to the cent, VAT per line, then summed. */
public record InvoiceTotals(BigDecimal excludingVat, BigDecimal vat, BigDecimal total) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public static InvoiceTotals of(List<InvoiceLine> lines) {
        BigDecimal excluding = BigDecimal.ZERO.setScale(2);
        BigDecimal vat = BigDecimal.ZERO.setScale(2);
        for (InvoiceLine line : lines) {
            BigDecimal amount = lineAmount(line);
            excluding = excluding.add(amount);
            vat = vat.add(amount.multiply(line.getVatRate()).divide(HUNDRED, 2, RoundingMode.HALF_UP));
        }
        return new InvoiceTotals(excluding, vat, excluding.add(vat));
    }

    /**
     * The invoice's amounts in euros: as they are for an invoice in euros, otherwise its totals at its rate to the cent,
     * the VAT being what the total leaves over the amount before VAT so that the three still add up; null while an
     * invoice in another currency has no rate.
     */
    public static InvoiceTotals inEuros(Invoice invoice) {
        InvoiceTotals totals = of(invoice.getLines());
        if (invoice.getCurrency() == InvoiceCurrency.EUR) {
            return totals;
        }
        if (invoice.getExchangeRate() == null) {
            return null;
        }
        BigDecimal excluding = euros(totals.excludingVat(), invoice.getExchangeRate());
        BigDecimal total = euros(totals.total(), invoice.getExchangeRate());
        return new InvoiceTotals(excluding, total.subtract(excluding), total);
    }

    /** An amount of the invoice's currency in euros, to the cent. */
    public static BigDecimal euros(BigDecimal amount, BigDecimal rate) {
        return amount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * A deposit of {@code percent} on these lines, before VAT and by VAT rate, each to the cent: the lines of its deposit
     * invoice, whose total the quote announces.
     */
    public static Map<BigDecimal, BigDecimal> deposit(List<InvoiceLine> lines, int percent) {
        BigDecimal share = BigDecimal.valueOf(percent).divide(HUNDRED);
        Map<BigDecimal, BigDecimal> byRate = lines.stream().collect(Collectors.groupingBy(InvoiceLine::getVatRate, TreeMap::new,
            Collectors.reducing(BigDecimal.ZERO, InvoiceTotals::lineAmount, BigDecimal::add)));
        byRate.replaceAll((rate, amount) -> amount.multiply(share).setScale(2, RoundingMode.HALF_UP));
        return byRate;
    }

    /** What the deposit invoice of {@code percent} on these lines comes to, VAT included ({@link #deposit}). */
    public static BigDecimal depositTotal(List<InvoiceLine> lines, int percent) {
        return deposit(lines, percent).entrySet().stream()
            .map(rate -> rate.getValue().add(rate.getValue().multiply(rate.getKey()).divide(HUNDRED, 2, RoundingMode.HALF_UP)))
            .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    /** Base excluding VAT and VAT amount for one VAT rate. */
    public record RateBreakdown(BigDecimal excludingVat, BigDecimal vat) {
    }

    /** Breakdown of base excluding VAT and VAT amount grouped by distinct VAT rate (ascending). */
    public static Map<BigDecimal, RateBreakdown> vatByRate(List<InvoiceLine> lines) {
        Map<BigDecimal, BigDecimal> bases = new TreeMap<>();
        Map<BigDecimal, BigDecimal> vats = new TreeMap<>();
        for (InvoiceLine line : lines) {
            BigDecimal rate = line.getVatRate().setScale(2, RoundingMode.HALF_UP);
            BigDecimal amount = lineAmount(line);
            bases.merge(rate, amount, BigDecimal::add);
            vats.merge(rate, amount.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP), BigDecimal::add);
        }
        Map<BigDecimal, RateBreakdown> result = new TreeMap<>();
        bases.forEach((rate, base) -> result.put(rate, new RateBreakdown(base.setScale(2, RoundingMode.HALF_UP),
            vats.getOrDefault(rate, BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP))));
        return result;
    }

    /** Quantity times unit price, to the cent. */
    public static BigDecimal lineAmount(InvoiceLine line) {
        return line.getQuantity().multiply(line.getUnitPrice()).setScale(2, RoundingMode.HALF_UP);
    }
}
