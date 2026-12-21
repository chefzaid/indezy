package dev.swirlit.indezy.controller;

import org.springframework.http.ResponseEntity;

import java.util.List;

/**
 * Optional backwards-compatible pagination for list endpoints: when {@code page} and {@code size} are both omitted,
 * the full list is returned unchanged alongside {@code X-Total-Count}; when either is provided, the list is sliced
 * safely with {@code X-Total-Count}, {@code X-Page}, and {@code X-Page-Size} headers.
 */
public final class OptionalPagination {

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 200;

    private OptionalPagination() {
    }

    public static <T> ResponseEntity<List<T>> slice(List<T> items, Integer page, Integer size) {
        int total = items.size();
        if (page == null && size == null) {
            return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(total))
                .body(items);
        }
        int pageIndex = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageIndex < 0) {
            throw new IllegalArgumentException("Page index must be 0 or greater");
        }
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_SIZE);
        }
        int from = Math.min(pageIndex * pageSize, total);
        int to = Math.min(from + pageSize, total);
        return ResponseEntity.ok()
            .header("X-Total-Count", String.valueOf(total))
            .header("X-Page", String.valueOf(pageIndex))
            .header("X-Page-Size", String.valueOf(pageSize))
            .body(items.subList(from, to));
    }
}
