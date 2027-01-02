package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.AdminDtos;
import dev.swirlit.indezy.dto.OfferSiteHealthDto;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Validated
@RequestMapping("/admin")
@RequiredArgsConstructor
@Tag(name = "Administration", description = "Usage, accounts, AI spend, scraper health and features, for the administrators named in INDEZY_ADMIN_EMAILS")
public class AdminController {

    private final AdminService admin;
    private final dev.swirlit.indezy.service.HelpFeedbackService helpFeedback;

    @Operation(summary = "Accounts, sign-ups and the workspaces using each feature")
    @GetMapping("/overview")
    public AdminDtos.Overview overview() {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return admin.overview();
    }

    @Operation(summary = "How the help articles' readers answered Was this helpful? in the last 90 days, the most answered first")
    @GetMapping("/help-feedback")
    public List<dev.swirlit.indezy.service.HelpFeedbackService.Totals> helpFeedback() {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return helpFeedback.totals();
    }

    @Operation(summary = "Monthly AI spend breakdown across features and top accounts")
    @GetMapping("/ai-spend")
    public AdminDtos.AiSpendSummary aiSpend(@RequestParam(required = false) @Size(max = 20) String month) {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return admin.aiSpend(month);
    }

    @Operation(summary = "Offer scraper and job board site health overview")
    @GetMapping("/offer-sites")
    public OfferSiteHealthDto offerSites() {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return admin.offerSiteHealth(adminId);
    }

    @Operation(summary = "Accounts whose email or name holds the text, optionally filtered by status, newest first, 20 a page")
    @GetMapping("/accounts")
    public AdminDtos.AccountPage accounts(@RequestParam(required = false) @Size(max = 120) String query,
                                          @RequestParam(required = false) @Size(max = 30) String status,
                                          @RequestParam(defaultValue = "0") @Min(0) @jakarta.validation.constraints.Max(10_000) int page) {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return admin.accounts(query, status, page);
    }

    @Operation(summary = "Disable an account: it can no longer sign in and its tokens stop working",
        description = "409 for an administrator's account")
    @PostMapping("/accounts/{id}/disable")
    public AdminDtos.Account disable(@PathVariable Long id, @RequestParam(required = false) Long version) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return version == null ? admin.setDisabled(adminId, id, true) : admin.setDisabled(adminId, id, true, version);
    }

    @Operation(summary = "Enable a disabled account again")
    @PostMapping("/accounts/{id}/enable")
    public AdminDtos.Account enable(@PathVariable Long id, @RequestParam(required = false) Long version) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return version == null ? admin.setDisabled(adminId, id, false) : admin.setDisabled(adminId, id, false, version);
    }

    @Operation(summary = "Revoke all active sessions of an account (force sign-out)")
    @PostMapping("/accounts/{id}/sign-out")
    public AdminDtos.Account forceSignOut(@PathVariable Long id, @RequestParam(required = false) Long version) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return version == null ? admin.forceSignOut(adminId, id) : admin.forceSignOut(adminId, id, version);
    }

    @Operation(summary = "Reset two-factor authentication (TOTP & recovery codes) for an account")
    @PostMapping("/accounts/{id}/reset-2fa")
    public AdminDtos.Account resetTwoFactor(@PathVariable Long id, @RequestParam(required = false) Long version) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return version == null ? admin.resetTwoFactor(adminId, id) : admin.resetTwoFactor(adminId, id, version);
    }

    @Operation(summary = "Resend the email verification link for an unverified account")
    @PostMapping("/accounts/{id}/resend-verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resendVerification(@PathVariable Long id) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        admin.resendVerification(adminId, id);
    }

    @Operation(summary = "Every feature that can be turned off, and whether it is on")
    @GetMapping("/features")
    public List<AdminDtos.FeatureState> features() {
        admin.requireAdmin(SecurityUtils.getCurrentUserId());
        return admin.features();
    }

    @Operation(summary = "Turn a feature on or off for everyone, without redeploying")
    @PutMapping("/features/{flag}")
    public List<AdminDtos.FeatureState> setFeature(@PathVariable FeatureFlag flag, @Valid @RequestBody AdminDtos.FeatureUpdate update) {
        Long adminId = SecurityUtils.getCurrentUserId();
        admin.requireAdmin(adminId);
        return admin.setFeature(adminId, flag, update.enabled(), update.version());
    }
}
