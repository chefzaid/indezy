package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.BillingIdentity;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Invoice;
import dev.swirlit.indezy.model.InvoiceBuyer;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.util.CsvText;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * A year of a workspace's invoices for its accountant (see docs/features.md#accounting-export): the journal entries in
 * the FEC format that French accounting tools import, or the register of invoices and credit notes as a spreadsheet.
 * Only issued invoices and credit notes count; drafts are not accounting documents.
 */
@Service
@RequiredArgsConstructor
public class AccountingExportService {

    /** What the export holds: journal entries (FEC) or the list of invoices (register). */
    public enum Format { FEC, REGISTER }

    /** A file to download. */
    public record ExportFile(String fileName, String contentType, byte[] content) {
        public ExportFile {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof ExportFile other && java.util.Objects.equals(fileName, other.fileName) &&
                java.util.Objects.equals(contentType, other.contentType) && java.util.Arrays.equals(content, other.content);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Objects.hash(fileName, contentType) + java.util.Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "ExportFile[fileName=" + fileName + ", contentType=" + contentType + ", bytes=" + content.length + "]";
        }
    }

    private static final String CRLF = "\r\n";
    private static final DateTimeFormatter FEC_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter FRENCH_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String[] FEC_COLUMNS = {"JournalCode", "JournalLib", "EcritureNum", "EcritureDate", "CompteNum", "CompteLib",
        "CompAuxNum", "CompAuxLib", "PieceRef", "PieceDate", "EcritureLib", "Debit", "Credit", "EcritureLet", "DateLet", "ValidDate",
        "Montantdevise", "Idevise"};
    private static final String[] REGISTER_FR = {"Numéro", "Type", "Date", "Client", "SIREN", "N° TVA", "Mission", "Total HT (EUR)", "TVA (EUR)",
        "Total TTC (EUR)", "Échéance", "Payée le", "Statut", "Facture créditée", "Devise", "Total TTC en devise", "Taux de change"};
    private static final String[] REGISTER_EN = {"Number", "Type", "Date", "Client", "SIREN", "VAT number", "Mission", "Excluding VAT (EUR)",
        "VAT (EUR)", "Total (EUR)", "Due date", "Paid on", "Status", "Credited invoice", "Currency", "Total in currency", "Exchange rate"};

    private static final String CLIENTS = "411000";
    private static final String SUPPLIERS = "401000";
    private static final String OWNER_ACCOUNT = "455000";
    private static final String SERVICES = "706000";
    private static final String VAT_COLLECTED = "445710";
    private static final String VAT_DEDUCTIBLE = "445660";
    private static final String BANK = "512000";

    private final InvoiceRepository invoices;
    private final FreelanceRepository freelances;
    private ExpenseRepository expenses;
    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setExpenses(ExpenseRepository expenseRepo) {
        this.expenses = expenseRepo;
    }

    @Autowired(required = false)
    void setTransactions(Transactions tx) {
        if (tx != null) {
            this.transactions = tx;
        }
    }

    private record ExportData(List<Invoice> issued, List<Expense> yearExpenses, boolean vatExempt, String siret) {

