package dev.swirlit.indezy.config;

import dev.swirlit.indezy.util.ClientAddress;
import dev.swirlit.indezy.util.SecurityUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Multi-tier sliding-window HTTP rate limiter protecting the API against volumetric abuse and application-layer DoS
 * (unauthenticated public endpoints, PDF/DOCX/ZIP exports, multipart uploads, AI endpoints, and general API floods).
 * Runs after {@link JwtAuthenticationFilter} so authenticated requests are keyed per user ID while unauthenticated
 * requests are keyed per proxy-safe client IP ({@link ClientAddress}).
 */
@Component
@Slf4j
public class ApiRateLimitFilter extends OncePerRequestFilter {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final long RETRY_AFTER_SECONDS = WINDOW.toSeconds();
    private static final int MAX_TRACKED_KEYS = 20_000;

    enum Tier {
        PUBLIC_HEAVY,
        PUBLIC,
        AI,
        UPLOAD,
        HEAVY,
        GENERAL
    }

    record Limits(int publicPerMinute, int publicHeavyPerMinute, int apiPerMinute,
                  int heavyPerMinute, int uploadPerMinute, int aiPerMinute) {
    }

    private record Decision(boolean allowed, int limit, int remaining) {
    }

    private final Clock clock;
    private final boolean enabled;
    private final Limits limits;
    private final int maxTrackedKeys;
    private final Map<String, Window> buckets = new ConcurrentHashMap<>();

    public ApiRateLimitFilter(
            boolean enabled, int publicPerMinute, int publicHeavyPerMinute, int apiPerMinute,
            int heavyPerMinute, int uploadPerMinute, int aiPerMinute) {
        this(Clock.systemUTC(), enabled,
            new Limits(publicPerMinute, publicHeavyPerMinute, apiPerMinute, heavyPerMinute, uploadPerMinute, aiPerMinute));
    }

    @Autowired
    ApiRateLimitFilter(Clock clock, Environment env) {
        this(clock == null ? Clock.systemUTC() : clock,
            env.getProperty("indezy.rate-limit.enabled", Boolean.class, true),
            new Limits(
                env.getProperty("indezy.rate-limit.public-per-minute", Integer.class, 120),
                env.getProperty("indezy.rate-limit.public-heavy-per-minute", Integer.class, 20),
                env.getProperty("indezy.rate-limit.api-per-minute", Integer.class, 300),
                env.getProperty("indezy.rate-limit.heavy-per-minute", Integer.class, 30),
                env.getProperty("indezy.rate-limit.upload-per-minute", Integer.class, 20),
                env.getProperty("indezy.rate-limit.ai-per-minute", Integer.class, 15)));
    }

    ApiRateLimitFilter(Clock clock, boolean enabled, Limits limits) {
        this(clock, enabled, limits, MAX_TRACKED_KEYS);
    }

