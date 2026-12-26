package dev.swirlit.indezy.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OptionalPaginationTest {

    @Test
    void returnsFullListWithTotalCountWhenPageAndSizeOmitted() {
        List<String> items = List.of("a", "b", "c");
        ResponseEntity<List<String>> response = OptionalPagination.slice(items, null, null);
        assertThat(response.getBody()).containsExactly("a", "b", "c");
        assertThat(response.getHeaders().getFirst("X-Total-Count")).isEqualTo("3");
        assertThat(response.getHeaders().getFirst("X-Page")).isNull();
    }

    @Test
    void slicesRequestedPageAndRejectsInvalidBounds() {
        List<String> items = List.of("a", "b", "c", "d", "e");
        ResponseEntity<List<String>> page1 = OptionalPagination.slice(items, 1, 2);
        assertThat(page1.getBody()).containsExactly("c", "d");
        assertThat(page1.getHeaders().getFirst("X-Total-Count")).isEqualTo("5");
        assertThat(page1.getHeaders().getFirst("X-Page")).isEqualTo("1");
        assertThat(page1.getHeaders().getFirst("X-Page-Size")).isEqualTo("2");

        ResponseEntity<List<String>> emptyTail = OptionalPagination.slice(items, 5, 2);
        assertThat(emptyTail.getBody()).isEmpty();
        assertThat(emptyTail.getHeaders().getFirst("X-Total-Count")).isEqualTo("5");

        ResponseEntity<List<String>> hugePage = OptionalPagination.slice(items, Integer.MAX_VALUE, 200);
        assertThat(hugePage.getBody()).isEmpty();
        assertThat(hugePage.getHeaders().getFirst("X-Total-Count")).isEqualTo("5");

        // Only page given -> default size; only size given -> page 0
        ResponseEntity<List<String>> defaultSize = OptionalPagination.slice(items, 0, null);
        assertThat(defaultSize.getBody()).hasSize(5);
        ResponseEntity<List<String>> defaultPage = OptionalPagination.slice(items, null, 2);
        assertThat(defaultPage.getBody()).containsExactly("a", "b");

        assertThatThrownBy(() -> OptionalPagination.slice(items, -1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OptionalPagination.slice(items, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OptionalPagination.slice(items, 0, 201)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void encodesFrenchAccentedFilenamesWithoutThrowingInPdfResponses() {
        ResponseEntity<byte[]> response = PdfResponses.attachment("note-de-frais-été-2026.pdf", "application/pdf", new byte[]{1, 2});
        assertThat(response.getHeaders().getFirst("Content-Disposition")).contains("filename*=UTF-8''");
    }
}
