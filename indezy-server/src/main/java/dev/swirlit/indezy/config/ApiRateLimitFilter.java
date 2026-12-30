package dev.swirlit.indezy.config;

import dev.swirlit.indezy.util.ClientAddress;
import dev.swirlit.indezy.util.SecurityUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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

    @Autowired
    public ApiRateLimitFilter(
            @Value("${indezy.rate-limit.enabled:true}") boolean enabled,
            @Value("${indezy.rate-limit.public-per-minute:120}") int publicPerMinute,
            @Value("${indezy.rate-limit.public-heavy-per-minute:20}") int publicHeavyPerMinute,
            @Value("${indezy.rate-limit.api-per-minute:300}") int apiPerMinute,
            @Value("${indezy.rate-limit.heavy-per-minute:30}") int heavyPerMinute,
            @Value("${indezy.rate-limit.upload-per-minute:20}") int uploadPerMinute,
            @Value("${indezy.rate-limit.ai-per-minute:15}") int aiPerMinute) {
        this(Clock.systemUTC(), enabled,
            new Limits(publicPerMinute, publicHeavyPerMinute, apiPerMinute, heavyPerMinute, uploadPerMinute, aiPerMinute));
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
        return path.startsWith("/actuator") || path.equals("/network/stream");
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
            log.warn("Rate limit exceeded on tier {} for {} {}", tier, request.getMethod(), path);
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                "{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"Too many requests. Please try again shortly.\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    static Tier classify(HttpServletRequest request, String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.startsWith("/public/") || lower.equals("/public") || lower.startsWith("/auth/")) {
            if (isHeavyPublic(lower)) {
                return Tier.PUBLIC_HEAVY;
            }
            return Tier.PUBLIC;
        }
        if (lower.startsWith("/ai/") || lower.endsWith("/ai-review")) {
            return Tier.AI;
        }
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/")) {
            return Tier.UPLOAD;
        }
        if (isHeavyApi(lower)) {
            return Tier.HEAVY;
        }
        return Tier.GENERAL;
    }

    private static boolean isHeavyPublic(String lower) {
        return lower.endsWith("/pdf") ||
            lower.endsWith("/cv.pdf") ||
            lower.startsWith("/public/compliance-packs") ||
            lower.startsWith("/public/calculators") ||
            lower.startsWith("/public/tools/facturx-check") ||
            lower.startsWith("/public/facturx") ||
            lower.startsWith("/public/market-report") ||
            lower.startsWith("/public/network-files") ||
            (lower.startsWith("/public/help/") && lower.endsWith("/feedback"));
    }

    private static boolean isHeavyApi(String lower) {
        return lower.endsWith("/pdf") ||
            lower.endsWith("/docx") ||
            lower.endsWith("/zip") ||
            lower.endsWith("/csv") ||
            lower.contains("/export") ||
            lower.contains("/import") ||
            lower.startsWith("/dossiers") ||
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
            if (buckets.size() > maxTrackedKeys * 2) {
                buckets.clear();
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
