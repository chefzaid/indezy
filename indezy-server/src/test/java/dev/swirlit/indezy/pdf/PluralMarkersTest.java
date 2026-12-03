package dev.swirlit.indezy.pdf;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A count in a document or an email reads "1 opportunity" or "3 opportunities" ({@link dev.swirlit.indezy.util.Plural}),
 * never "3 opportunit(ies)": no string literal of the documents' and emails' code marks a plural so.
 */
class PluralMarkersTest {

    private static final Pattern MARKED = Pattern.compile("\"[^\"\\n]*\\w\\((?:s|es|ies|e|x)\\)[^\"\\n]*\"");

    @Test
    void noDocumentOrEmailTextMarksAPluralWithParentheses() throws IOException {
        List<String> marked;
        try (Stream<Path> files = Stream.of("pdf", "mail").flatMap(PluralMarkersTest::sources)) {
            marked = files.flatMap(PluralMarkersTest::lines).filter(line -> MARKED.matcher(line).find()).toList();
        }
        assertThat(marked).isEmpty();
    }

    private static Stream<Path> sources(String folder) {
        try {
            return Files.walk(Path.of("src/main/java/dev/swirlit/indezy", folder)).filter(path -> path.toString().endsWith(".java")).toList().stream();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Stream<String> lines(Path path) {
        try {
            return Files.readAllLines(path).stream().filter(line -> !line.strip().startsWith("//") && !line.contains("log."))
                .map(line -> path.getFileName() + ": " + line.strip());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
