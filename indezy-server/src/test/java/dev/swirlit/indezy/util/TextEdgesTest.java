package dev.swirlit.indezy.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TextEdgesTest {

    @Test
    void stripsTheGivenCharactersFromTheEnd() {
        assertThat(TextEdges.stripEnd("https://exemple.fr/page).;", ".,;)")).isEqualTo("https://exemple.fr/page");
        assertThat(TextEdges.stripEnd("Formation :\t ", TextEdges.WHITESPACE + ":")).isEqualTo("Formation");
        assertThat(TextEdges.stripEnd("...", ".")).isEmpty();
        assertThat(TextEdges.stripEnd("", ".")).isEmpty();
        assertThat(TextEdges.stripEnd("a.b", ".")).isEqualTo("a.b");
    }

    @Test
    void stripsTheGivenCharactersFromBothEnds() {
        assertThat(TextEdges.strip(" – (Master, ", TextEdges.WHITESPACE + "(),–-")).isEqualTo("Master");
        assertThat(TextEdges.strip("--", "-")).isEmpty();
        assertThat(TextEdges.strip("a-b", "-")).isEqualTo("a-b");
    }

    @Test
    void keepsTheTextUpToTheFirstGivenCharacter() {
        assertThat(TextEdges.upToAny("Anglais : courant", ":(–-")).isEqualTo("Anglais ");
        assertThat(TextEdges.upToAny("Espagnol (notions)", ":(–-")).isEqualTo("Espagnol ");
        assertThat(TextEdges.upToAny("Allemand", ":(–-")).isEqualTo("Allemand");
    }
}
