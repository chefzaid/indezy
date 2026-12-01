package dev.swirlit.indezy.model.enums;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** Each event of an account's activity log reads as words in the app, never as its key, in English and in French. */
class AccountEventTypeTranslationsTest {

    @Test
    void namesEveryEventInBothLanguages() throws IOException {
        for (String language : new String[] {"en", "fr"}) {
            JsonNode types = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("..", "indezy-web", "src", "assets", "i18n", language + ".json")))
                .path("profile").path("activity").path("types");
            assertThat(Arrays.stream(AccountEventType.values()).map(Enum::name).filter(name -> types.path(name).asString("").isBlank()))
                .as("events without a %s label", language).isEmpty();
        }
    }
}
