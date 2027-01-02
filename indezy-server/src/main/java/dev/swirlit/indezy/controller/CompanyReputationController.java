package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CompanyReputationService;
import dev.swirlit.indezy.service.CompanyWatchService;
import dev.swirlit.indezy.service.ReputationAiService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Searchable 360° Company & ESN Reputation Hub, Community Leaderboards, Watchlist, AI Consensus, and CRM import. */
@RestController
@RequestMapping("/network/companies")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Company reputation hub", description = "Searchable 360° reputation profiles, leaderboards, watchlist, AI consensus, and CRM import")
public class CompanyReputationController {

    private final CompanyReputationService service;
    private final CompanyWatchService watches;
    private final ReputationAiService reputationAi;
    private final AccessGuard accessGuard;

    @Operation(summary = "Search companies and ESNs across community reviews, ESN scorecards, and INSEE Sirene")
    @GetMapping
    public List<CompanyReputationDtos.CompanySummary> search(
        @RequestParam(required = false) @jakarta.validation.constraints.Size(max = 200) String q,
        @RequestParam(required = false) NetworkReviewKind kind,
        @RequestParam(required = false) @jakarta.validation.constraints.DecimalMin("0.0") @jakarta.validation.constraints.DecimalMax("5.0") Double minRating,
        @RequestParam(required = false) @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(365) Integer maxPaymentDays,
        @RequestParam(defaultValue = "false") boolean withReviewsOnly) {
        return service.search(SecurityUtils.getCurrentUserId(), workspace(), q, kind, minRating, maxPaymentDays, withReviewsOnly);
    }

    @Operation(summary = "Community leaderboards (fastest-paying ESNs, top-rated clients, most transparent ESNs, red-flag watchlist)")
    @GetMapping("/leaderboards")
    public CompanyReputationDtos.Leaderboards leaderboards() {
        return service.leaderboards(SecurityUtils.getCurrentUserId(), workspace());
    }

    @Operation(summary = "Compact reputation badge lookup by company name and/or SIREN")
    @GetMapping("/lookup")
    public CompanyReputationDtos.CompanySummary lookup(@RequestParam(required = false) @jakarta.validation.constraints.Size(max = 200) String name,
                                                       @RequestParam(required = false) @jakarta.validation.constraints.Size(max = 20) String siren) {
        return service.lookup(SecurityUtils.getCurrentUserId(), workspace(), name, siren);
    }

    @Operation(summary = "List companies and ESNs watched by the current member")
    @GetMapping("/watchlist")
    public List<CompanyReputationDtos.WatchedCompany> watchlist() {
        return watches.list(SecurityUtils.getCurrentUserId(), workspace());
    }

    @Operation(summary = "Watch a company or ESN for new community reviews")
    @PostMapping("/watchlist")
    public CompanyReputationDtos.WatchedCompany watch(@Valid @RequestBody CompanyReputationDtos.WatchRequest request) {
        return watches.watch(SecurityUtils.getCurrentUserId(), workspace(), request);
    }

    @Operation(summary = "Stop watching a company or ESN")
    @DeleteMapping("/watchlist/{companyKey}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unwatch(@PathVariable @Size(max = 120) String companyKey) {
        watches.unwatch(SecurityUtils.getCurrentUserId(), companyKey);
    }

    @Operation(summary = "Full 360° company reputation profile (dual-lens: Indezy freelancer reviews + public open data)")
    @GetMapping("/{companyKey}")
    public CompanyReputationDtos.CompanyProfile profile(@PathVariable @Size(max = 120) String companyKey) {
        return service.profile(SecurityUtils.getCurrentUserId(), workspace(), companyKey);
    }

    @Operation(summary = "Generate (or serve cached) AI consensus brief over >= 3 Indezy reviews")
    @PostMapping("/{companyKey}/ai-summary")
    public CompanyReputationDtos.ReputationBrief aiSummary(@PathVariable @Size(max = 120) String companyKey) {
        return reputationAi.summarize(SecurityUtils.getCurrentUserId(), workspace(), companyKey);
    }

    @Operation(summary = "Add a company from the Reputation Hub into the user's private CRM (idempotent)")
    @PostMapping("/add-to-crm")
    public CompanyReputationDtos.AddToCrmResponse addToCrm(@Valid @RequestBody CompanyReputationDtos.AddToCrmRequest request) {
        return service.addToCrm(SecurityUtils.getCurrentUserId(), workspace(), request);
    }

    private Long workspace() {
        return accessGuard.requireWorkspace(null);
    }
}
