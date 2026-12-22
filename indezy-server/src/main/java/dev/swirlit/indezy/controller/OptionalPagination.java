package dev.swirlit.indezy.controller;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;

import java.util.List;

/**
 * Optional backwards-compatible pagination for list endpoints: when {@code page} and {@code size} are both omitted,
 * the full list is returned unchanged alongside {@code X-Total-Count}; when either is provided, the list is sliced
 * safely (or queried directly with {@link #pageRequest}) with {@code X-Total-Count}, {@code X-Page}, and {@code X-Page-Size} headers.
 */
public final class OptionalPagination {

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 200;

    private OptionalPagination() {
    }

    /** Validated {@link PageRequest} when either {@code page} or {@code size} is supplied; {@code null} when both are omitted. */
    public static PageRequest pageRequest(Integer page, Integer size) {
        if (page == null && size == null) {
            return null;
        }
        int pageIndex = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageIndex < 0) {
            throw new IllegalArgumentException("Page index must be 0 or greater");
        }
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_SIZE);
        }
        return PageRequest.of(pageIndex, pageSize);
    }

    /** Wraps a DB-level {@link Page} with {@code X-Total-Count}, {@code X-Page}, and {@code X-Page-Size} headers. */
    public static <T> ResponseEntity<List<T>> page(Page<T> result) {
        return ResponseEntity.ok()
            .header("X-Total-Count", String.valueOf(result.getTotalElements()))
            .header("X-Page", String.valueOf(result.getNumber()))
            .header("X-Page-Size", String.valueOf(result.getSize()))
            .body(result.getContent());
    }

    public static <T> ResponseEntity<List<T>> slice(List<T> items, Integer page, Integer size) {
        int total = items.size();
        PageRequest request = pageRequest(page, size);
        if (request == null) {
            return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(total))
                .body(items);
        }
        int pageIndex = request.getPageNumber();
        int pageSize = request.getPageSize();
        int from = (int) Math.min((long) pageIndex * pageSize, total);
        int to = (int) Math.min((long) from + pageSize, total);
        return ResponseEntity.ok()
            .header("X-Total-Count", String.valueOf(total))
            .header("X-Page", String.valueOf(pageIndex))
            .header("X-Page-Size", String.valueOf(pageSize))
            .body(items.subList(from, to));
    }
}
