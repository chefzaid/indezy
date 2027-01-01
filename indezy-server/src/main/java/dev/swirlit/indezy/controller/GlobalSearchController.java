package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.GlobalSearchResultDto;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.GlobalSearchService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/search")
@RequiredArgsConstructor
@Validated
@Tag(name = "Search", description = "Search the workspace from anywhere")
public class GlobalSearchController {

    private static final int MAX_QUERY_LENGTH = 200;

    private final GlobalSearchService searchService;
    private final AccessGuard accessGuard;

    @Operation(summary = "Search the workspace's opportunities, clients, contacts and notes, and the network's members, posts and one's messages, at once",
        description = "Accents and case aside, every word typed must appear in one field; at most 8 hits of each kind")
    @GetMapping
    public GlobalSearchResultDto search(@RequestParam @Size(max = MAX_QUERY_LENGTH) String q, @RequestParam(required = false) Long freelanceId) {
        if (q != null && q.length() > MAX_QUERY_LENGTH) {
            throw new IllegalArgumentException("Search query must be at most " + MAX_QUERY_LENGTH + " characters");
        }
        // An API token reads the workspace only, never the member network.
        Long member = SecurityUtils.isApiTokenRequest() ? null : SecurityUtils.findCurrentUserId().orElse(null);
        return searchService.search(accessGuard.requireWorkspace(freelanceId), member, q);
    }
}
