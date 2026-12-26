package dev.swirlit.indezy.pdf;

import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.InvoiceLine;
import dev.swirlit.indezy.model.InvoiceSeller;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The Factur-X file of an issued invoice: a PDF/A-3 with the Cross Industry Invoice of the EN 16931 profile embedded. */
class FacturXTest {

    private static final Map<String, String> NAMESPACES = Map.of(
        "rsm", "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100",
        "ram", "urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100",
        "udt", "urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100",
        "qdt", "urn:un:unece:uncefact:data:standard:QualifiedDataType:100");

    private final InvoicePdfRenderer renderer = new InvoicePdfRenderer();

    @Test
    void embedsTheInvoiceInAPdfA3() throws Exception {
        byte[] pdf = renderer.render(invoice(), seller(false), buyer());

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(document.getVersion()).isEqualTo(1.7f);
            // Read in its language, its title shown rather than the file's name.
            assertThat(document.getDocumentCatalog().getLanguage()).isEqualTo("fr");
            assertThat(document.getDocumentCatalog().getViewerPreferences().displayDocTitle()).isTrue();
            assertThat(document.getDocumentCatalog().getOutputIntents()).singleElement()
                .satisfies(intent -> assertThat(intent.getOutputConditionIdentifier()).isEqualTo("sRGB IEC61966-2.1"));
            String xmp = new String(document.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertThat(xmp).contains("<pdfaid:part>3</pdfaid:part>", "<pdfaid:conformance>B</pdfaid:conformance>",
                "<fx:DocumentType>INVOICE</fx:DocumentType>", "<fx:DocumentFileName>factur-x.xml</fx:DocumentFileName>",
                "<fx:ConformanceLevel>EN 16931</fx:ConformanceLevel>", "Factur-X PDFA Extension Schema", "Facture F2026-0007",
                "<pdf:Producer>Indezy</pdf:Producer>");
            assertThat(document.getDocumentInformation().getProducer()).isEqualTo("Indezy");
            COSArray associated = (COSArray) document.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.getPDFName("AF"));
            assertThat(associated.size()).isEqualTo(1);
            PDComplexFileSpecification file = embedded(document);
            assertThat(file.getCOSObject().getNameAsString(COSName.getPDFName("AFRelationship"))).isEqualTo("Alternative");
            assertThat(file.getEmbeddedFile().getSubtype()).isEqualTo("text/xml");
            assertThat(file.getEmbeddedFile().getModDate()).isNotNull();

            XPath xpath = xpath();
            Document xml = parse(file.getEmbeddedFile().toByteArray());
            assertThat(value(xpath, xml, "//rsm:ExchangedDocumentContext/ram:GuidelineSpecifiedDocumentContextParameter/ram:ID"))
                .isEqualTo("urn:cen.eu:en16931:2017");
            assertThat(value(xpath, xml, "//rsm:ExchangedDocument/ram:ID")).isEqualTo("F2026-0007");
            assertThat(value(xpath, xml, "//rsm:ExchangedDocument/ram:TypeCode")).isEqualTo("380");
            assertThat(value(xpath, xml, "//rsm:ExchangedDocument/ram:IssueDateTime/udt:DateTimeString")).isEqualTo("20261201");
            assertThat(value(xpath, xml, "//ram:IncludedNote/ram:Content")).isEqualTo("PO <4500012345> & co");
            assertThat(value(xpath, xml, "count(//ram:IncludedSupplyChainTradeLineItem)")).isEqualTo("2");
            assertThat(value(xpath, xml, "//ram:IncludedSupplyChainTradeLineItem[1]/ram:SpecifiedLineTradeDelivery/ram:BilledQuantity"))
                .isEqualTo("18.5");
            assertThat(value(xpath, xml, "//ram:IncludedSupplyChainTradeLineItem[1]//ram:LineTotalAmount")).isEqualTo("12025.00");
            assertThat(value(xpath, xml, "//ram:SellerTradeParty/ram:Name")).isEqualTo("Martin Conseil");
            assertThat(value(xpath, xml, "//ram:SellerTradeParty/ram:SpecifiedLegalOrganization/ram:ID")).isEqualTo("55210055400012");
            assertThat(value(xpath, xml, "//ram:SellerTradeParty/ram:PostalTradeAddress/ram:PostcodeCode")).isEqualTo("75002");
            assertThat(value(xpath, xml, "//ram:SellerTradeParty/ram:PostalTradeAddress/ram:CityName")).isEqualTo("Paris");
            assertThat(value(xpath, xml, "//ram:SellerTradeParty/ram:PostalTradeAddress/ram:LineOne")).isEqualTo("18 rue du Sentier, Bât. B");
            assertThat(value(xpath, xml, "//ram:SellerTradeParty/ram:SpecifiedTaxRegistration/ram:ID[@schemeID='VA']")).isEqualTo("FR40552100554");
            assertThat(value(xpath, xml, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:CityName")).isEqualTo("Paris");
            assertThat(value(xpath, xml, "count(//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:PostcodeCode)")).isEqualTo("0");
            assertThat(value(xpath, xml, "//ram:BuyerTradeParty/ram:SpecifiedLegalOrganization/ram:ID")).isEqualTo("552120222");
            assertThat(value(xpath, xml, "//ram:PayeePartyCreditorFinancialAccount/ram:IBANID")).isEqualTo("FR7630006000011234567890189");
            assertThat(value(xpath, xml, "//ram:PayeeSpecifiedCreditorFinancialInstitution/ram:BICID")).isEqualTo("BNPAFRPP");
            // The VAT per rate: 20 % on the services, 0 % (exempt) on the travel costs.
            assertThat(value(xpath, xml, "count(//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax)")).isEqualTo("2");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax[ram:CategoryCode='S']/ram:CalculatedAmount"))
                .isEqualTo("2405.00");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax[ram:CategoryCode='E']/ram:BasisAmount"))
                .isEqualTo("120.40");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax[ram:CategoryCode='E']/ram:ExemptionReason"))
                .isEqualTo("Exonération de TVA");
            assertThat(value(xpath, xml, "//ram:BillingSpecifiedPeriod/ram:StartDateTime/udt:DateTimeString")).isEqualTo("20261101");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradePaymentTerms/ram:DueDateDateTime/udt:DateTimeString")).isEqualTo("20261231");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxBasisTotalAmount")).isEqualTo("12145.40");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxTotalAmount")).isEqualTo("2405.00");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:GrandTotalAmount")).isEqualTo("14550.40");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:DuePayableAmount")).isEqualTo("14550.40");
        }
    }

    @Test
    void statesACreditNoteOfAnExemptSellerAndTheInvoiceItCredits() throws Exception {
        Invoice note = invoice();
        note.setKind(InvoiceKind.CREDIT_NOTE);
        note.setNumber("F2026-0009");
        note.setDueDate(null);
        note.setNotes(null);
        note.setPeriodEnd(null);
        note.setLanguage(DocumentLanguage.EN);
        note.setCreditedNumber("F2026-0007");
        note.setCreditedIssueDate(LocalDate.of(2026, 12, 1));
        note.setLines(List.of(new InvoiceLine("Discount", BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO)));
        InvoiceSeller seller = seller(true);
        seller.setVatNumber(null);
        InvoiceBuyer buyer = new InvoiceBuyer();

        try (PDDocument document = Loader.loadPDF(renderer.render(note, seller, buyer))) {
            XPath xpath = xpath();
            Document xml = parse(embedded(document).getEmbeddedFile().toByteArray());
            assertThat(value(xpath, xml, "//rsm:ExchangedDocument/ram:TypeCode")).isEqualTo("381");
            assertThat(value(xpath, xml, "count(//ram:IncludedNote)")).isEqualTo("0");
            assertThat(value(xpath, xml, "//ram:InvoiceReferencedDocument/ram:IssuerAssignedID")).isEqualTo("F2026-0007");
            assertThat(value(xpath, xml, "//ram:InvoiceReferencedDocument/ram:FormattedIssueDateTime/qdt:DateTimeString")).isEqualTo("20261201");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:ExemptionReasonCode"))
                .isEqualTo("VATEX-FR-FRANCHISE");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:ExemptionReason"))
                .isEqualTo("TVA non applicable, art. 293 B du CGI");
            assertThat(value(xpath, xml, "count(//ram:SpecifiedTradeSettlementPaymentMeans)")).isEqualTo("0");
            assertThat(value(xpath, xml, "count(//ram:BillingSpecifiedPeriod)")).isEqualTo("0");
            assertThat(value(xpath, xml, "count(//ram:DueDateDateTime)")).isEqualTo("0");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradePaymentTerms/ram:Description")).startsWith("Credit note");
            // Without a VAT number, the franchise seller's SIREN is its tax registration.
            assertThat(value(xpath, xml, "//ram:SellerTradeParty/ram:SpecifiedTaxRegistration/ram:ID[@schemeID='FC']")).isEqualTo("552100554");
            assertThat(value(xpath, xml, "count(//ram:SellerTradeParty/ram:SpecifiedTaxRegistration)")).isEqualTo("1");
            assertThat(value(xpath, xml, "//ram:BuyerTradeParty/ram:Name")).isEmpty();
            assertThat(value(xpath, xml, "count(//ram:BuyerTradeParty/ram:SpecifiedLegalOrganization)")).isEqualTo("0");
            assertThat(value(xpath, xml, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:CountryID")).isEqualTo("FR");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:GrandTotalAmount")).isEqualTo("100.00");
        }
    }

    @Test
    void statesAnInvoiceInPoundsWithItsVatInEuros() throws Exception {
        Invoice invoice = invoice();
        invoice.setCurrency(InvoiceCurrency.GBP);
        invoice.setExchangeRate(new BigDecimal("1.15"));

        try (PDDocument document = Loader.loadPDF(renderer.render(invoice, seller(false), buyer()))) {
            XPath xpath = xpath();
            Document xml = parse(embedded(document).getEmbeddedFile().toByteArray());
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:InvoiceCurrencyCode")).isEqualTo("GBP");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:TaxCurrencyCode")).isEqualTo("EUR");
            // The VAT in pounds, then in euros: 2,405.00 GBP is 16,732.96 € in all less 13,967.21 € before VAT.
            assertThat(value(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxTotalAmount[@currencyID='GBP']"))
                .isEqualTo("2405.00");
            assertThat(value(xpath, xml, "//ram:SpecifiedTradeSettlementHeaderMonetarySummation/ram:TaxTotalAmount[@currencyID='EUR']"))
                .isEqualTo("2765.75");
        }
    }

    @Test
    void leavesADraftAPlainPdf() throws Exception {
        Invoice draft = invoice();
        draft.setStatus(InvoiceStatus.DRAFT);
        draft.setNumber(null);
        try (PDDocument document = Loader.loadPDF(renderer.render(draft, seller(false), buyer()))) {
            assertThat(document.getDocumentCatalog().getNames()).isNull();
            assertThat(document.getDocumentCatalog().getMetadata()).isNull();
            assertThat(document.getDocumentCatalog().getLanguage()).isEqualTo("fr");
        }
    }

    @Test
    void escapesXmlTextAndDropsForbiddenCharacters() {
        assertThat(FacturXml.escape("a<b>&\"c'\u0001\td")).isEqualTo("a&lt;b&gt;&amp;&quot;c&apos;\td");
    }

    @Test
    void coversCountryInferenceInternationalPostcodesUnitCodesAndDepositTypeCode() throws Exception {
        // countryOf: Greek EL -> GR, address suffixes, CH-, L-1234, B-1000, UK postcode, fallback FR
        assertThat(FacturXml.countryOf("EL123456789")).isEqualTo("GR");
        assertThat(FacturXml.countryOf("DE123456789")).isEqualTo("DE");
        assertThat(FacturXml.countryOf(null, "10 Downing Street, United Kingdom")).isEqualTo("GB");
        assertThat(FacturXml.countryOf(null, "Rue du Lac\nL-1234 Luxembourg")).isEqualTo("LU");
        assertThat(FacturXml.countryOf(null, "Rue Neuve\nB-1000 Bruxelles")).isEqualTo("BE");
        assertThat(FacturXml.countryOf(null, "10 King Street\nSW1A 1AA London")).isEqualTo("GB");
        assertThat(FacturXml.countryOf(null, "Bahnhofstrasse\nCH-8001")).isEqualTo("CH");
        assertThat(FacturXml.countryOf("123", "")).isEqualTo("FR");

        // unitCode inference for deposit, quote, expense/acompte/deposit descriptions, and default DAY
        Invoice dep = invoice();
        dep.setKind(InvoiceKind.DEPOSIT);
        assertThat(FacturXml.unitCode(dep, new InvoiceLine("Any", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))).isEqualTo("C62");
        Invoice regular = invoice();
        assertThat(FacturXml.unitCode(regular, new InvoiceLine("Expense hotel", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))).isEqualTo("C62");
        assertThat(FacturXml.unitCode(regular, new InvoiceLine("Acompte 30%", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))).isEqualTo("C62");
        assertThat(FacturXml.unitCode(regular, new InvoiceLine("Deposit 30%", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))).isEqualTo("C62");
        assertThat(FacturXml.unitCode(regular, new InvoiceLine("Consulting", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))).isEqualTo("DAY");

        // Deposit XML (TypeCode 386) + NL postcode + UK postcode first & last + no BIC
        InvoiceSeller noBic = seller(false);
        noBic.setBic(null);
        InvoiceBuyer nlBuyer = new InvoiceBuyer();
        nlBuyer.setName("Dutch BV");
        nlBuyer.setAddress("Herengracht 10\n1011 AB Amsterdam\nNetherlands");
        Document nlXml = parse(FacturXml.of(dep, noBic, nlBuyer));
        XPath xpath = xpath();
        assertThat(value(xpath, nlXml, "//rsm:ExchangedDocument/ram:TypeCode")).isEqualTo("386");
        assertThat(value(xpath, nlXml, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:PostcodeCode")).isEqualTo("1011 AB");
        assertThat(value(xpath, nlXml, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:CountryID")).isEqualTo("NL");

        InvoiceBuyer ukFirst = new InvoiceBuyer();
        ukFirst.setName("UK Ltd");
        ukFirst.setAddress("10 High St\nSW1A 1AA London");
        Document uk1 = parse(FacturXml.of(regular, noBic, ukFirst));
        assertThat(value(xpath, uk1, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:PostcodeCode")).isEqualTo("SW1A 1AA");

        InvoiceBuyer ukLast = new InvoiceBuyer();
        ukLast.setName("UK2 Ltd");
        ukLast.setAddress("London, EC1A 1BB");
        Document uk2 = parse(FacturXml.of(regular, noBic, ukLast));
        assertThat(value(xpath, uk2, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:PostcodeCode")).isEqualTo("EC1A 1BB");
        assertThat(value(xpath, uk2, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:CityName")).isEqualTo("London");

        // Credit note without creditedNumber, blank lines in address, UK postcode at index 0, LU- prefix, NON_EU_EXPORT with >0 VAT, exempt with >0 VAT
        assertThat(FacturXml.countryOf(null, "10 rue A\n\nLU-1234 Luxembourg")).isEqualTo("LU");
        Invoice unlinkedCredit = invoice();
        unlinkedCredit.setKind(InvoiceKind.CREDIT_NOTE);
        unlinkedCredit.setCreditedNumber(null);
        unlinkedCredit.setVatTreatment(VatTreatment.NON_EU_EXPORT);
        unlinkedCredit.setLines(List.of(new InvoiceLine("Service", BigDecimal.ONE, new BigDecimal("500"), new BigDecimal("20"))));
        InvoiceBuyer edgeBuyer = new InvoiceBuyer();
        edgeBuyer.setName("Edge");
        edgeBuyer.setAddress("10 rue A\n\n, SW1A 1AA");
        Document edgeXml = parse(FacturXml.of(unlinkedCredit, seller(true), edgeBuyer));
        assertThat(value(xpath, edgeXml, "count(//ram:InvoiceReferencedDocument)")).isEqualTo("0");
        assertThat(value(xpath, edgeXml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:CategoryCode")).isEqualTo("E");
    }

    @Test
    void writesAppropriateUnitCodesForeignBuyerCountryAndPoAndQuoteReferences() throws Exception {
        Invoice invoice = invoice();
        invoice.setQuoteNumber("D2026-0005");
        invoice.setPurchaseOrderNumber("PO-998877");
        invoice.setLines(List.of(
            new InvoiceLine("Prestation conseil", new BigDecimal("5.00"), new BigDecimal("700.00"), BigDecimal.ZERO, "DAY"),
            new InvoiceLine("Frais refacturés : train", BigDecimal.ONE, new BigDecimal("85.00"), BigDecimal.ZERO, "C62")));
        InvoiceBuyer foreignBuyer = new InvoiceBuyer();
        foreignBuyer.setName("Helvetia Bank AG");
        foreignBuyer.setAddress("Bahnhofstrasse 42\nCH-8001 Zurich\nSwitzerland");

        try (PDDocument document = Loader.loadPDF(renderer.render(invoice, seller(true), foreignBuyer))) {
            XPath xpath = xpath();
            Document xml = parse(embedded(document).getEmbeddedFile().toByteArray());
            assertThat(value(xpath, xml, "//ram:IncludedSupplyChainTradeLineItem[1]//ram:BilledQuantity/@unitCode")).isEqualTo("DAY");
            assertThat(value(xpath, xml, "//ram:IncludedSupplyChainTradeLineItem[2]//ram:BilledQuantity/@unitCode")).isEqualTo("C62");
            assertThat(value(xpath, xml, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:CountryID")).isEqualTo("CH");
            assertThat(value(xpath, xml, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:PostcodeCode")).isEqualTo("8001");
            assertThat(value(xpath, xml, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:CityName")).isEqualTo("Zurich");
            assertThat(value(xpath, xml, "//ram:BuyerOrderReferencedDocument/ram:IssuerAssignedID")).isEqualTo("PO-998877");
            assertThat(value(xpath, xml, "//ram:ContractReferencedDocument/ram:IssuerAssignedID")).isEqualTo("D2026-0005");
        }
    }

    private static PDComplexFileSpecification embedded(PDDocument document) throws Exception {
        PDDocumentNameDictionary names = document.getDocumentCatalog().getNames();
        return names.getEmbeddedFiles().getNames().get("factur-x.xml");
    }

    @Test
    void encodesEuReverseChargeAndNonEuExportCategories() throws Exception {
        Invoice euInv = invoice();
        euInv.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        euInv.setLines(List.of(new InvoiceLine("EU Architecture", new BigDecimal("5.00"), new BigDecimal("800.00"), BigDecimal.ZERO)));
        InvoiceBuyer euBuyer = buyer();
        euBuyer.setVatNumber("BE0123456789");
        euBuyer.setAddress("Avenue Louise 10\n1050 Bruxelles\nBelgique");
        byte[] euPdf = renderer.render(euInv, seller(false), euBuyer);
        try (PDDocument doc = Loader.loadPDF(euPdf)) {
            Document xml = parse(embedded(doc).getEmbeddedFile().toByteArray());
            XPath xpath = xpath();
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:CategoryCode")).isEqualTo("AE");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:ExemptionReasonCode"))
                .isEqualTo("VATEX-EU-AE");
        }

        Invoice exportInv = invoice();
        exportInv.setVatTreatment(VatTreatment.NON_EU_EXPORT);
        exportInv.setLines(List.of(new InvoiceLine("Swiss Advisory", new BigDecimal("5.00"), new BigDecimal("900.00"), BigDecimal.ZERO)));
        InvoiceBuyer chBuyer = buyer();
        chBuyer.setVatNumber("CHE-123.456.789");
        chBuyer.setAddress("Bahnhofstrasse 1\n8001 Zurich\nSwitzerland");
        byte[] chPdf = renderer.render(exportInv, seller(false), chBuyer);
        try (PDDocument doc = Loader.loadPDF(chPdf)) {
            Document xml = parse(embedded(doc).getEmbeddedFile().toByteArray());
            XPath xpath = xpath();
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:CategoryCode")).isEqualTo("G");
            assertThat(value(xpath, xml, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:ExemptionReasonCode"))
                .isEqualTo("VATEX-EU-G");
        }
    }

    @Test
    void coversRemainingFacturXmlBranchEdges() throws Exception {
        XPath xpath = xpath();

        // 1. Exempt seller with short SIRET & no IBAN, blank PO/quote, FR credit note without creditedIssueDate,
        //    non-EUR without exchangeRate, periodStart null, two lines sharing same VAT rate (byRate merge)
        Invoice note = invoice();
        note.setKind(InvoiceKind.CREDIT_NOTE);
        note.setLanguage(DocumentLanguage.FR);
        note.setPurchaseOrderNumber("  ");
        note.setQuoteNumber("  ");
        note.setCurrency(InvoiceCurrency.USD);
        note.setExchangeRate(null);
        note.setPeriodStart(null);
        note.setCreditedNumber("F2026-0001");
        note.setCreditedIssueDate(null);
        note.setLines(List.of(
            new InvoiceLine("Line 1", BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO),
            new InvoiceLine("Line 2", BigDecimal.ONE, new BigDecimal("50"), BigDecimal.ZERO)));
        InvoiceSeller exemptShort = seller(true);
        exemptShort.setVatNumber(null);
        exemptShort.setSiret("12345");
        exemptShort.setIban(null);
        InvoiceBuyer singleLineBuyer = new InvoiceBuyer();
        singleLineBuyer.setName("Single");
        singleLineBuyer.setAddress("France");
        Document xml1 = parse(FacturXml.of(note, exemptShort, singleLineBuyer));
        assertThat(value(xpath, xml1, "//ram:SpecifiedTradePaymentTerms/ram:Description")).startsWith("Avoir");
        assertThat(value(xpath, xml1, "count(//ram:SpecifiedTaxRegistration)")).isEqualTo("0");
        assertThat(value(xpath, xml1, "count(//ram:TaxCurrencyCode)")).isEqualTo("0");
        assertThat(value(xpath, xml1, "count(//ram:BuyerOrderReferencedDocument)")).isEqualTo("0");
        assertThat(value(xpath, xml1, "count(//ram:ContractReferencedDocument)")).isEqualTo("0");
        assertThat(value(xpath, xml1, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:BasisAmount")).isEqualTo("150.00");

        // 2. EN regular invoice, null creditedNumber on credit note, blank unitCode, quoteId != null, null desc, frais prefix
        Invoice enReg = invoice();
        enReg.setLanguage(DocumentLanguage.EN);
        enReg.setQuoteId(9L);
        InvoiceSeller noIban = seller(false);
        noIban.setIban(null);
        InvoiceBuyer ukEmptyBefore = new InvoiceBuyer();
        ukEmptyBefore.setName("UK");
        ukEmptyBefore.setAddress(", SW1A 1AA");
        Document xml2 = parse(FacturXml.of(enReg, noIban, ukEmptyBefore));
        assertThat(value(xpath, xml2, "//ram:SpecifiedTradePaymentTerms/ram:Description")).startsWith("Payment by bank transfer");
        assertThat(FacturXml.unitCode(enReg, new InvoiceLine(null, BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO, "  "))).isEqualTo("C62");
        enReg.setQuoteId(null);
        assertThat(FacturXml.unitCode(enReg, new InvoiceLine("Frais train", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))).isEqualTo("C62");
        assertThat(FacturXml.unitCode(enReg, new InvoiceLine(null, BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))).isEqualTo("DAY");

        // 3. countryOf edge cases (1-char VAT, digit 2nd char, space-separated country, LU-, L-xxxx, BE-) & escape CR/LF
        assertThat(FacturXml.countryOf("F", null)).isEqualTo("FR");
        assertThat(FacturXml.countryOf("F1234", null)).isEqualTo("FR");
        assertThat(FacturXml.countryOf(null, "10 Main St Germany")).isEqualTo("DE");
        assertThat(FacturXml.countryOf(null, "LU-2000 City")).isEqualTo("LU");
        assertThat(FacturXml.countryOf(null, "Rue du Lac\nL-1234 Esch")).isEqualTo("LU");
        assertThat(FacturXml.countryOf(null, "BE-1000 City")).isEqualTo("BE");
        assertThat(FacturXml.escape("a\r\nb\u0007")).isEqualTo("a\r\nb");

        // UK postcode at index 0 alone (ukLast.start() == 0) leaves city as-is without extracting postcode
        InvoiceBuyer ukAtStart = new InvoiceBuyer();
        ukAtStart.setName("UK0");
        ukAtStart.setAddress("SW1A 1AA");
        Document xmlUk0 = parse(FacturXml.of(enReg, noIban, ukAtStart));
        assertThat(value(xpath, xmlUk0, "//ram:BuyerTradeParty/ram:PostalTradeAddress/ram:CityName")).isEqualTo("SW1A 1AA");

        // 4. EU_REVERSE_CHARGE / NON_EU_EXPORT with positive VAT rate falls back to standard category S
        Invoice revPos = invoice();
        revPos.setVatTreatment(VatTreatment.EU_REVERSE_CHARGE);
        revPos.setLines(List.of(new InvoiceLine("Taxed", BigDecimal.ONE, new BigDecimal("100"), new BigDecimal("20"))));
        Document xml3 = parse(FacturXml.of(revPos, seller(false), buyer()));
        assertThat(value(xpath, xml3, "//ram:ApplicableHeaderTradeSettlement/ram:ApplicableTradeTax/ram:CategoryCode")).isEqualTo("S");
    }

    private static Invoice invoice() {
        Invoice invoice = new Invoice();
        invoice.setStatus(InvoiceStatus.ISSUED);
        invoice.setLanguage(DocumentLanguage.FR);
        invoice.setNumber("F2026-0007");
        invoice.setIssueDate(LocalDate.of(2026, 12, 1));
        invoice.setDueDate(LocalDate.of(2026, 12, 31));
        invoice.setPeriodStart(LocalDate.of(2026, 11, 1));
        invoice.setPeriodEnd(LocalDate.of(2026, 11, 30));
        invoice.setNotes("PO <4500012345> & co");
        invoice.setLines(List.of(new InvoiceLine("Développement Java", new BigDecimal("18.50"), new BigDecimal("650.00"), new BigDecimal("20.00")),
            new InvoiceLine("Frais de déplacement", BigDecimal.ONE, new BigDecimal("120.40"), BigDecimal.ZERO)));
        return invoice;
    }

    private static InvoiceSeller seller(boolean exempt) {
        InvoiceSeller seller = new InvoiceSeller();
        seller.setName("Martin Conseil");
        seller.setSiret("55210055400012");
        seller.setVatNumber("FR40552100554");
        seller.setVatExempt(exempt);
        seller.setAddress("18 rue du Sentier\nBât. B\n75002 Paris");
        seller.setAccentColor("#1F4E79");
        seller.setFont(dev.swirlit.indezy.model.enums.DocumentFont.SERIF);
        seller.setIban("FR7630006000011234567890189");
        seller.setBic("BNPAFRPP");
        return seller;
    }

    private static InvoiceBuyer buyer() {
        InvoiceBuyer buyer = new InvoiceBuyer();
        buyer.setName("Société Générale");
        buyer.setAddress("29 boulevard Haussmann\nParis");
        buyer.setSiren("552120222");
        buyer.setVatNumber("FR27552120222");
        return buyer;
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    private static XPath xpath() {
        XPath xpath = XPathFactory.newInstance().newXPath();
        xpath.setNamespaceContext(new NamespaceContext() {
            @Override
            public String getNamespaceURI(String prefix) {
                return NAMESPACES.getOrDefault(prefix, XMLConstants.NULL_NS_URI);
            }

            @Override
            public String getPrefix(String namespaceUri) {
                return null;
            }

            @Override
            public Iterator<String> getPrefixes(String namespaceUri) {
                return null;
            }
        });
        return xpath;
    }

    private static String value(XPath xpath, Document xml, String expression) throws Exception {
        Object result = xpath.evaluate(expression, xml, XPathConstants.STRING);
        String text = (String) result;
        // count() answers a number as text, such as "2" (or "2.0" on some engines).
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }
}
