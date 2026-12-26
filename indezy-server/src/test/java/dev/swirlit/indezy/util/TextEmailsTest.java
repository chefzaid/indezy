package dev.swirlit.indezy.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TextEmailsTest {

    @Test
    void findsStripsAndRejectsMalformedAddresses() {
        assertThat(TextEmails.findAll(null)).isEmpty();
        assertThat(TextEmails.findAll("")).isEmpty();
        assertThat(TextEmails.findAll("no at sign here")).isEmpty();
        assertThat(TextEmails.contains("hello@")).isFalse();
        assertThat(TextEmails.contains("@domain.com")).isFalse();
        assertThat(TextEmails.contains("a@b")).isFalse();
        assertThat(TextEmails.contains("a@b.c")).isFalse();
        assertThat(TextEmails.contains("a@bad..com")).isFalse();
        assertThat(TextEmails.contains("a@-bad.com")).isFalse();
        assertThat(TextEmails.contains("a@b.c-d")).isFalse();
        assertThat(TextEmails.contains("éa@b.com")).isFalse();

        assertThat(TextEmails.first("Contact: Jean <jean.o'neil+tag@sub.acme-fr.com>."))
            .contains("jean.o'neil+tag@sub.acme-fr.com");
        assertThat(TextEmails.contains("Email: a@b.com and c@d.fr.")).isTrue();
        assertThat(TextEmails.findAll("a@b.com, c@d.fr")).hasSize(2);
        assertThat(TextEmails.strip("Mail a@b.com please")).isEqualTo("Mail   please");
        assertThat(TextEmails.strip("No mail")).isEqualTo("No mail");
        assertThat(TextEmails.strip(null)).isNull();
        assertThat(TextEmails.strip("")).isEmpty();

        // Trailing hyphens/dots, Unicode boundary after domain, uppercase/digit local/domain/TLD, leading dot domain, all-dash domain
        assertThat(TextEmails.first("a@b.comé")).isEmpty();
        assertThat(TextEmails.first("a@.b.com")).isEmpty();
        assertThat(TextEmails.first("a@---")).isEmpty();
        assertThat(TextEmails.first("a@b.c_d")).isEmpty();
        assertThat(TextEmails.first("a@b.com-")).contains("a@b.com");
        assertThat(TextEmails.first("USER_1%2+3-4.5'6@SUB1-2.EX1.COM")).contains("USER_1%2+3-4.5'6@SUB1-2.EX1.COM");
        assertThat(TextEmails.first("x@y.a9")).contains("x@y.a9");
        assertThat(TextEmails.first("a@b.com trailing text")).contains("a@b.com");
        assertThat(TextEmails.first("bad@x and ok@example.org")).contains("ok@example.org");
    }
}
