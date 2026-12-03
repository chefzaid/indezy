package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class EmailHtmlTest {

    @Test
    void declaresTheEmailsLanguageAndEncodingAroundAFragmentOrADocument() {
        assertThat(EmailHtml.document("<p>Bonjour,</p>", DocumentLanguage.FR))
            .isEqualTo("<!doctype html><html lang=\"fr\"><head><meta charset=\"utf-8\"></head><body><p>Bonjour,</p></body></html>");
        assertThat(EmailHtml.document(SavedSearchEmailComposer.page(new StringBuilder("<p>Hello,</p>")), DocumentLanguage.EN))
            .startsWith("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"></head><body style=")
            .contains("<p>Hello,</p>").endsWith("</body></html>").containsOnlyOnce("<html");
    }

    @Test
    void everyEmailIsSentAsADocumentInItsLanguage() throws IOException {
        Pattern email = Pattern.compile("new Email\\(([^;]*?);", Pattern.DOTALL);
        List<String> bare;
        try (Stream<Path> files = Files.list(Path.of("src/main/java/dev/swirlit/indezy/mail"))) {
            bare = files.filter(path -> path.toString().endsWith("Composer.java")).flatMap(path -> {
                try {
                    Matcher calls = email.matcher(Files.readString(path));
                    return calls.results().map(call -> call.group(1)).filter(call -> !call.contains("EmailHtml.document("))
                        .map(call -> path.getFileName() + ": " + call.strip());
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).toList();
        }
        assertThat(bare).isEmpty();
    }
}
