package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.BodyBlock;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DocumentTheme;
import dev.swirlit.indezy.service.InvoiceTotals;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What an invoice and a quote lay out alike: the seller with its legal mentions, the client, the lines and the totals,
 * in the document's language.
 */
abstract class BillingPage {

    static final float TITLE_SIZE = 20;
    static final float BODY = 9.5f;
    static final float SMALL = 8;
    static final float LINE = 13;
    /** The grey of a block written in grey. */
    static final String GREY = "#666666";
    static final float ROW = 16;

    final PdfPageWriter writer;
    final InvoiceSeller seller;
    final InvoiceBuyer buyer;
    final DocumentLanguage language;
    private final Locale locale;
    /** The seller's logo, printed above it; null for none. */
    private byte[] logo;
    /** Whether the logo is already drawn, in a modern band. */
    private boolean logoDrawn;
    private static final String MODERN_DEFAULT = "#1F2937";

    BillingPage(PdfPageWriter writer, InvoiceSeller seller, InvoiceBuyer buyer, DocumentLanguage language) {
        this.writer = writer;
        this.seller = seller;
        this.buyer = buyer;
        this.language = language;
        this.locale = language.locale();
    }

    /** Prints this logo above the seller. */
    void logo(byte[] image) {
        this.logo = image == null ? null : image.clone();
    }

    /** Amounts owed back, as a credit note's, are written negative. */
    boolean negative() {
        return false;
    }

    // What the document says, the same in the PDF and the Word file.

    /** The document's heading ("Facture", "Devis"…). */
    abstract String heading();

    /** The lines under the heading: number, dates, references. */
    abstract List<String> headingLines();

    /** What a draft says it is not; null once issued. */
    abstract String draftMark();

    /** The words before the client ("Facturé à", "Pour"). */
    abstract String buyerLabel();

    abstract List<InvoiceLine> documentLines();

    /** The label of the amount to pay. */
    abstract String totalLabel();

    /** The legal mentions under the totals. */
    abstract List<String> documentMentions();

    /** The seller's notes; null for none. */
    abstract String notes();

    /** The document's own fields for a Word template, by name ("number", "issueDate"…), formatted; absent ones left out. */
    abstract java.util.Map<String, String> fields();

    /** The words above the client's signature box; null without one. */
    String acceptance() {
        return null;
    }

    /** Terms and conditions printed after the document: their title and text. */
    record Terms(String title, String text) {
    }

    /** The terms and conditions printed after the document; null for none. */
    Terms termsPage() {
        return null;
    }

    /** The seller's name as printed, "EI" after it for an individual business. */
    String sellerName() {
        return sellerName(seller, language);
    }

    /** A seller's name as invoices, quotes and activity reports print it, "EI" after it for an individual business. */
    static String sellerName(InvoiceSeller seller, DocumentLanguage language) {
        return BillingPageFormatting.sellerName(seller, language);
    }

    /** The column headings of the lines. */
    String[] columnHeadings() {
        return new String[] {InvoiceLabel.COLUMN_DESCRIPTION.in(language), InvoiceLabel.COLUMN_QUANTITY.in(language),
            InvoiceLabel.COLUMN_PRICE.in(language), InvoiceLabel.COLUMN_VAT.in(language), InvoiceLabel.COLUMN_AMOUNT.in(language)};
    }

    /** A line's cells: description, quantity, unit price, VAT rate and amount (signed on credit notes to match totals). */
    String[] cells(InvoiceLine line) {
        return new String[] {line.getDescription(), number(line.getQuantity()), money(line.getUnitPrice()), number(line.getVatRate()) + " %",
            signed(InvoiceTotals.lineAmount(line))};
    }

