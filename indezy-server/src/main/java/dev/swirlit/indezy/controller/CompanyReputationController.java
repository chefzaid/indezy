package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.CompanyReputationDtos;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.CompanyReputationService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Searchable 360° Company & ESN Reputation Hub, Community Leaderboards, and 1-click CRM import. */
@RestController
@RequestMapping("/network/companies")
@RequiredArgsConstructor
@Tag(name = "Company reputation hub", description = "Searchable 360° reputation profiles, leaderboards, and CRM import")
public class CompanyReputationController {

    private final CompanyReputationService service;
    private final AccessGuard accessGuard;

    @Operation(summary = "Search companies and ESNs across community reviews, ESN scorecards, and INSEE Sirene")
    @GetMapping
    public List<CompanyReputationDtos.CompanySummary> search(
        @RequestParam(required = false) String q,
        @RequestParam(required = false) NetworkReviewKind kind,
        @RequestParam(required = false) Double minRating,
        @RequestParam(required = false) Integer maxPaymentDays,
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
    public CompanyReputationDtos.CompanySummary lookup(@RequestParam(required = false) String name,
                                                       @RequestParam(required = false) String siren) {
        return service.lookup(SecurityUtils.getCurrentUserId(), workspace(), name, siren);
    }

    @Operation(summary = "Full 360° company reputation profile (dual-lens: Indezy freelancer reviews + public open data)")
    @GetMapping("/{companyKey}")
    public CompanyReputationDtos.CompanyProfile profile(@PathVariable String companyKey) {
        return service.profile(SecurityUtils.getCurrentUserId(), workspace(), companyKey);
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
