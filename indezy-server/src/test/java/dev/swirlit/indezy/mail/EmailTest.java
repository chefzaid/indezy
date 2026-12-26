package dev.swirlit.indezy.mail;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EmailTest {

    @Test
    void attachmentCopiesBytesAndImplementsValueSemantics() {
        byte[] raw = {1, 2, 3};
        Email.Attachment a = new Email.Attachment("invoice.pdf", "application/pdf", raw);
        raw[0] = 9;
        a.content()[1] = 8;
        assertThat(a.content()).containsExactly(1, 2, 3);

        Email.Attachment same = new Email.Attachment("invoice.pdf", "application/pdf", new byte[] {1, 2, 3});
        assertThat(a).isEqualTo(same).hasSameHashCodeAs(same);
        assertThat(a).isNotEqualTo("other")
            .isNotEqualTo(new Email.Attachment("other.pdf", "application/pdf", new byte[] {1, 2, 3}))
            .isNotEqualTo(new Email.Attachment("invoice.pdf", "image/png", new byte[] {1, 2, 3}))
            .isNotEqualTo(new Email.Attachment("invoice.pdf", "application/pdf", new byte[] {1, 2, 4}));
        assertThat(a.toString()).isEqualTo("Attachment[fileName=invoice.pdf, contentType=application/pdf, bytes=3]");

        Email withNullAttachments = new Email("a@b.fr", "Subj", "<p>hi</p>", "hi", Map.of(), "key-1", "Alice", "reply@b.fr", null);
        assertThat(withNullAttachments.attachments()).isEmpty();
        assertThat(withNullAttachments.withAttachments(List.of(a)).attachments()).containsExactly(a);
        assertThat(withNullAttachments.toString()).isEqualTo("Email[key-1]");
    }
}
