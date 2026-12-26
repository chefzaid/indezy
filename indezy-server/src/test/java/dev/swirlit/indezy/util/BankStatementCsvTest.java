package dev.swirlit.indezy.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class BankStatementCsvTest {

    @Test
    void readsTheCreditsOfAFrenchBanksExportPastItsPreamble() {
        String statement = """
            ﻿Compte de chèques;FR76 3000 6000 0112 3456 7890 189
            Solde au 23/11/2026;12 345,67
            Date opération;Libellé;Montant (EUR)
            20/11/2026;"VIR SEPA CONSEIL; FACT F2026-0001";"1 234,56"
            21/11/2026;PRLV FREE MOBILE;-19,99
            22/11/26;VIR RECU;+450,00 €
            pas une date;VIR;10,00
            """;
        assertThat(BankStatementCsv.credits(statement)).containsExactly(
            new BankStatementCsv.Credit(LocalDate.of(2026, 11, 20), "VIR SEPA CONSEIL; FACT F2026-0001", new BigDecimal("1234.56")),
            new BankStatementCsv.Credit(LocalDate.of(2026, 11, 22), "VIR RECU", new BigDecimal("450.00")));
    }

    @Test
    void readsACreditColumnAndAnEnglishExportWithCommas() {
        String split = "Date,Description,Debit,Credit\n2026-11-20,Card payment,12.50,\n2026-11-21,Transfer from ACME,,\"1,200.00\"\n";
        assertThat(BankStatementCsv.credits(split)).containsExactly(
            new BankStatementCsv.Credit(LocalDate.of(2026, 11, 21), "Transfer from ACME", new BigDecimal("1200.00")));
        assertThat(BankStatementCsv.credits("Date\tLabel\tAmount\n20.11.2026\tIn\t99.9\n")).singleElement()
            .extracting(BankStatementCsv.Credit::amount).isEqualTo(new BigDecimal("99.9"));
    }

    @Test
    void readsNothingWithoutAHeaderItKnows() {
        assertThat(BankStatementCsv.credits("a;b;c\n1;2;3\n")).isEmpty();
        assertThat(BankStatementCsv.credits(null)).isEmpty();
        assertThat(BankStatementCsv.amount("abc")).isNull();
        assertThat(BankStatementCsv.amount("1.234,5")).isEqualTo(new BigDecimal("1234.5"));
        assertThat(BankStatementCsv.date("31/02/2026")).isNull();
    }

    @Test
    void coversCombinedLabelsEscapedQuotesLineEndingsDuplicateHeadersShortRowsAndMaxLines() {
        // Duplicate counterparty/label deduped case-insensitively + empty reference skipped + escaped quotes + short row + CRLF/CR
        String dated = "Date;Contrepartie;Libellé;Référence;Montant;Montant2\r\n" +
            "20/11/2026;Acme;\"ACME\";;\"100,00\";999\r" +
            "21/11/2026;Beta;\"Facture \"\"F1\"\"\";REF1;200,00\r\n" +
            "22/11/2026;ShortRow\r\n" +
            "23/11/2026;Gamma;\"QuotedEnd\";;\"50,00\"";
        java.util.List<BankStatementCsv.Credit> parsed = BankStatementCsv.credits(dated);
        assertThat(parsed).hasSize(3);
        assertThat(parsed.get(0).label()).isEqualTo("Acme");
        assertThat(parsed.get(1).label()).isEqualTo("Beta — Facture \"F1\" — REF1");

        // Trailing lone CR & trailing quote at very end of input
        assertThat(BankStatementCsv.splitRows("a;b\r")).containsExactly("a;b");
        assertThat(BankStatementCsv.splitRows("\"a\"")).containsExactly("\"a\"");

        // Duplicate Credit header, missing labels header, missing amount header
        assertThat(BankStatementCsv.credits("Date,Label,Credit,Credit2\n2026-11-20,Pay,50.00,10.00\n")).hasSize(1);
        assertThat(BankStatementCsv.credits("Date;Amount\n20/11/2026;100\n")).isEmpty();
        assertThat(BankStatementCsv.credits("Date;Libellé\n20/11/2026;Test\n")).isEmpty();

        // Exceeding MAX_LINES stops collecting rows cleanly
        StringBuilder huge = new StringBuilder("Date;Libellé;Montant\n");
        for (int i = 0; i < BankStatementCsv.MAX_LINES + 5; i++) {
            huge.append("20/11/2026;Row ").append(i).append(";10,00\n");
        }
        assertThat(BankStatementCsv.credits(huge.toString())).hasSize(BankStatementCsv.MAX_LINES - 1);
    }
}