    /** The totals as label and amount: before VAT, of VAT (broken down by rate when mixed, unless exempt) and to pay. */
    List<String[]> totalRows() {
        InvoiceTotals totals = InvoiceTotals.of(documentLines());
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {InvoiceLabel.TOTAL_EXCLUDING.in(language), signed(totals.excludingVat())});
        if (!vatExempt()) {
            java.util.Map<BigDecimal, InvoiceTotals.RateBreakdown> byRate = InvoiceTotals.vatByRate(documentLines());
            if (byRate.size() > 1) {
                byRate.forEach((rate, breakdown) -> rows.add(new String[] {
                    InvoiceLabel.TOTAL_VAT_RATE.format(language, number(rate), signed(breakdown.excludingVat())),
                    signed(breakdown.vat())
                }));
            } else {
                rows.add(new String[] {InvoiceLabel.TOTAL_VAT.in(language), signed(totals.vat())});
            }
        }
        rows.add(new String[] {totalLabel(), signed(totals.total())});
        return rows;
    }

    /** The layout the seller chose; simple when none. */
    DocumentTheme theme() {
        return seller.getTheme() == null ? DocumentTheme.SIMPLE : seller.getTheme();
    }

    /** The colour of a modern band and of what it fills: the accent, or a dark slate without one. */
    String bandColor() {
        return accent() != null ? accent() : MODERN_DEFAULT;
    }

    /** Lays the document out on the PDF's pages. */
    void write() throws IOException {
        if (theme() == DocumentTheme.MODERN) {
            band();
            header(() -> headingBlock(null, headingLines(), draftMark()), buyerLabel());
        } else {
            writer.footerRule(theme() == DocumentTheme.CLASSIC);
            header(() -> headingBlock(heading(), headingLines(), draftMark()), buyerLabel());
        }
        if (theme() == DocumentTheme.CLASSIC) {
            writer.line(writer.left(), writer.cursor() + 4, writer.right(), writer.cursor() + 4);
        }
        BodyBlock previous = null;
        for (BodyBlock block : blocks()) {
            switch (block) {
                case LINES -> {
                    lines(documentLines());
                    totals();
                }
                case MENTIONS -> mentions(documentMentions());
                case NOTES -> notes(notes(), previous == BodyBlock.MENTIONS);
                default -> signature(); // SIGNATURE
            }
            previous = block;
        }
    }

    /**
     * The footer's and the following pages' header zones, the document's and the seller's placeholders filled
     * ({@code {{document.title}}}, {@code {{document.number}}}, {@code {{document.issueDate}}}, {@code {{document.dueDate}}},
     * {@code {{seller.name}}}, {@code {{seller.siret}}}, {@code {{seller.vatNumber}}}), the page ones left for each page.
     */
    PdfPageWriter.Zones zones() {
        return new PdfPageWriter.Zones(placed(seller.getFooter()), placed(seller.getFooterCenter()), placed(seller.getFooterRight()),
            placed(seller.getPageHeaderLeft()), placed(seller.getPageHeaderRight()));
    }

    private String placed(String zone) {
        return BillingPageFormatting.placed(zone, fields(), seller, language);
    }

    /** The body's blocks in the seller's order, a quote's signature box only when kept. */
    List<BodyBlock> blocks() {
        return BodyBlock.read(seller.getBodyBlocks());
    }

    /** A quote's signature box; an invoice has none. */
    void signature() throws IOException {
        // Only a quote is signed.
    }

    /** A modern document's band across the top: the logo on its left and the title in white on its right. */
    private void band() throws IOException {
        logoDrawn = BillingPageLayoutHelper.drawBand(this, logo);
    }

    void sellerBlock() throws IOException {
        block(sellerName(), sellerLines(), writer.width() / 2);
    }

    /** The seller's lines under its name: the header line, address, legal form and capital, SIRET and VAT number. */
    List<String> sellerLines() {
        return sellerLines(seller, language);
    }

    /** A seller's lines under its name, as invoices and quotes print them: where it is, then its legal mentions. */
    static List<String> sellerLines(InvoiceSeller seller, DocumentLanguage language) {
        return BillingPageFormatting.sellerLines(seller, language);
    }

    /** A seller's header line and address. */
    static List<String> sellerAddressLines(InvoiceSeller seller) {
        return BillingPageFormatting.sellerAddressLines(seller);
    }

    /** A seller's legal mentions: legal form and capital with the registration for a company, SIRET and VAT number. */
    static List<String> sellerLegalLines(InvoiceSeller seller, DocumentLanguage language) {
        return BillingPageFormatting.sellerLegalLines(seller, language);
    }

    /** The document's title, right-aligned, then its lines below it; without a title (in a modern band), its lines only. */
    void headingBlock(String heading, List<String> lines, String draftMark) throws IOException {
        BillingPageLayoutHelper.headingBlock(this, heading, lines, draftMark);
    }

    void buyerBlock(String label) throws IOException {
        writer.text(writer.left(), writer.cursor(), label, false, SMALL);
        block(buyer.getName(), buyerLines(), writer.width() / 2);
    }

    /** The client's lines under its name: address, SIREN and VAT number. */
    List<String> buyerLines() {
        return BillingPageFormatting.buyerLines(buyer, language);
    }

    /** The seller beside the document's heading, then the client below both. */
    void header(HeadingWriter heading, String buyerLabel) throws IOException {
        BillingPageLayoutHelper.header(this, logo, logoDrawn, heading, buyerLabel);
    }

    void lines(List<InvoiceLine> lines) throws IOException {
        BillingPageLayoutHelper.lines(this, lines);
    }

    /** The seller's accent colour, when a valid one. */
    String accent() {
        return BillingPageFormatting.accent(seller);
    }

    /** The totals before VAT, of VAT (unless exempt) and to pay, under the lines. */
    void totals() throws IOException {
        BillingPageLayoutHelper.totals(this);
    }

    boolean vatExempt() {
        return Boolean.TRUE.equals(seller.getVatExempt());
    }

    /** The mentions' and the notes' own styles, frozen with the seller. */
    java.util.Map<BodyBlock, dev.swirlit.indezy.model.BlockStyle> blockStyles() {
        return dev.swirlit.indezy.model.BlockStyle.read(seller.getBlockStyles());
    }

    /** The size a block's text is written in. */
    static float sizeOf(dev.swirlit.indezy.model.BlockStyle style) {
        return BillingPageFormatting.sizeOf(style);
    }

    /** The mentions in small letters, or in their own style. */
    void mentions(List<String> mentions) throws IOException {
        BillingPageBlocks.mentions(this, mentions);
    }

    /** The notes under their title, right after the mentions or further down after another block. */
    void notes(String notes, boolean afterMentions) throws IOException {
        BillingPageBlocks.notes(this, notes, afterMentions);
    }

    private void block(String title, List<String> lines, float width) throws IOException {
        BillingPageLayoutHelper.block(writer, title, lines, width);
    }

    void row(float[] columns, String[] cells, boolean bold) throws IOException {
        BillingPageLayoutHelper.row(writer, columns, cells, bold);
    }

    String date(LocalDate date) {
        return BillingPageFormatting.date(date, locale);
    }

    String euros(BigDecimal amount) {
        return BillingPageFormatting.amount(amount, "EUR", locale);
    }

    /** The currency of the lines and totals: the euro, unless the document is written in another. */
    String currencyCode() {
        return "EUR";
    }

    /** Formatted exchange rate for foreign-currency invoices; empty for EUR documents and quotes. */
    String exchangeRateText() {
        return "";
    }

    /** Euro-equivalent totals for foreign-currency invoices; null for EUR documents and quotes. */
    InvoiceTotals euroTotals() {
        return null;
    }

    /** An amount of the document's currency. */
    String money(BigDecimal amount) {
        return BillingPageFormatting.amount(amount, currencyCode(), locale);
    }

    String signed(BigDecimal amount) {
        return money(negative() ? amount.negate() : amount);
    }

    String number(BigDecimal value) {
        return BillingPageFormatting.number(value, locale);
    }

    /** The fonts draw no narrow no-break space: French groups digits with a plain one. */
    static String plainSpaces(String text) {
        return BillingPageFormatting.plainSpaces(text);
    }

    /** Writes the document's heading block, beside the seller. */
    @FunctionalInterface
    interface HeadingWriter {
        void write() throws IOException;
    }
}