        @Override
        public String toString() {
            return "ExportData[issued=" + (issued == null ? 0 : issued.size()) + "]";
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ExportFile export(Long freelanceId, int year, Format format, DocumentLanguage language) {
        ExportData data = transactions.read(() -> {
            List<Invoice> issued = invoices.findByFreelanceIdOrderByCreatedAtDesc(freelanceId).stream()
                .filter(invoice -> invoice.getNumber() != null && invoice.getIssueDate() != null).toList();
            if (format != Format.FEC) {
                return new ExportData(issued, List.of(), false, null);
            }
            ExpenseRepository expenseRepo = this.expenses;
            List<Expense> yearExpenses = expenseRepo == null ? List.of() :
                expenseRepo.findByFreelanceIdAndSpentOnBetweenOrderBySpentOnDescIdDesc(
                    freelanceId, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
            BillingIdentity billing = freelances.findById(freelanceId).map(Freelance::getBilling).orElse(null);
            boolean vatExempt = billing != null && Boolean.TRUE.equals(billing.getVatExempt());
            String siret = billing == null ? null : billing.getSiret();
            return new ExportData(issued, yearExpenses, vatExempt, siret);
        });
        if (format == Format.FEC) {
            return new ExportFile(fecName(data.siret(), year), "text/plain; charset=UTF-8",
                fec(data.issued(), data.yearExpenses(), year, data.vatExempt()).getBytes(StandardCharsets.UTF_8));
        }
        boolean english = language == DocumentLanguage.EN;
        return new ExportFile((english ? "invoices-" : "factures-") + year + ".csv", "text/csv; charset=UTF-8",
            ("﻿" + register(data.issued(), year, english)).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The year's entries, numbered in date order: each invoice in the sales journal (VE), each payment in the bank
     * journal (BQ), and each business expense in the purchases journal (AC).
     */
    private String fec(List<Invoice> issued, List<Expense> yearExpenses, int year, boolean vatExempt) {
        Map<Long, List<Invoice>> notesByInvoice = issued.stream()
            .filter(inv -> inv.isCreditNote() && inv.getCreditedInvoiceId() != null)
            .collect(Collectors.groupingBy(Invoice::getCreditedInvoiceId));
        List<Entry> entries = new ArrayList<>();
        for (Invoice invoice : issued) {
            boolean issuedInYear = invoice.getIssueDate().getYear() == year;
            LocalDate paidOn = invoice.getPaidOn();
            boolean paidInYear = !invoice.isCreditNote() && paidOn != null && paidOn.getYear() == year;
            if (!issuedInYear && !paidInYear) {
                continue;
            }
            InvoiceTotals totals = InvoiceTotals.of(invoice.getLines());
            // The entries are in euros; an invoice in another currency also gives each line's amount in it.
            InvoiceTotals euros = Objects.requireNonNullElse(InvoiceTotals.inEuros(invoice), totals);
            String currency = invoice.getCurrency() == InvoiceCurrency.EUR ? null : invoice.getCurrency().name();
            String client = name(invoice.getBuyer());
            if (issuedInYear) {
                boolean note = invoice.isCreditNote();
                List<Posting> postings = new ArrayList<>();
                postings.add(Posting.of(CLIENTS, "Clients", invoice, euros.total(), note).in(currency, totals.total()));
                postings.add(Posting.of(SERVICES, "Prestations de services", null, euros.excludingVat(), !note).in(currency, totals.excludingVat()));
                if (euros.vat().signum() != 0) {
                    postings.add(Posting.of(VAT_COLLECTED, "TVA collectée", null, euros.vat(), !note).in(currency, totals.vat()));
                }
                entries.add(new Entry(invoice.getIssueDate(), "VE", invoice.getNumber(), invoice.getIssueDate(),
                    (note ? "Avoir " : "Facture ") + invoice.getNumber() + " " + client, postings));
            }
            if (paidInYear) {
                // What was paid: partial paidAmount when still ISSUED, else invoice less credit notes issued by then.
                BigDecimal netByThen = notesByInvoice.getOrDefault(invoice.getId(), List.of()).stream()
                    .filter(note -> !note.getIssueDate().isAfter(paidOn))
                    .map(note -> InvoiceTotals.of(note.getLines()).total()).reduce(totals.total(), BigDecimal::subtract);
                BigDecimal paid = invoice.getPaidAmount() != null ?
                    invoice.getPaidAmount().min(netByThen) : netByThen;
                if (paid.signum() > 0) {
                    // At the invoice's rate: an exchange gain or loss on the day it is paid is the accountant's to record.
                    BigDecimal paidEuros = currency == null || invoice.getExchangeRate() == null ? paid :
                        InvoiceTotals.euros(paid, invoice.getExchangeRate());
                    entries.add(new Entry(paidOn, "BQ", invoice.getNumber(), paidOn, "Règlement " + invoice.getNumber() + " " + client,
                        List.of(Posting.of(BANK, "Banque", null, paidEuros, false).in(currency, paid),
                            Posting.of(CLIENTS, "Clients", invoice, paidEuros, true).in(currency, paid))));
                }
            }
        }
        for (Expense expense : yearExpenses) {
            if (expense.getAmount() == null || expense.getAmount().signum() <= 0) {
                continue;
            }
            BigDecimal total = expense.getAmount();
            // A VAT-exempt business cannot recover input VAT (445660): the full TTC goes to the charge account.
            BigDecimal rawVat = vatExempt ? BigDecimal.ZERO : Objects.requireNonNullElse(expense.getVat(), BigDecimal.ZERO);
            BigDecimal vat = rawVat.signum() < 0 ? BigDecimal.ZERO : rawVat.compareTo(total) > 0 ? total : rawVat;
            BigDecimal excludingVat = total.subtract(vat);
            String[] chargeAccount = expenseAccount(expense.getCategory());
            List<Posting> postings = new ArrayList<>();
            if (excludingVat.signum() > 0) {
                postings.add(Posting.of(chargeAccount[0], chargeAccount[1], null, excludingVat, false));
            }
            if (vat.signum() > 0) {
                postings.add(Posting.of(VAT_DEDUCTIBLE, "TVA déductible", null, vat, false));
            }
            boolean mileage = expense.getCategory() == ExpenseCategory.MILEAGE;
            postings.add(Posting.of(mileage ? OWNER_ACCOUNT : SUPPLIERS,
                mileage ? "Indemnités kilométriques" : "Fournisseurs", null, total, true));
            String piece = "NDF-" + (expense.getId() != null ? expense.getId() : expense.getSpentOn().format(FEC_DATE));
            String rawLabel = expense.getLabel() != null && !expense.getLabel().isBlank() ? expense.getLabel() :
                expense.getNotes() != null && !expense.getNotes().isBlank() ? expense.getNotes().lines().findFirst().orElse("").strip() :
                    chargeAccount[1];
            String label = rawLabel.length() > 120 ? rawLabel.substring(0, 120) : rawLabel;
            entries.add(new Entry(expense.getSpentOn(), "AC", piece, expense.getSpentOn(), label, postings));
        }
        entries.sort(Comparator.comparing(Entry::date).thenComparing(Entry::journal, Comparator.reverseOrder()).thenComparing(Entry::piece));

        StringBuilder text = new StringBuilder(String.join("\t", FEC_COLUMNS)).append(CRLF);
        int number = 0;
        for (Entry entry : entries) {
            number++;
            for (Posting posting : entry.postings()) {
                String date = entry.date().format(FEC_DATE);
                text.append(String.join("\t", entry.journal(), journalLabel(entry.journal()), String.valueOf(number),
                    date, posting.account(), posting.label(), posting.auxiliary(), fecText(posting.auxiliaryLabel()), entry.piece(),
                    entry.pieceDate().format(FEC_DATE), fecText(entry.label()), fecAmount(posting.debit()), fecAmount(posting.credit()),
                    "", "", date, posting.currency() == null ? "" : fecAmount(posting.currencyAmount()),
                    Objects.requireNonNullElse(posting.currency(), ""))).append(CRLF);
            }
        }
        return text.toString();
    }

    private static String journalLabel(String code) {
        return switch (code) {
            case "VE" -> "Ventes";
            case "AC" -> "Achats";
            default -> "Banque";
        };
    }

    /** French Plan Comptable Général (PCG) charge account number and label for each expense category. */
    private static String[] expenseAccount(ExpenseCategory category) {
        if (category == null) {
            return new String[]{"628000", "Charges diverses"};
        }
        return switch (category) {
            case EQUIPMENT -> new String[]{"606300", "Matériel informatique"};
            case OFFICE -> new String[]{"606400", "Fournitures de bureau"};
            case SOFTWARE -> new String[]{"613500", "Logiciels et abonnements"};
            case TELEWORK, COWORKING -> new String[]{"613200", "Locations immobilières"};
            case INSURANCE -> new String[]{"616000", "Primes d'assurance"};
            case TRAINING -> new String[]{"618500", "Formation professionnelle"};
            case BOOKS -> new String[]{"618100", "Documentation générale"};
            case FEES -> new String[]{"622600", "Honoraires"};
            case TRAIN, PLANE, TAXI, PUBLIC_TRANSPORT, CAR_RENTAL, FUEL, TOLLS, PARKING, TRAVEL, MILEAGE ->
                new String[]{"625100", "Voyages et déplacements"};
            case ACCOMMODATION -> new String[]{"625600", "Missions et hébergement"};
            case MEALS, CLIENT_MEALS -> new String[]{"625700", "Réceptions et repas"};
            case PHONE_INTERNET, POSTAGE -> new String[]{"626000", "Frais postaux et télécommunications"};
            case BANK_FEES -> new String[]{"627000", "Services bancaires"};
            case OTHER -> new String[]{"628000", "Charges diverses"};
        };
    }

    /** The year's invoices and credit notes, a credit note's amounts negative, then their totals. */
    private String register(List<Invoice> issued, int year, boolean english) {
        String separator = english ? "," : ";";
        StringBuilder csv = new StringBuilder(CsvText.row(separator, english ? REGISTER_EN : REGISTER_FR)).append(CRLF);
        BigDecimal[] sums = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        List<Invoice> rows = issued.stream().filter(invoice -> invoice.getIssueDate().getYear() == year)
            .sorted(Comparator.comparing(Invoice::getIssueDate).thenComparing(Invoice::getNumber)).toList();
        for (Invoice invoice : rows) {
            InvoiceTotals original = InvoiceTotals.of(invoice.getLines());
            InvoiceTotals totals = Objects.requireNonNullElse(InvoiceTotals.inEuros(invoice), original);
            boolean foreign = invoice.getCurrency() != InvoiceCurrency.EUR;
            BigDecimal sign = invoice.isCreditNote() ? BigDecimal.ONE.negate() : BigDecimal.ONE;
            BigDecimal[] amounts = {totals.excludingVat().multiply(sign), totals.vat().multiply(sign), totals.total().multiply(sign)};
            for (int i = 0; i < sums.length; i++) {
                sums[i] = sums[i].add(amounts[i]);
            }
            InvoiceBuyer buyer = Objects.requireNonNullElseGet(invoice.getBuyer(), InvoiceBuyer::new);
            csv.append(CsvText.row(separator, CsvText.text(invoice.getNumber()), kind(invoice, english), date(invoice.getIssueDate(), english),
                CsvText.text(buyer.getName()), CsvText.text(buyer.getSiren()), CsvText.text(buyer.getVatNumber()),
                CsvText.text(invoice.getProjectRole()), amount(amounts[0], english), amount(amounts[1], english), amount(amounts[2], english),
                date(invoice.getDueDate(), english), date(invoice.getPaidOn(), english), status(invoice, english),
                CsvText.text(Objects.requireNonNullElse(invoice.getCreditedNumber(), "")), foreign ? invoice.getCurrency().name() : "",
                foreign ? amount(original.total().multiply(sign), english) : "",
                foreign && invoice.getExchangeRate() != null ? exchangeRate(invoice.getExchangeRate(), english) : "")).append(CRLF);
        }
        csv.append(CsvText.row(separator, "Total", "", "", "", "", "", "", amount(sums[0], english), amount(sums[1], english),
            amount(sums[2], english), "", "", "", "", "", "", "")).append(CRLF);
        return csv.toString();
    }

    /** {@code <SIREN>FEC<closing date>.txt}, as the tax administration names it, or without the SIREN until it is known. */
    private static String fecName(String siret, int year) {
        String digits = siret == null ? null : siret.replaceAll("\\s+", "");
        return (digits != null && digits.length() >= 9 ? digits.substring(0, 9) : "") + "FEC" + year + "1231.txt";
    }

    private static String kind(Invoice invoice, boolean english) {
        if (invoice.isCreditNote()) {
            return english ? "Credit note" : "Avoir";
        }
        if (invoice.isDeposit()) {
            return english ? "Deposit invoice" : "Facture d'acompte";
        }
        return english ? "Invoice" : "Facture";
    }

    private static String exchangeRate(BigDecimal rate, boolean english) {
        String plain = rate.stripTrailingZeros().toPlainString();
        return english ? plain : plain.replace('.', ',');
    }

    private static String status(Invoice invoice, boolean english) {
        if (invoice.isCreditNote()) {
            return "";
        }
        if (invoice.getStatus() == InvoiceStatus.PAID) {
            return english ? "Paid" : "Payée";
        }
        if (invoice.getStatus() == InvoiceStatus.CREDITED) {
            return english ? "Credited" : "Annulée par avoir";
        }
        return english ? "Awaiting payment" : "En attente de paiement";
    }

    private static String name(InvoiceBuyer buyer) {
        return buyer == null || buyer.getName() == null ? "" : buyer.getName();
    }

    private static String date(LocalDate date, boolean english) {
        if (date == null) {
            return "";
        }
        return english ? date.toString() : date.format(FRENCH_DATE);
    }

    private static String amount(BigDecimal amount, boolean english) {
        String plain = amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
        return english ? plain : plain.replace('.', ',');
    }

    /** FEC amounts: a decimal comma, and zero on the side not used. */
    private static String fecAmount(BigDecimal amount) {
        return amount == null ? "0,00" : amount.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    /** FEC fields are separated by tabs and end at a line break, so neither may appear inside one. */
    private static String fecText(String value) {
        return value.replaceAll("[\\t\\r\\n]+", " ").strip();
    }

    private record Entry(LocalDate date, String journal, String piece, LocalDate pieceDate, String label, List<Posting> postings) {
        Entry {
            postings = List.copyOf(postings);
        }
    }

    /** One line of an entry: an account debited or credited, with the client's own account for the client lines. */
    private record Posting(String account, String label, String auxiliary, String auxiliaryLabel, BigDecimal debit, BigDecimal credit,
                           String currency, BigDecimal currencyAmount) {

        static Posting of(String account, String label, Invoice client, BigDecimal amount, boolean credit) {
            String auxiliary = client == null ? "" : String.format("C%06d", client.getClientId());
            String auxiliaryLabel = client == null ? "" : name(client.getBuyer());
            // FEC requires non-negative amounts on either Debit or Credit: a negative amount flips to the opposite side.
            boolean sideCredit = credit;
            BigDecimal positive = amount;
            if (positive.signum() < 0) {
                positive = positive.abs();
                sideCredit = !sideCredit;
            }
            return new Posting(account, label, auxiliary, auxiliaryLabel, sideCredit ? null : positive, sideCredit ? positive : null, null, null);
        }

        /** The same line with its amount in the invoice's currency, unless that is the euro (a null currency). */
        Posting in(String code, BigDecimal amount) {
            return code == null ? this : new Posting(account, label, auxiliary, auxiliaryLabel, debit, credit, code, amount.abs());
        }
    }
}
