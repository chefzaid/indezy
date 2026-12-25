package dev.swirlit.indezy.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BankStatementCsvBranchTest {

    @Test
    void coversHeaderSynonymsSidesSeparatorsAndSignHandling() {
        assertThat(BankStatementCsv.credits(null)).isEmpty();
        assertThat(BankStatementCsv.credits("no;matching;headers\n1;2;3")).isEmpty();

        // Tab-separated with side=sens, counterparty=tiers, label=motif, reference=communication, amount=montant
        String tabCsv = "Date\tSens\tTiers\tMotif\tCommunication\tMontant\r\n" +
            "\r\n" +
            "15/10/2026\tDebit\tEDF\tFacture\tREF1\t100,00 €\r\n" +
            "16/10/2026\tCredit\tAcme\tAcme\tINV-1\t-1 200,50 EUR\r\n" +
            "17/10/2026\tOther\tBeta\tVirement\t\t-50,00\r\n" +
            "18/10/2026\tCredit\tGamma\t\"Line1\nLine2\"\tREF-2\t+500.25 USD\r\n" +
            "bad-date\tCredit\tDelta\tTest\t\t100,00\r\n" +
            "19/10/2026\tCredit\tEps\tZero\t\t0,00\r\n";
        List<BankStatementCsv.Credit> tabCredits = BankStatementCsv.credits(tabCsv);
        assertThat(tabCredits).hasSize(2);
        assertThat(tabCredits.get(0).label()).isEqualTo("Acme — INV-1");
        assertThat(tabCredits.get(0).amount()).isEqualByComparingTo("1200.50");
        assertThat(tabCredits.get(1).label()).isEqualTo("Gamma — Line1 Line2 — REF-2");
        assertThat(tabCredits.get(1).amount()).isEqualByComparingTo("500.25");

        // Credit-only column with negative sign negated + escaped quotes in rows & fields
        String creditOnly = "Date;Side;Counterparty;Label;Reference;Credit\n" +
            "2026-10-15T14:23:00Z;in;\"Acme \"\"SAS\"\"\";\"Pay\r\n\"\"ok\"\"\";R1;-2,500.75\n";
        List<BankStatementCsv.Credit> cr = BankStatementCsv.credits(creditOnly);
        assertThat(cr).hasSize(1);
        assertThat(cr.getFirst().date()).isEqualTo(LocalDate.of(2026, 10, 15));
        assertThat(cr.getFirst().amount()).isEqualByComparingTo("2500.75");

        // Alternative column header names (direction, type, credit debit, debit credit, beneficiaire, nom, name,
        // contrepartie, description, intitule, detail, operation, amount)
        String[] headerVariants = {
            "Date,Direction,Beneficiaire,Description,Amount\n2026-10-01 09:00,credit,ClientA,DescA,100.00",
            "Date;Type;Nom;Intitule;Montant\n1/10/2026;in;ClientB;IntitB;200,00",
            "Date;Credit Debit;Name;Detail;Amount\n01-10-2026;c;ClientC;DetC;300.00",
            "Date;Debit Credit;Contrepartie;Operation;Amount\n01.10.2026;deposit;ClientD;OpD;400.00",
            "Date;Libelle;Montant\n01/10/26;LibE;500,00"
        };
        for (String variant : headerVariants) {
            assertThat(BankStatementCsv.credits(variant)).hasSize(1);
        }

        // Direct helpers: date, amount, splitRows with bare \r
        assertThat(BankStatementCsv.date("   ")).isNull();
        assertThat(BankStatementCsv.date("not-a-date")).isNull();
        assertThat(BankStatementCsv.date("15/10/2026 08:30")).isEqualTo(LocalDate.of(2026, 10, 15));
        assertThat(BankStatementCsv.amount("   €")).isNull();
        assertThat(BankStatementCsv.amount("abc")).isNull();
        assertThat(BankStatementCsv.amount("1.234,56 CHF")).isEqualByComparingTo(new BigDecimal("1234.56"));
        assertThat(BankStatementCsv.amount("1,234.56 GBP")).isEqualByComparingTo(new BigDecimal("1234.56"));
        assertThat(BankStatementCsv.splitRows("a\rb\r\nc")).containsExactly("a", "b", "c");
    }
}
