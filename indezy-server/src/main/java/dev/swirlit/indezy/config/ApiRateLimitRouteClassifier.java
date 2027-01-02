package dev.swirlit.indezy.config;

import dev.swirlit.indezy.config.ApiRateLimitFilter.Tier;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;

import java.util.Locale;

/**
 * Route tier classification and token-safe path redaction extracted from {@link ApiRateLimitFilter}.
 */
final class ApiRateLimitRouteClassifier {

    private ApiRateLimitRouteClassifier() {
    }

    /** Logs at most the first two static path segments so capability tokens in /public/... URLs never reach logs. */
    static String redactPath(String path) {
        if (path == null || path.isBlank() || "/".equals(path)) {
            return "/";
        }
        String[] parts = path.split("/");
        StringBuilder out = new StringBuilder();
        int kept = 0;
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (kept >= 2) {
                out.append("/...");
                break;
            }
            // Redact numeric IDs or long token-like segments even in position 2
            if (kept == 1 && (part.matches("\\d+") || part.length() > 24 || part.contains("."))) {
                out.append("/...");
                break;
            }
            out.append('/').append(part);
            kept++;
        }
        return out.isEmpty() ? "/" : out.toString();
    }

    static Tier classify(HttpServletRequest request, String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.startsWith("/public/") || lower.equals("/public") || lower.startsWith("/auth/")) {
            if (isHeavyPublic(lower, request.getMethod())) {
                return Tier.PUBLIC_HEAVY;
            }
            return Tier.PUBLIC;
        }
        if (isAiApi(lower)) {
            return Tier.AI;
        }
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/")) {
            return Tier.UPLOAD;
        }
        if (isHeavyApi(lower, request.getMethod())) {
            return Tier.HEAVY;
        }
        return Tier.GENERAL;
    }

    private static boolean isAiApi(String lower) {
        return lower.startsWith("/ai/") ||
            lower.endsWith("/ai-review") ||
            lower.endsWith("/ai-summary") ||
            lower.endsWith("/contract-analysis") ||
            lower.endsWith("/mission-log/synthesize") ||
            (lower.startsWith("/network/reviews/client/") && lower.endsWith("/polish")) ||
            (lower.startsWith("/users/cv-profiles/") && lower.endsWith("/translate")) ||
            (lower.startsWith("/expenses/receipts/") && lower.endsWith("/reading"));
    }

    private static boolean isHeavyPublic(String lower, String method) {
        boolean write = HttpMethod.POST.matches(method) || HttpMethod.PUT.matches(method) || HttpMethod.PATCH.matches(method);
        return lower.endsWith("/pdf") ||
            lower.endsWith("/cv.pdf") ||
            lower.endsWith(".ics") ||
            lower.startsWith("/public/booking/ics/") ||
            lower.startsWith("/public/compliance-packs") ||
            lower.startsWith("/public/cv-shares/dossier") ||
            (lower.startsWith("/public/mission-portal/") && lower.contains("/compliance/")) ||
            lower.startsWith("/public/calculators") ||
            lower.startsWith("/public/tools/facturx-check") ||
            lower.startsWith("/public/market-report") ||
            lower.startsWith("/public/network-files") ||
            (lower.startsWith("/public/help/") && lower.endsWith("/feedback")) ||
            lower.startsWith("/auth/") ||
            (write && (lower.startsWith("/public/testimonials") ||
                lower.equals("/public/activity-reports/decision") ||
                (lower.startsWith("/public/mission-portal/") && lower.endsWith("/decision")) ||
                lower.startsWith("/public/booking/") ||
                lower.startsWith("/public/emails/object/") ||
                lower.startsWith("/public/network-invitations") ||
                lower.contains("/unsubscribe") ||
                lower.equals("/public/support/requests")));
    }

    private static boolean isHeavyApi(String lower, String method) {
        boolean get = HttpMethod.GET.matches(method);
        boolean post = HttpMethod.POST.matches(method);
        boolean put = HttpMethod.PUT.matches(method);
        boolean patch = HttpMethod.PATCH.matches(method);
        boolean delete = HttpMethod.DELETE.matches(method);
        return lower.startsWith("/admin/") ||
            lower.endsWith("/pdf") ||
            lower.endsWith("/docx") ||
            lower.endsWith("/zip") ||
            lower.endsWith("/csv") ||
            lower.endsWith("/ics") ||
            lower.endsWith("/dossier") ||
            lower.endsWith("/style-preview") ||
            lower.endsWith("/template-preview") ||
            lower.contains("/export") ||
            lower.contains("/import") ||
            lower.startsWith("/expenses/report/") ||
            (lower.startsWith("/invoices/") && lower.endsWith("/email")) ||
            (lower.startsWith("/quotes/") && lower.endsWith("/email")) ||
            (post && lower.startsWith("/contacts/") && lower.endsWith("/emails")) ||
            (post && lower.startsWith("/network/posts/") && lower.endsWith("/preview/refresh")) ||
            (post && lower.startsWith("/projects/") && lower.contains("/activity-reports/") &&
                (lower.endsWith("/submit") || lower.endsWith("/link") || lower.endsWith("/reopen"))) ||
            (post && (lower.startsWith("/network/invitations/contacts/") || (lower.startsWith("/network/invitations/") && lower.endsWith("/resend")))) ||
            (post && (lower.equals("/testimonials") || (lower.startsWith("/testimonials/") && lower.endsWith("/renew")))) ||
            (post && lower.startsWith("/projects/") && (lower.contains("/portal-links") ||
                lower.endsWith("/cv-versions") ||
                (lower.contains("/milestones/") && lower.endsWith("/invoice")))) ||
            (lower.startsWith("/projects/") && lower.contains("/interview-brief/")) ||
            (post && lower.startsWith("/quotes/") && (lower.endsWith("/send") || lower.endsWith("/invoice") ||
                lower.endsWith("/deposit") || lower.endsWith("/extend"))) ||
            (put && lower.startsWith("/quotes/") && lower.endsWith("/decision")) ||
            (post && lower.startsWith("/invoices/") && (lower.endsWith("/issue") || lower.endsWith("/credit-note") || lower.endsWith("/reminded") ||
                lower.equals("/invoices/from-report"))) ||
            (put && lower.startsWith("/invoices/") && lower.endsWith("/payment")) ||
            (post && (lower.equals("/compliance-packs") || lower.equals("/users/cv-shares") ||
                (lower.startsWith("/compliance-packs/") && lower.endsWith("/revoke")))) ||
            (put && lower.startsWith("/users/cv-shares/") && lower.endsWith("/revoke")) ||
            (post && lower.equals("/offers/link")) ||
            (put && lower.equals("/offers/states")) ||
            (get && (lower.equals("/offers/skills-gap") || lower.startsWith("/projects/stats/dashboard/"))) ||
            ((post || put) && (lower.equals("/users/webhooks") || (lower.startsWith("/users/webhooks/") && !lower.contains("/deliveries")))) ||
            (post && lower.startsWith("/network/") && lower.endsWith("/report")) ||
            (post && (lower.equals("/users/change-password") || lower.equals("/users/me/deletion") ||
                lower.equals("/users/api-tokens") || lower.equals("/users/sessions/end-others") ||
                lower.equals("/calendar/feed-token/renew") ||
                lower.equals("/expenses/forwarding-address/rotate") || lower.equals("/users/booking-page/new-link") ||
                lower.equals("/users/security/2fa/verify") || lower.equals("/users/security/2fa/enable") ||
                lower.equals("/users/security/2fa/disable"))) ||
            (post && lower.startsWith("/sources/") && lower.endsWith("/merge")) ||
            (put && lower.startsWith("/network/ideas/") && lower.endsWith("/merge")) ||
            (post && ((lower.startsWith("/invoices/") || lower.startsWith("/quotes/") ||
                lower.startsWith("/users/cv-profiles/")) && lower.endsWith("/duplicate"))) ||
            (post && lower.startsWith("/users/cv-profiles/") && lower.endsWith("/restore")) ||
            (post && lower.startsWith("/offers/sites/") && lower.endsWith("/refresh")) ||
            (post && lower.equals("/network/membership/verification")) ||
            (lower.startsWith("/clients/") && (lower.endsWith("/health") || lower.endsWith("/external-benchmarks") ||
                lower.endsWith("/scorecard") || lower.endsWith("/scorecard/members"))) ||
            lower.equals("/network/esn-scorecards") ||
            lower.equals("/companies/search") ||
            (get && (lower.equals("/search") || lower.equals("/users/cv") ||
                lower.startsWith("/users/billing/letterheads/") || lower.startsWith("/users/billing/logos/") ||
                lower.startsWith("/users/billing/quote-terms-files/") ||
                lower.equals("/network/companies") || lower.startsWith("/network/companies/") ||
                lower.equals("/network/search/posts") || lower.equals("/network/search/members") ||
                lower.equals("/network/conversations/search") ||
                lower.equals("/network/feed/for-you") || lower.equals("/network/feed/missions/matches") ||
                (lower.startsWith("/support/requests/") && lower.contains("/attachments/")))) ||
            lower.equals("/invoices/exchange-rate") ||
            (post && lower.startsWith("/users/webhooks/") && (lower.endsWith("/ping") || lower.endsWith("/retry") ||
                lower.endsWith("/rotate-secret"))) ||
            (post && (lower.equals("/prospection-sequences") ||
                (lower.startsWith("/prospection-sequences/") && (lower.endsWith("/pause") || lower.endsWith("/resume"))))) ||
            lower.equals("/offers/skills-gap/trainings") ||
            lower.equals("/offers/market") ||
            lower.equals("/offers/market/trends") ||
            (post && (lower.equals("/contacts/emails/scheduled") || lower.equals("/contacts/emails/reminders") ||
                lower.equals("/contacts/emails/campaigns") ||
                (lower.startsWith("/contacts/emails/scheduled/") && lower.endsWith("/retry")))) ||
            (delete && (lower.equals("/contacts/emails/scheduled") ||
                lower.startsWith("/contacts/emails/scheduled/campaign/"))) ||
            (post && lower.startsWith("/offers/") && lower.endsWith("/application")) ||
            (get && isHeavyApiGet(lower)) ||
            (post && ((lower.startsWith("/network/posts/") && lower.endsWith("/pipeline")) ||
                (lower.startsWith("/network/messages/") && lower.endsWith("/pipeline")) ||
                lower.equals("/crm/capture-commit") ||
                lower.equals("/network/companies/add-to-crm") ||
                (lower.startsWith("/expenses/forwarded/") && (lower.endsWith("/confirm") || lower.endsWith("/dismiss"))) ||
                (lower.startsWith("/expenses/recurring/") && lower.endsWith("/confirm")) ||
                (lower.startsWith("/projects/") && lower.contains("/subcontractors/") && lower.endsWith("/entries")))) ||
            (put && ((lower.startsWith("/projects/kanban/") && lower.endsWith("/reorder")) ||
                lower.equals("/users/cv-profiles/order") ||
                (lower.startsWith("/network/communities/") && lower.contains("/moderators/")))) ||
            (patch && lower.startsWith("/interview-steps/by-project/") && lower.endsWith("/reorder")) ||
            (delete && (lower.startsWith("/network/communities/") ||
                lower.startsWith("/network/events/") ||
                (lower.startsWith("/projects/") && lower.contains("/portal-links/")))) ||
            (post && lower.startsWith("/pipeline-templates/") && lower.contains("/apply/")) ||
            (post && lower.startsWith("/projects/") && lower.endsWith("/contract-analysis/apply")) ||
            (put && lower.startsWith("/network/ideas/") && lower.endsWith("/status")) ||
            (post && lower.startsWith("/network/drafts/") && lower.endsWith("/publish")) ||
            (put && lower.startsWith("/projects/by-freelance/") && lower.endsWith("/tags/rename")) ||
            (post && (lower.equals("/users/notifications/test-digest") ||
                lower.equals("/users/notifications/unsubscribe-all") || lower.equals("/users/onboarding/complete") ||
                lower.equals("/push/test") ||
                lower.equals("/users/push/test") || lower.equals("/support/requests") ||
                (lower.startsWith("/support/requests/") && (lower.endsWith("/reply") || lower.endsWith("/resolve"))))) ||
            (lower.startsWith("/contacts/") && (lower.endsWith("/personal-data") || (post && lower.endsWith("/erase")))) ||
            (lower.startsWith("/users/cv-profiles/") && lower.endsWith("/audit")) ||
            (post && (lower.equals("/clients/bulk-delete") || lower.equals("/contacts/bulk-delete") || lower.equals("/sources/bulk-delete"))) ||
            (patch && lower.equals("/projects/bulk")) ||
            ((lower.startsWith("/compliance-documents/") || lower.startsWith("/expenses/receipts/") ||
                lower.startsWith("/projects/attachments/")) && lower.endsWith("/content")) ||
            isHeavyNetworkMutation(lower, post, put, delete) ||
            isHeavyApiCompute(lower, post);
    }

    private static boolean isHeavyNetworkMutation(String lower, boolean post, boolean put, boolean delete) {
        return (post && (lower.equals("/network/posts") ||
                lower.equals("/network/drafts") ||
                lower.equals("/network/posts/impressions") ||
                (lower.startsWith("/network/posts/") && (lower.endsWith("/reposts") || lower.endsWith("/comments") || lower.endsWith("/poll/close"))) ||
                (lower.startsWith("/network/communities/") && lower.endsWith("/posts")) ||
                lower.equals("/network/conversations") ||
                (lower.startsWith("/network/conversations/") && (lower.endsWith("/messages") || lower.endsWith("/typing"))) ||
                lower.equals("/network/communities") ||
                lower.equals("/network/groups") ||
                (lower.startsWith("/network/groups/") && lower.endsWith("/members")) ||
                lower.equals("/network/events") ||
                (lower.startsWith("/network/events/") && lower.endsWith("/comments")) ||
                lower.equals("/network/ideas") ||
                lower.equals("/network/confidentiality") ||
                lower.equals("/network/notifications/read") ||
                lower.equals("/network/companies/watchlist") ||
                (lower.startsWith("/network/reviews/") && lower.endsWith("/helpful")) ||
                (lower.startsWith("/network/members/") && lower.endsWith("/views")) ||
                lower.equals("/push/subscriptions") ||
                lower.equals("/push/subscriptions/remove"))) ||
            (put && ((lower.startsWith("/network/communities/") && (lower.contains("/pin/") || lower.contains("/requests/") ||
                    lower.endsWith("/membership") || !lower.substring("/network/communities/".length()).contains("/"))) ||
                (lower.startsWith("/network/posts/") && (lower.endsWith("/comments-closed") || lower.endsWith("/pinned-comment") ||
                    lower.endsWith("/reposts-off") || lower.endsWith("/vote") || lower.endsWith("/like") ||
                    lower.endsWith("/bookmark") || lower.endsWith("/pin") || lower.endsWith("/answer") ||
                    lower.endsWith("/not-interested") || !lower.substring("/network/posts/".length()).contains("/"))) ||
                (lower.startsWith("/network/drafts/") && !lower.substring("/network/drafts/".length()).contains("/")) ||
                (lower.startsWith("/network/ideas/") && !lower.substring("/network/ideas/".length()).contains("/")) ||
                (lower.startsWith("/network/comments/") && (lower.endsWith("/hidden") || lower.endsWith("/like"))) ||
                (lower.startsWith("/network/events/") && (lower.endsWith("/attendance") ||
                    !lower.substring("/network/events/".length()).contains("/"))) ||
                (lower.startsWith("/network/tags/") && lower.endsWith("/follow")) ||
                (lower.startsWith("/network/ideas/") && lower.endsWith("/vote")) ||
                (lower.startsWith("/network/messages/") && (lower.endsWith("/reaction") ||
                    !lower.substring("/network/messages/".length()).contains("/"))) ||
                (lower.startsWith("/network/groups/") && lower.endsWith("/title")) ||
                (lower.startsWith("/network/conversations/") && lower.endsWith("/request")) ||
                (lower.startsWith("/network/members/") && (lower.endsWith("/block") || lower.endsWith("/mute") || lower.endsWith("/follow"))) ||
                lower.equals("/network/membership") ||
                lower.equals("/network/membership/about") ||
                lower.startsWith("/network/follow-requests/") ||
                lower.startsWith("/network/reviews/client/"))) ||
            (delete && (lower.equals("/network/notifications") ||
                lower.equals("/network/membership") ||
                lower.equals("/network/feed/for-you/dismissals") ||
                lower.startsWith("/network/followers/") ||
                lower.startsWith("/network/companies/watchlist/") ||
                lower.startsWith("/network/posts/") ||
                lower.startsWith("/network/drafts/") ||
                lower.startsWith("/network/comments/") ||
                lower.startsWith("/network/ideas/") ||
                lower.startsWith("/network/messages/") ||
                lower.startsWith("/network/invitations/") ||
                (lower.startsWith("/network/events/") && lower.endsWith("/attendance")) ||
                (lower.startsWith("/network/members/") && (lower.endsWith("/block") || lower.endsWith("/mute") || lower.endsWith("/follow"))) ||
                lower.startsWith("/network/reviews/client/") ||
                (lower.startsWith("/network/tags/") && lower.endsWith("/follow")) ||
                (lower.startsWith("/network/conversations/") && lower.endsWith("/request")) ||
                lower.startsWith("/network/follow-requests/") ||
                (lower.startsWith("/network/groups/") && lower.contains("/members/")) ||
                lower.equals("/users/cv") ||
                lower.startsWith("/users/webhooks/") ||
                lower.startsWith("/push/subscriptions/") ||
                lower.startsWith("/users/push/subscriptions/") ||
                lower.startsWith("/users/billing/") ||
                lower.startsWith("/users/api-tokens/") ||
                lower.startsWith("/users/sessions/")));
    }

    private static boolean isHeavyApiGet(String lower) {
        return lower.equals("/offers/publishers") || lower.startsWith("/offers/publishers/") ||
            (lower.startsWith("/offers/") && lower.endsWith("/cluster")) ||
            lower.equals("/offers/searches/alerts") || lower.equals("/offers/searches/suggestions") ||
            lower.equals("/offers/blocked-publishers/suggestions") ||
            lower.equals("/offers/hidden-words/suggestions") ||
            lower.equals("/contacts/emails/cv-profiles") ||
            lower.equals("/contacts/emails/availability-recipients") ||
            lower.equals("/users/cv-profiles/results") ||
            lower.equals("/users/cv-profiles/closest") ||
            lower.startsWith("/users/cv-profiles/closest-to-project/") ||
            lower.equals("/users/storage") ||
            lower.equals("/simulators/prefill") ||
            (lower.startsWith("/network/posts/") && lower.endsWith("/stats")) ||
            (lower.startsWith("/network/communities/") && (lower.endsWith("/banned") || lower.endsWith("/posts"))) ||
            (lower.startsWith("/network/members/") && (lower.endsWith("/followers") || lower.endsWith("/following") ||
                lower.endsWith("/posts") || lower.endsWith("/page"))) ||
            (lower.startsWith("/network/tags/") && !lower.equals("/network/tags/trending") && !lower.equals("/network/tags/suggest") &&
                !lower.equals("/network/tags/mine")) ||
            lower.equals("/network/bookmarks") ||
            lower.equals("/network/bookmarks/documents") ||
            lower.equals("/network/activity") ||
            lower.equals("/network/feed") ||
            lower.equals("/network/feed/newer") ||
            lower.equals("/network/feed/missions") ||
            lower.equals("/network/members") ||
            lower.equals("/network/tags/trending") ||
            lower.equals("/network/tags/suggest") ||
            lower.equals("/network/suggestions") ||
            lower.equals("/network/reviews/nudges") ||
            lower.equals("/invoices/payment-delays") ||
            lower.equals("/invoices/ceilings") ||
            lower.equals("/invoices/contributions") ||
            lower.startsWith("/invoices/des/") ||
            lower.equals("/invoices/tax-calendar") ||
            lower.equals("/invoices/invoiceable-reports") ||
            lower.equals("/offers") ||
            lower.equals("/projects/transition-plans/active") ||
            lower.startsWith("/projects/referrals/") ||
            lower.startsWith("/projects/kanban/") ||
            (lower.startsWith("/projects/") && lower.endsWith("/match")) ||
            lower.startsWith("/expenses/summary/");
    }

    private static boolean isHeavyApiCompute(String lower, boolean post) {
        return lower.equals("/finance/cashflow") ||
            lower.equals("/finance/cashflow/simulate") ||
            lower.equals("/network/benchmark") ||
            lower.equals("/analytics/skill-roi") ||
            lower.startsWith("/projects/review/") ||
            (post && lower.startsWith("/bookings/") && (lower.endsWith("/cancel") || lower.endsWith("/convert"))) ||
            (post && lower.equals("/invoices/reconciliation")) ||
            lower.equals("/users/billing/templates") ||
            lower.startsWith("/commute/") ||
            (lower.startsWith("/users/billing/templates/") && (lower.endsWith("/starter") || lower.endsWith("/example"))) ||
            lower.equals("/application-profile/cv") ||
            lower.equals("/users/cv-profiles/preview") ||
            lower.equals("/network/stream") ||
            lower.equals("/simulators/simulate") ||
            lower.equals("/simulators/expenses") ||
            lower.equals("/simulators/vehicle") ||
            lower.equals("/simulators/compare") ||
            lower.equals("/simulators/levers") ||
            lower.equals("/simulators/holding") ||
            lower.equals("/simulators/are-arce") ||
            lower.equals("/simulators/staff-roi") ||
            lower.equals("/simulators/crossover") ||
            lower.equals("/simulators/optimize") ||
            lower.equals("/simulators/sweep") ||
            lower.equals("/simulators/project") ||
            lower.equals("/simulators/reverse");
    }
}
