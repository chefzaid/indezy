package dev.swirlit.indezy.model.enums;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each event of an account's activity log, and each way a session was opened, reads as words in the app, never as its key,
 * in English and in French.
 */
class AccountEventTypeTranslationsTest {

    @Test
    void namesEveryEventAndSignInMethodInBothLanguages() throws IOException {
        for (String language : new String[] {"en", "fr"}) {
            JsonNode profile = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("..", "indezy-web", "src", "assets", "i18n", language + ".json"))).path("profile");
            assertThat(unlabelled(AccountEventType.values(), profile.path("activity").path("types")))
                .as("events without a %s label", language).isEmpty();
            assertThat(unlabelled(SignInMethod.values(), profile.path("sessions").path("methods")))
                .as("sign-in methods without a %s label", language).isEmpty();
        }
    }

    private static java.util.List<String> unlabelled(Enum<?>[] values, JsonNode labels) {
        return Arrays.stream(values).map(Enum::name).filter(name -> labels.path(name).asString("").isBlank()).toList();
    }
}
