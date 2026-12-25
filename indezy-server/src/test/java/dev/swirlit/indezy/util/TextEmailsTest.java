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
    }
}
