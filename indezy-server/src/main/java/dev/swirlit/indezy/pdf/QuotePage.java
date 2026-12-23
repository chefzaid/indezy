package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.util.Plural;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.enums.BodyBlock;
import dev.swirlit.indezy.model.enums.QuoteStatus;
import dev.swirlit.indezy.service.InvoiceTotals;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Lays out a quote: the seller and the quote's number and dates, the client, the lines and the totals, then its terms
 * (VAT exemption, how long the offer holds, the deposit asked, the payment term, free of charge) and a box for the
 * client's "Bon pour accord". A draft says it has not been sent.
 */
final class QuotePage extends BillingPage {

    private static final float SIGNATURE_BOX = 70;

    private final Quote quote;
    private static final float TERMS_TITLE_SIZE = 12f;
    private final Integer paymentTermDays;
    /** The seller's terms and conditions, printed on pages after the quote; null for none. */
    private final String terms;
    /** Whether a terms and conditions PDF follows the quote. */
    private final boolean termsFileAttached;

    QuotePage(PdfPageWriter writer, Quote quote, InvoiceSeller seller, InvoiceBuyer buyer, Integer paymentTermDays, String terms,
              boolean termsFileAttached) {
        super(writer, seller, buyer, quote.getLanguage());
        this.quote = quote;
        this.paymentTermDays = paymentTermDays;
        this.terms = terms == null || terms.isBlank() ? null : terms.strip();
        this.termsFileAttached = termsFileAttached;
    }

    String title() {
        return QuoteLabel.TITLE.in(language) + (quote.getNumber() == null ? "" : " " + quote.getNumber());
    }

    @Override
    void write() throws IOException {
        super.write();
        if (terms != null) {
            writer.startPage();
            writer.paragraph(QuoteLabel.TERMS_TITLE.in(language), true, TERMS_TITLE_SIZE, writer.width());
            writer.moveDown(LINE);
            writer.paragraph(terms, false, SMALL, writer.width());
        }
    }

    @Override
    String heading() {
        return QuoteLabel.TITLE.in(language);
    }

    @Override
    String currencyCode() {
        return quote.getCurrency().name();
    }

    @Override
    java.util.Map<String, String> fields() {
        java.util.Map<String, String> fields = new java.util.LinkedHashMap<>();
        fields.put("title", heading());
        if (quote.getNumber() != null) {
            fields.put("number", quote.getNumber());
        }
        if (quote.getIssueDate() != null) {
            fields.put("issueDate", date(quote.getIssueDate()));
        }
        if (quote.getValidUntil() != null) {
            fields.put("validUntil", date(quote.getValidUntil()));
        }
        if (draftMark() != null) {
            fields.put("draft", draftMark());
        }
        return fields;
    }

    @Override
    String buyerLabel() {
        return QuoteLabel.FOR.in(language);
    }

    @Override
    List<InvoiceLine> documentLines() {
        return quote.getLines();
    }

    @Override
    String totalLabel() {
        return (vatExempt() ? InvoiceLabel.TOTAL_EXEMPT : InvoiceLabel.TOTAL).in(language);
    }

    @Override
    String notes() {
        return quote.getNotes();
    }

    @Override
    String draftMark() {
        return quote.getStatus() == QuoteStatus.DRAFT ? QuoteLabel.DRAFT.in(language) : null;
    }

    @Override
    String acceptance() {
        return QuoteLabel.ACCEPTANCE.in(language);
    }

    @Override
    Terms termsPage() {
        return terms == null ? null : new Terms(QuoteLabel.TERMS_TITLE.in(language), terms);
    }

    @Override
    List<String> headingLines() {
        List<String> lines = new ArrayList<>();
        if (quote.getNumber() != null) {
            lines.add(InvoiceLabel.NUMBER.format(language, quote.getNumber()));
        }
        if (quote.getIssueDate() != null) {
            lines.add(QuoteLabel.ISSUED.format(language, date(quote.getIssueDate())));
        }
        if (quote.getValidUntil() != null) {
            lines.add(QuoteLabel.VALID_UNTIL.format(language, date(quote.getValidUntil())));
        }
        return lines;
    }

    @Override
    List<String> documentMentions() {
        List<String> mentions = new ArrayList<>();
        if (vatExempt()) {
            mentions.add(InvoiceLabel.VAT_EXEMPT.in(language));
        }
        mentions.add(quote.getValidUntil() == null ? QuoteLabel.VALIDITY_DRAFT.format(language, Plural.days(language, quote.getValidityDays())) :
            QuoteLabel.VALIDITY.format(language, Plural.days(language, quote.getValidityDays()), date(quote.getValidUntil())));
        if (quote.getDepositPercent() != null) {
            // What its deposit invoice will bill, VAT by rate: not the percentage of the total, which can differ by a cent.
            BigDecimal deposit = InvoiceTotals.depositTotal(quote.getLines(), quote.getDepositPercent());
            mentions.add(QuoteLabel.DEPOSIT.format(language, quote.getDepositPercent(), money(deposit)));
        }
        if (paymentTermDays != null) {
            mentions.add(paymentTermDays <= 0 ? QuoteLabel.PAYMENT_ON_RECEIPT.in(language) :
                QuoteLabel.PAYMENT.format(language, Plural.days(language, paymentTermDays)));
        }
        mentions.add(InvoiceLabel.penalties(language, seller.getLatePaymentRate()));
        mentions.add(QuoteLabel.FREE.in(language));
        if (terms != null || termsFileAttached) {
            mentions.add(QuoteLabel.TERMS_ATTACHED.in(language));
        }
        return mentions;
    }

    /** The box the client signs in, with the words it writes first. */
    @Override
    void signature() throws IOException {
        dev.swirlit.indezy.model.BlockStyle style = dev.swirlit.indezy.model.BlockStyle.of(blockStyles(), BodyBlock.SIGNATURE);
        float height = switch (style.size()) {
            case SMALL -> SIGNATURE_BOX;
            case NORMAL -> SIGNATURE_BOX * 1.5f;
            case LARGE -> SIGNATURE_BOX * 2;
        };
        writer.ensureSpace(LINE * 4 + height);
        writer.moveDown(LINE * 2);
        float half = writer.width() / 2;
        float left = switch (style.align()) {
            case LEFT -> writer.left();
            case CENTER -> writer.left() + half / 2;
            case RIGHT -> writer.left() + half;
        };
        for (String line : writer.wrap(acceptance(), true, SMALL, half)) {
            writer.moveDown(LINE);
            writer.text(left, writer.cursor(), line, true, SMALL);
        }
        writer.moveDown(height + 6);
        writer.box(left, writer.cursor(), half, height);
    }
}