    ApiRateLimitFilter(Clock clock, boolean enabled, Limits limits, int maxTrackedKeys) {
        this.clock = clock;
        this.enabled = enabled;
        this.limits = limits;
        this.maxTrackedKeys = maxTrackedKeys;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled) {
            return true;
        }
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String path = relativePath(request);
        return path.startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = relativePath(request);
        Tier tier = classify(request, path);
        int limit = limitFor(tier);
        if (limit <= 0) {
            chain.doFilter(request, response);
            return;
        }
        String subject = subjectFor(request, tier);
        Decision decision = acquire(tier.name() + ":" + subject, limit);
        response.setHeader("X-RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));
        if (!decision.allowed()) {
            log.warn("Rate limit exceeded on tier {} for {} {}", tier, request.getMethod(), redactPath(path));
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                "{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"Too many requests. Please try again shortly.\"}");
            return;
        }
        chain.doFilter(request, response);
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
                (lower.contains("/milestones/") && lower.endsWith("/invoice")))) ||
            (lower.startsWith("/projects/") && lower.contains("/interview-brief/")) ||
            (post && lower.startsWith("/quotes/") && (lower.endsWith("/send") || lower.endsWith("/invoice") || lower.endsWith("/deposit"))) ||
            (post && lower.startsWith("/invoices/") && (lower.endsWith("/issue") || lower.endsWith("/credit-note") || lower.endsWith("/reminded") ||
                lower.equals("/invoices/from-report"))) ||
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
            (post && lower.equals("/prospection-sequences")) ||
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
                lower.equals("/network/companies/add-to-crm"))) ||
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
                lower.equals("/users/notifications/unsubscribe-all") || lower.equals("/push/test") ||
                lower.equals("/users/push/test") || lower.equals("/support/requests") ||
                (lower.startsWith("/support/requests/") && lower.endsWith("/reply")))) ||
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
                (lower.startsWith("/network/communities/") && lower.endsWith("/posts")) ||
                (lower.startsWith("/network/posts/") && lower.endsWith("/reposts")) ||
                (lower.startsWith("/network/conversations/") && lower.endsWith("/messages")) ||
                lower.equals("/network/communities") ||
                lower.equals("/network/groups") ||
                (lower.startsWith("/network/groups/") && lower.endsWith("/members")) ||
                lower.equals("/network/events") ||
                lower.equals("/network/ideas") ||
                lower.equals("/network/confidentiality") ||
                lower.equals("/network/notifications/read") ||
                lower.equals("/push/subscriptions"))) ||
            (put && ((lower.startsWith("/network/communities/") && (lower.contains("/pin/") || lower.contains("/requests/"))) ||
                lower.startsWith("/network/reviews/client/"))) ||
            (delete && (lower.equals("/network/notifications") ||
                lower.equals("/network/feed/for-you/dismissals") ||
                (lower.startsWith("/network/groups/") && lower.contains("/members/")) ||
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
            lower.equals("/network/suggestions") ||
            lower.equals("/network/reviews/nudges") ||
            lower.equals("/invoices/payment-delays") ||
            lower.equals("/invoices/ceilings") ||
            lower.equals("/invoices/contributions") ||
            lower.startsWith("/invoices/des/") ||
            lower.equals("/invoices/tax-calendar") ||
            lower.equals("/invoices/invoiceable-reports") ||
            lower.equals("/offers") ||
            lower.startsWith("/projects/kanban/") ||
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

    private int limitFor(Tier tier) {
        return switch (tier) {
            case PUBLIC_HEAVY -> limits.publicHeavyPerMinute();
            case PUBLIC -> limits.publicPerMinute();
            case AI -> limits.aiPerMinute();
            case UPLOAD -> limits.uploadPerMinute();
            case HEAVY -> limits.heavyPerMinute();
            case GENERAL -> limits.apiPerMinute();
        };
    }

    private static String subjectFor(HttpServletRequest request, Tier tier) {
        if (tier == Tier.PUBLIC || tier == Tier.PUBLIC_HEAVY) {
            return "ip:" + ClientAddress.of(request);
        }
        return SecurityUtils.findCurrentUserId()
            .map(id -> "u:" + id)
            .orElseGet(() -> "ip:" + ClientAddress.of(request));
    }

    static String relativePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return "/";
        }
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            return uri.substring(context.length());
        }
        return uri;
    }

    private Decision acquire(String key, int limit) {
        Instant now = clock.instant();
        Instant since = now.minus(WINDOW);
        if (buckets.size() > maxTrackedKeys) {
            buckets.values().removeIf(window -> window.expired(since));
            if (buckets.size() > maxTrackedKeys && !buckets.containsKey(key)) {
                // Evict only the excess oldest buckets instead of wiping every active rate-limit window globally.
                int excess = buckets.size() - maxTrackedKeys;
                buckets.entrySet().stream()
                    .sorted((a, b) -> a.getValue().lastSeen().compareTo(b.getValue().lastSeen()))
                    .limit(excess)
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(buckets::remove);
            }
        }
        Decision[] result = new Decision[1];
        buckets.compute(key, (unused, existing) -> {
            Window window = existing == null ? new Window() : existing;
            result[0] = window.tryRecord(now, since, limit);
            return window;
        });
        return result[0];
    }

    private static final class Window {
        private final Deque<Instant> times = new ArrayDeque<>();

        synchronized Instant lastSeen() {
            return times.isEmpty() ? Instant.EPOCH : times.peekLast();
        }

        synchronized boolean expired(Instant since) {
            return times.isEmpty() || times.peekLast().isBefore(since);
        }

        synchronized Decision tryRecord(Instant now, Instant since, int limit) {
            while (!times.isEmpty() && times.peekFirst().isBefore(since)) {
                times.pollFirst();
            }
            if (times.size() < limit) {
                times.addLast(now);
                return new Decision(true, limit, Math.max(0, limit - times.size()));
            }
            return new Decision(false, limit, 0);
        }
    }
}
