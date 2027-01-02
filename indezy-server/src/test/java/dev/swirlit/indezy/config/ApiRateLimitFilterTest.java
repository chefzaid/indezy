package dev.swirlit.indezy.config;

import dev.swirlit.indezy.controller.GlobalSearchController;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.GlobalSearchService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ApiRateLimitFilterTest {

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant start) {
            this.current = start;
        }

        void advance(Duration d) {
            current = current.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void enforcesPublicHeavyAndGeneralLimitsAndResetsAfterWindow() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
        ApiRateLimitFilter filter = new ApiRateLimitFilter(clock, true, new ApiRateLimitFilter.Limits(3, 2, 4, 2, 2, 1));

        // Public heavy endpoint: 2 allowed, 3rd returns 429 with Retry-After and X-RateLimit headers
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = request("GET", "/api/public/activity-reports/pdf", "198.51.100.10");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(res.getHeader("X-RateLimit-Limit")).isEqualTo("2");
            assertThat(res.getHeader("X-RateLimit-Remaining")).isEqualTo(String.valueOf(1 - i));
        }
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/public/activity-reports/pdf", "198.51.100.10"), blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
        assertThat(blocked.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(blocked.getContentAsString()).contains("Too Many Requests");

        // Another IP is still allowed independently
        MockHttpServletResponse otherIp = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/public/activity-reports/pdf", "198.51.100.11"), otherIp, new MockFilterChain());
        assertThat(otherIp.getStatus()).isEqualTo(200);

        // Advancing past 1 minute resets the first IP's sliding window
        clock.advance(Duration.ofSeconds(61));
        MockHttpServletResponse afterReset = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/public/activity-reports/pdf", "198.51.100.10"), afterReset, new MockFilterChain());
        assertThat(afterReset.getStatus()).isEqualTo(200);
    }

    @Test
    void classifiesPass16PromotedTiers() {
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/auth/sso", "1.2.3.4"), "/auth/sso"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/sources/3/merge", "1.2.3.4"), "/sources/3/merge"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/network/ideas/4/merge", "1.2.3.4"), "/network/ideas/4/merge"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/bookings/5/convert", "1.2.3.4"), "/bookings/5/convert"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/sessions/end-others", "1.2.3.4"), "/users/sessions/end-others"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/admin/accounts/9/disable", "1.2.3.4"), "/admin/accounts/9/disable"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/admin/accounts/9/reset-2fa", "1.2.3.4"), "/admin/accounts/9/reset-2fa"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/invoices/5/duplicate", "1.2.3.4"), "/invoices/5/duplicate"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/cv-profiles/2/history/8/restore", "1.2.3.4"), "/users/cv-profiles/2/history/8/restore"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
    }

    @Test
    void classifiesPass17PromotedTiers() {
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/offers/link", "1.2.3.4"), "/offers/link"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/webhooks", "1.2.3.4"), "/users/webhooks"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/users/webhooks/4", "1.2.3.4"), "/users/webhooks/4"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/projects/stats/dashboard/1", "1.2.3.4"), "/projects/stats/dashboard/1"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/skills-gap", "1.2.3.4"), "/offers/skills-gap"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/offers/states", "1.2.3.4"), "/offers/states"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/invoices/from-report", "1.2.3.4"), "/invoices/from-report"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/projects/7/activity-reports/2026/4/reopen", "1.2.3.4"),
            "/projects/7/activity-reports/2026/4/reopen"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/compliance-packs/9/revoke", "1.2.3.4"), "/compliance-packs/9/revoke"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/users/cv-shares/9/revoke", "1.2.3.4"), "/users/cv-shares/9/revoke"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/network/posts/5/report", "1.2.3.4"), "/network/posts/5/report"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/network/comments/5/report", "1.2.3.4"), "/network/comments/5/report"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(new ApiRateLimitFilter(null, new MockEnvironment().withProperty("indezy.rate-limit.enabled", "true")))
            .isNotNull();
    }

    @Test
    void classifiesPass18PromotedTiers() {
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/admin/overview", "1.2.3.4"), "/admin/overview"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/admin/features/SOCIAL_NETWORK", "1.2.3.4"), "/admin/features/SOCIAL_NETWORK"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api/admin/network/sanctioned/7", "1.2.3.4"), "/admin/network/sanctioned/7"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/support/requests/4/reply", "1.2.3.4"), "/support/requests/4/reply"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/contacts/emails/campaigns", "1.2.3.4"), "/contacts/emails/campaigns"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api/contacts/emails/scheduled", "1.2.3.4"), "/contacts/emails/scheduled"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api/contacts/emails/scheduled/campaign/9", "1.2.3.4"), "/contacts/emails/scheduled/campaign/9"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/offers/12/application", "1.2.3.4"), "/offers/12/application"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/publishers", "1.2.3.4"), "/offers/publishers"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/publishers/Acme", "1.2.3.4"), "/offers/publishers/Acme"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/12/cluster", "1.2.3.4"), "/offers/12/cluster"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/searches/alerts", "1.2.3.4"), "/offers/searches/alerts"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/searches/suggestions", "1.2.3.4"), "/offers/searches/suggestions"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/blocked-publishers/suggestions", "1.2.3.4"), "/offers/blocked-publishers/suggestions"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/hidden-words/suggestions", "1.2.3.4"), "/offers/hidden-words/suggestions"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/projects/by-freelance/1/tags/rename", "1.2.3.4"), "/projects/by-freelance/1/tags/rename"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/notifications/unsubscribe-all", "1.2.3.4"), "/users/notifications/unsubscribe-all"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
    }

    @Test
    void classifiesPass19PromotedTiers() {
        for (String heavyGet : List.of("/contacts/emails/cv-profiles", "/contacts/emails/availability-recipients",
                "/users/cv-profiles/results", "/network/suggestions", "/network/reviews/nudges",
                "/invoices/payment-delays", "/invoices/ceilings", "/invoices/contributions",
                "/invoices/des/2026/4", "/invoices/tax-calendar", "/expenses/summary/2026")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyGet, "1.2.3.4"), heavyGet))
                .as("GET %s", heavyGet)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/pipeline-templates/2/apply/9", "1.2.3.4"), "/pipeline-templates/2/apply/9"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/projects/9/contract-analysis/apply", "1.2.3.4"),
            "/projects/9/contract-analysis/apply"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/network/ideas/3/status", "1.2.3.4"), "/network/ideas/3/status"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/network/drafts/5/publish", "1.2.3.4"), "/network/drafts/5/publish"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
    }

    @Test
    void classifiesPass20PromotedTiers() {
        for (String heavyGet : List.of("/users/storage", "/simulators/prefill", "/network/posts/9/stats",
                "/users/cv-profiles/closest", "/users/cv-profiles/closest-to-project/42")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyGet, "1.2.3.4"), heavyGet))
                .as("GET %s", heavyGet)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyPost : List.of("/network/posts/9/pipeline", "/network/messages/12/pipeline",
                "/crm/capture-commit", "/network/companies/add-to-crm")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyPost, "1.2.3.4"), heavyPost))
                .as("POST %s", heavyPost)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyPut : List.of("/projects/kanban/4/reorder", "/users/cv-profiles/order",
                "/network/communities/java/moderators/alice")) {
            assertThat(ApiRateLimitFilter.classify(request("PUT", "/api" + heavyPut, "1.2.3.4"), heavyPut))
                .as("PUT %s", heavyPut)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        assertThat(ApiRateLimitFilter.classify(request("PATCH", "/api/interview-steps/by-project/42/reorder", "1.2.3.4"),
            "/interview-steps/by-project/42/reorder"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        for (String heavyDelete : List.of("/network/communities/java", "/network/communities/java/posts/8",
                "/network/communities/java/members/bob", "/network/communities/java/banned/bob",
                "/network/communities/java/moderators/alice", "/network/events/15",
                "/projects/42/portal-links/7")) {
            assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api" + heavyDelete, "1.2.3.4"), heavyDelete))
                .as("DELETE %s", heavyDelete)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
    }

    @Test
    void classifiesPass21PromotedTiers() {
        for (String heavyPost : List.of("/network/posts", "/network/communities/java/posts", "/network/posts/9/reposts",
                "/network/conversations/3/messages", "/network/communities", "/network/groups",
                "/network/groups/4/members", "/network/events", "/network/ideas", "/network/confidentiality",
                "/network/notifications/read", "/push/subscriptions")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyPost, "1.2.3.4"), heavyPost))
                .as("POST %s", heavyPost)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyPut : List.of("/network/communities/java/pin/9", "/network/communities/java/requests/alice",
                "/network/reviews/client/5")) {
            assertThat(ApiRateLimitFilter.classify(request("PUT", "/api" + heavyPut, "1.2.3.4"), heavyPut))
                .as("PUT %s", heavyPut)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyDelete : List.of("/network/notifications", "/network/feed/for-you/dismissals",
                "/network/groups/4/members/bob", "/users/api-tokens/7", "/users/sessions/8")) {
            assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api" + heavyDelete, "1.2.3.4"), heavyDelete))
                .as("DELETE %s", heavyDelete)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyGet : List.of("/offers", "/projects/kanban/4", "/invoices/invoiceable-reports")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyGet, "1.2.3.4"), heavyGet))
                .as("GET %s", heavyGet)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        assertThat(ApiRateLimitFilter.redactPath("   ")).isEqualTo("/");
        assertThat(ApiRateLimitFilter.redactPath("/network/posts/123/comments")).isEqualTo("/network/posts/...");
        assertThat(ApiRateLimitFilter.redactPath("/public/token.with.dots")).isEqualTo("/public/...");
        assertThat(ApiRateLimitFilter.redactPath("/public/" + "a".repeat(25))).isEqualTo("/public/...");
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/events", "1.2.3.4"), "/network/events"))
            .isEqualTo(ApiRateLimitFilter.Tier.GENERAL);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/posts/4/likes", "1.2.3.4"), "/network/posts/4/likes"))
            .isEqualTo(ApiRateLimitFilter.Tier.GENERAL);
    }

    @Test
    void classifiesPass22PromotedTiers() {
        for (String heavyPost : List.of("/network/posts/9/comments", "/network/events/5/comments", "/network/conversations",
                "/network/posts/9/poll/close", "/network/posts/impressions", "/support/requests/4/resolve",
                "/quotes/7/extend", "/prospection-sequences/2/recipients/11/pause",
                "/prospection-sequences/2/recipients/11/resume")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyPost, "1.2.3.4"), heavyPost))
                .as("POST %s", heavyPost)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyPut : List.of("/network/conversations/3/request", "/network/members/alice/block",
                "/network/members/alice/mute", "/network/members/alice/follow", "/network/follow-requests/alice")) {
            assertThat(ApiRateLimitFilter.classify(request("PUT", "/api" + heavyPut, "1.2.3.4"), heavyPut))
                .as("PUT %s", heavyPut)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyDelete : List.of("/network/conversations/3/request", "/network/membership",
                "/network/follow-requests/alice")) {
            assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api" + heavyDelete, "1.2.3.4"), heavyDelete))
                .as("DELETE %s", heavyDelete)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyGet : List.of("/projects/transition-plans/active", "/network/activity", "/network/feed",
                "/network/feed/missions", "/network/members", "/network/tags/trending")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyGet, "1.2.3.4"), heavyGet))
                .as("GET %s", heavyGet)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/members/alice", "1.2.3.4"), "/network/members/alice"))
            .isEqualTo(ApiRateLimitFilter.Tier.GENERAL);
    }

    @Test
    void classifiesPass23PromotedTiers() {
        for (String heavyPost : List.of("/network/companies/watchlist", "/push/subscriptions/remove",
                "/projects/42/cv-versions", "/users/onboarding/complete", "/network/conversations/3/typing")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyPost, "1.2.3.4"), heavyPost))
                .as("POST %s", heavyPost)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyPut : List.of("/network/posts/9/comments-closed", "/network/posts/9/pinned-comment",
                "/network/posts/9/reposts-off", "/network/posts/9/vote", "/network/ideas/5/vote",
                "/network/messages/8/reaction")) {
            assertThat(ApiRateLimitFilter.classify(request("PUT", "/api" + heavyPut, "1.2.3.4"), heavyPut))
                .as("PUT %s", heavyPut)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyDelete : List.of("/network/communities/java/banned/bob", "/network/followers/bob",
                "/network/companies/watchlist/acme", "/network/posts/9/vote", "/network/ideas/5/vote",
                "/network/messages/8/reaction", "/users/billing/logo", "/users/billing/font",
                "/users/billing/letterhead", "/users/billing/quote-terms-file", "/users/billing/templates/INVOICE")) {
            assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api" + heavyDelete, "1.2.3.4"), heavyDelete))
                .as("DELETE %s", heavyDelete)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyGet : List.of("/network/communities/java/banned", "/projects/referrals/1",
                "/network/members/alice/followers", "/network/members/alice/following")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyGet, "1.2.3.4"), heavyGet))
                .as("GET %s", heavyGet)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String[] pair : new String[][] {
            {"GET", "/invoices/1/issue"}, {"GET", "/quotes/1/send"}, {"GET", "/projects/1/portal-links"},
            {"GET", "/projects/1/cv-versions"}, {"GET", "/network/posts/1/comments"},
            {"GET", "/network/conversations/1/messages"},
            {"GET", "/network/conversations/1/typing"}, {"GET", "/network/posts/1/vote"},
            {"GET", "/network/ideas/1/vote"}, {"GET", "/network/messages/1/reaction"},
            {"GET", "/network/followers/alice"}, {"GET", "/users/onboarding/complete"},
            {"GET", "/users/webhooks"}, {"GET", "/users/webhooks/1/deliveries"},
            {"GET", "/clients/1"}, {"GET", "/contacts/1"}, {"GET", "/projects/1"},
            {"POST", "/projects"}, {"PUT", "/projects/1"}, {"DELETE", "/projects/1"},
            {"GET", "/public/health-check"}, {"GET", "/public/testimonials/tok"}, {"GET", "/public/booking/slug123"}
        }) {
            ApiRateLimitFilter.Tier expected = pair[1].startsWith("/public/") ?
                ApiRateLimitFilter.Tier.PUBLIC : ApiRateLimitFilter.Tier.GENERAL;
            assertThat(ApiRateLimitFilter.classify(request(pair[0], "/api" + pair[1], "1.2.3.4"), pair[1]))
                .as("%s %s", pair[0], pair[1])
                .isEqualTo(expected);
        }
        assertThat(ApiRateLimitFilter.redactPath(null)).isEqualTo("/");
        assertThat(ApiRateLimitFilter.redactPath("/")).isEqualTo("/");
        assertThat(ApiRateLimitFilter.redactPath("/a/12345")).isEqualTo("/a/...");
        assertThat(ApiRateLimitFilter.redactPath("/a/b")).isEqualTo("/a/b");
    }

    @Test
    void classifiesPass24PromotedTiers() {
        for (String heavyPost : List.of("/network/drafts", "/network/reviews/9/helpful", "/network/members/alice/views")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyPost, "1.2.3.4"), heavyPost))
                .as("POST %s", heavyPost)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyPut : List.of("/network/comments/4/hidden", "/network/comments/4/like",
                "/network/posts/9/like", "/network/posts/9/bookmark", "/network/posts/9/pin", "/network/posts/9/answer",
                "/network/communities/java/membership", "/network/events/3/attendance", "/network/tags/java/follow",
                "/quotes/5/decision", "/invoices/5/payment")) {
            assertThat(ApiRateLimitFilter.classify(request("PUT", "/api" + heavyPut, "1.2.3.4"), heavyPut))
                .as("PUT %s", heavyPut)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyDelete : List.of("/network/comments/4", "/network/comments/4/like",
                "/network/posts/9", "/network/posts/9/like", "/network/posts/9/bookmark", "/network/posts/9/pin",
                "/network/reviews/client/12", "/network/tags/java/follow")) {
            assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api" + heavyDelete, "1.2.3.4"), heavyDelete))
                .as("DELETE %s", heavyDelete)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyGet : List.of("/network/feed/newer", "/network/tags/suggest", "/projects/7/match")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyGet, "1.2.3.4"), heavyGet))
                .as("GET %s", heavyGet)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        // Negative-suffix & edge branches in ApiRateLimitRouteClassifier
        assertThat(ApiRateLimitFilter.redactPath("///")).isEqualTo("/");
        assertThat(ApiRateLimitFilter.classify(request("PUT", "/api/public/profiles/alice", "1.2.3.4"), "/public/profiles/alice"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC);
        assertThat(ApiRateLimitFilter.classify(request("PATCH", "/api/public/profiles/alice", "1.2.3.4"), "/public/profiles/alice"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/public/mission-portal/tok/other", "1.2.3.4"), "/public/mission-portal/tok/other"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC);
        for (String[] generalEdge : new String[][] {
            {"POST", "/users/webhooks/1/deliveries/other"}, {"GET", "/offers/sites/1/refresh"},
            {"POST", "/bookings/1/other"}, {"POST", "/network/posts/1/other"},
            {"DELETE", "/network/conversations/1/other"}, {"PUT", "/network/comments/1/other"},
            {"PUT", "/network/events/1/other"}, {"PUT", "/network/tags/java/other"},
            {"POST", "/network/reviews/1/other"}, {"POST", "/network/members/alice/other"},
            {"PUT", "/quotes/1/other"}, {"PUT", "/invoices/1/other"}
        }) {
            assertThat(ApiRateLimitFilter.classify(request(generalEdge[0], "/api" + generalEdge[1], "1.2.3.4"), generalEdge[1]))
                .as("%s %s", generalEdge[0], generalEdge[1])
                .isEqualTo(ApiRateLimitFilter.Tier.GENERAL);
        }
    }

    @Test
    void classifiesPass25PromotedTiers() {
        for (String heavyPost : List.of("/expenses/forwarded/7/confirm", "/expenses/forwarded/7/dismiss",
                "/expenses/recurring/7/confirm", "/projects/1/subcontractors/2/entries")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyPost, "1.2.3.4"), heavyPost))
                .as("POST %s", heavyPost)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyPut : List.of("/network/posts/9", "/network/posts/9/not-interested",
                "/network/drafts/4", "/network/ideas/5", "/network/communities/java", "/network/events/3",
                "/network/messages/8", "/network/groups/2/title", "/network/membership", "/network/membership/about")) {
            assertThat(ApiRateLimitFilter.classify(request("PUT", "/api" + heavyPut, "1.2.3.4"), heavyPut))
                .as("PUT %s", heavyPut)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyDelete : List.of("/network/drafts/4", "/network/ideas/5", "/network/messages/8",
                "/network/invitations/6", "/network/events/3/attendance", "/network/members/alice/block",
                "/network/members/alice/mute", "/network/members/alice/follow", "/users/cv",
                "/users/webhooks/2", "/push/subscriptions/3", "/users/push/subscriptions/3")) {
            assertThat(ApiRateLimitFilter.classify(request("DELETE", "/api" + heavyDelete, "1.2.3.4"), heavyDelete))
                .as("DELETE %s", heavyDelete)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        for (String heavyGet : List.of("/network/communities/java/posts", "/network/members/alice/posts",
                "/network/members/alice/page", "/network/tags/java", "/network/bookmarks", "/network/bookmarks/documents")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyGet, "1.2.3.4"), heavyGet))
                .as("GET %s", heavyGet)
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        // Keep light tag utility GETs and unrelated sub-paths at GENERAL
        for (String[] general : new String[][] {
            {"GET", "/network/tags/mine"}, {"PUT", "/network/communities/java/other"},
            {"PUT", "/network/drafts/4/other"}, {"PUT", "/network/ideas/5/other"},
            {"PUT", "/network/messages/8/other"}, {"DELETE", "/network/members/alice/other"},
            {"POST", "/expenses/forwarded/7/other"}, {"POST", "/expenses/recurring/7/other"},
            {"POST", "/projects/1/subcontractors/2/other"}
        }) {
            assertThat(ApiRateLimitFilter.classify(request(general[0], "/api" + general[1], "1.2.3.4"), general[1]))
                .as("%s %s", general[0], general[1])
                .isEqualTo(ApiRateLimitFilter.Tier.GENERAL);
        }
    }

    @Test
    void classifiesAllTiersAndKeysAuthenticatedUsersSeparately() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
        ApiRateLimitFilter filter = new ApiRateLimitFilter(clock, true, new ApiRateLimitFilter.Limits(5, 2, 5, 2, 2, 1));

        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/public/profiles/alice", "1.2.3.4"), "/public/profiles/alice"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/public/profiles/alice/cv.pdf", "1.2.3.4"), "/public/profiles/alice/cv.pdf"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/public/support/requests", "1.2.3.4"), "/public/support/requests"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/ai/fit", "1.2.3.4"), "/ai/fit"))
            .isEqualTo(ApiRateLimitFilter.Tier.AI);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/simulators/scenarios/1/ai-review", "1.2.3.4"), "/simulators/scenarios/1/ai-review"))
            .isEqualTo(ApiRateLimitFilter.Tier.AI);
        MockHttpServletRequest uploadReq = request("POST", "/api/projects/1/attachments", "1.2.3.4");
        uploadReq.setContentType("multipart/form-data; boundary=---123");
        assertThat(ApiRateLimitFilter.classify(uploadReq, "/projects/1/attachments"))
            .isEqualTo(ApiRateLimitFilter.Tier.UPLOAD);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/simulators/crossover", "1.2.3.4"), "/simulators/crossover"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/users/export", "1.2.3.4"), "/users/export"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/contacts/5/emails", "1.2.3.4"), "/contacts/5/emails"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/contacts/5/emails", "1.2.3.4"), "/contacts/5/emails"))
            .isEqualTo(ApiRateLimitFilter.Tier.GENERAL);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/network/posts/9/preview/refresh", "1.2.3.4"), "/network/posts/9/preview/refresh"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/push/test", "1.2.3.4"), "/users/push/test"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/projects/7/interview-brief/3", "1.2.3.4"), "/projects/7/interview-brief/3"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/projects/7/portal-links/11/rotate", "1.2.3.4"), "/projects/7/portal-links/11/rotate"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/projects/7/milestones/2/invoice", "1.2.3.4"), "/projects/7/milestones/2/invoice"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/quotes/5/send", "1.2.3.4"), "/quotes/5/send"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/quotes/5/invoice", "1.2.3.4"), "/quotes/5/invoice"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/quotes/5/deposit", "1.2.3.4"), "/quotes/5/deposit"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/invoices/5/issue", "1.2.3.4"), "/invoices/5/issue"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/invoices/5/credit-note", "1.2.3.4"), "/invoices/5/credit-note"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/invoices/5/reminded", "1.2.3.4"), "/invoices/5/reminded"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/compliance-packs", "1.2.3.4"), "/compliance-packs"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/cv-shares", "1.2.3.4"), "/users/cv-shares"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/security/2fa/verify", "1.2.3.4"), "/users/security/2fa/verify"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/security/2fa/enable", "1.2.3.4"), "/users/security/2fa/enable"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/security/2fa/disable", "1.2.3.4"), "/users/security/2fa/disable"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/change-password", "1.2.3.4"), "/users/change-password"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/me/deletion", "1.2.3.4"), "/users/me/deletion"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/api-tokens", "1.2.3.4"), "/users/api-tokens"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/webhooks/3/rotate-secret", "1.2.3.4"), "/users/webhooks/3/rotate-secret"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/calendar/feed-token/renew", "1.2.3.4"), "/calendar/feed-token/renew"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/expenses/forwarding-address/rotate", "1.2.3.4"), "/expenses/forwarding-address/rotate"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/users/booking-page/new-link", "1.2.3.4"), "/users/booking-page/new-link"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/search", "1.2.3.4"), "/search"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/users/cv", "1.2.3.4"), "/users/cv"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/users/billing/logos/4", "1.2.3.4"), "/users/billing/logos/4"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/users/billing/letterheads/4", "1.2.3.4"), "/users/billing/letterheads/4"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/users/billing/quote-terms-files/4", "1.2.3.4"), "/users/billing/quote-terms-files/4"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/offers/sites/freework/refresh", "1.2.3.4"), "/offers/sites/freework/refresh"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/network/membership/verification", "1.2.3.4"), "/network/membership/verification"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/clients/4/health", "1.2.3.4"), "/clients/4/health"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/companies/search", "1.2.3.4"), "/companies/search"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/skills-gap/trainings", "1.2.3.4"), "/offers/skills-gap/trainings"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/contacts/emails/scheduled", "1.2.3.4"), "/contacts/emails/scheduled"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/bookings/2/cancel", "1.2.3.4"), "/bookings/2/cancel"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/invoices/reconciliation", "1.2.3.4"), "/invoices/reconciliation"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/users/billing/templates", "1.2.3.4"), "/users/billing/templates"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/simulators/simulate", "1.2.3.4"), "/simulators/simulate"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/finance/cashflow", "1.2.3.4"), "/finance/cashflow"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/clients/4/scorecard", "1.2.3.4"), "/clients/4/scorecard"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/contacts/4/personal-data", "1.2.3.4"), "/contacts/4/personal-data"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/contacts/4/erase", "1.2.3.4"), "/contacts/4/erase"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/users/cv-profiles/4/audit", "1.2.3.4"), "/users/cv-profiles/4/audit"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/offers/market", "1.2.3.4"), "/offers/market"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("PATCH", "/api/projects/bulk", "1.2.3.4"), "/projects/bulk"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/compliance-documents/4/content", "1.2.3.4"), "/compliance-documents/4/content"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/projects", "1.2.3.4"), "/projects"))
            .isEqualTo(ApiRateLimitFilter.Tier.GENERAL);

        // User 1 hits AI limit (1/min)
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(1L, null, List.of()));
        MockHttpServletResponse u1First = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/ai/fit", "198.51.100.10"), u1First, new MockFilterChain());
        assertThat(u1First.getStatus()).isEqualTo(200);
        MockHttpServletResponse u1Second = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/ai/fit", "198.51.100.10"), u1Second, new MockFilterChain());
        assertThat(u1Second.getStatus()).isEqualTo(429);

        // User 2 behind the same corporate NAT IP still gets their own AI quota
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(2L, null, List.of()));
        MockHttpServletResponse u2First = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/ai/fit", "198.51.100.10"), u2First, new MockFilterChain());
        assertThat(u2First.getStatus()).isEqualTo(200);
    }

    @Test
    void skipsOptionsActuatorSseAndDisabledModeAndGuardsGlobalSearchLength() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
        ApiRateLimitFilter filter = new ApiRateLimitFilter(clock, true, new ApiRateLimitFilter.Limits(1, 1, 1, 1, 1, 1));

        assertThat(filter.shouldNotFilter(request("OPTIONS", "/api/projects", "1.2.3.4"))).isTrue();
        assertThat(filter.shouldNotFilter(request("GET", "/api/actuator/health", "1.2.3.4"))).isTrue();
        assertThat(filter.shouldNotFilter(request("GET", "/api/network/stream", "1.2.3.4"))).isFalse();
        assertThat(filter.shouldNotFilter(request("GET", "/api/projects", "1.2.3.4"))).isFalse();

        // Redact capability tokens and numeric IDs from logged paths
        assertThat(ApiRateLimitFilter.redactPath("/public/mission-portal/secret-tok-1234567890")).isEqualTo("/public/mission-portal/...");
        assertThat(ApiRateLimitFilter.redactPath("/public/emails/secret-tok.gif")).isEqualTo("/public/emails/...");
        assertThat(ApiRateLimitFilter.redactPath("/projects/42/contract-analysis")).isEqualTo("/projects/...");
        assertThat(ApiRateLimitFilter.redactPath("/")).isEqualTo("/");
        assertThat(ApiRateLimitFilter.redactPath(null)).isEqualTo("/");

        ApiRateLimitFilter disabled = new ApiRateLimitFilter(clock, false, new ApiRateLimitFilter.Limits(1, 1, 1, 1, 1, 1));
        assertThat(disabled.shouldNotFilter(request("GET", "/api/projects", "1.2.3.4"))).isTrue();

        GlobalSearchController searchController = new GlobalSearchController(mock(GlobalSearchService.class), mock(AccessGuard.class));
        assertThatThrownBy(() -> searchController.search("a".repeat(201), null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("200");
    }

    @Test
    void coversAllHeavyClassificationsZeroLimitRelativePathAndBucketEviction() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-06-01T10:00:00Z"));

        // Zero limit bypasses rate limiting and writes no X-RateLimit headers
        ApiRateLimitFilter unlimited = new ApiRateLimitFilter(clock, true, new ApiRateLimitFilter.Limits(0, 0, 0, 0, 0, 0));
        MockHttpServletResponse pass = new MockHttpServletResponse();
        unlimited.doFilter(request("GET", "/api/projects", "1.2.3.4"), pass, new MockFilterChain());
        assertThat(pass.getStatus()).isEqualTo(200);
        assertThat(pass.getHeader("X-RateLimit-Limit")).isNull();

        // All public and heavy API classifications
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/public", "1.2.3.4"), "/public"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/auth/login", "1.2.3.4"), "/auth/login"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/public/help/guide/other", "1.2.3.4"), "/public/help/guide/other"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC);
        for (String heavyPub : List.of("/public/compliance-packs/1", "/public/cv-shares/dossier",
                "/public/calendar/tok.ics", "/public/booking/ics/tok-1",
                "/public/mission-portal/tok-1/compliance/4", "/public/calculators/tjm", "/public/tools/facturx-check",
                "/public/market-report", "/public/network-files/1", "/public/help/guide/feedback")) {
            assertThat(ApiRateLimitFilter.classify(request("GET", "/api" + heavyPub, "1.2.3.4"), heavyPub))
                .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        }
        for (String heavyPubWrite : List.of("/public/testimonials/tok", "/public/activity-reports/decision",
                "/public/mission-portal/tok-1/cras/9/decision", "/public/booking/alice/slots",
                "/public/network-invitations/tok-1/decline", "/public/weekly-digest/unsubscribe")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyPubWrite, "1.2.3.4"), heavyPubWrite))
                .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        }
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/public/booking/alice", "1.2.3.4"), "/public/booking/alice"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC);
        for (String aiPath : List.of("/network/companies/acme/ai-summary", "/network/reviews/client/3/polish",
                "/users/cv-profiles/1/translate", "/expenses/receipts/5/reading", "/projects/42/contract-analysis")) {
            MockHttpServletRequest aiReq = request("POST", "/api" + aiPath, "1.2.3.4");
            if (aiPath.endsWith("/contract-analysis")) {
                aiReq.setContentType("multipart/form-data; boundary=---123");
            }
            assertThat(ApiRateLimitFilter.classify(aiReq, aiPath))
                .isEqualTo(ApiRateLimitFilter.Tier.AI);
        }
        for (String heavyApi : List.of("/invoices/1/pdf", "/invoices/1/docx", "/invoices/1/zip", "/invoices/1/email",
                "/quotes/1/email", "/contacts/csv", "/projects/10/portal-links", "/bookings/5/ics",
                "/users/notifications/test-digest", "/push/test", "/support/requests",
                "/contacts/emails/scheduled/4/retry", "/network/benchmark", "/analytics/skill-roi",
                "/projects/review/1", "/simulators/levers", "/simulators/holding",
                "/contacts/import", "/application-profile/dossier", "/users/cv-profiles/preview", "/network/stream",
                "/simulators/optimize", "/simulators/sweep", "/simulators/project", "/simulators/reverse")) {
            assertThat(ApiRateLimitFilter.classify(request("POST", "/api" + heavyApi, "1.2.3.4"), heavyApi))
                .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        }
        MockHttpServletRequest nonMultipart = request("POST", "/api/projects", "1.2.3.4");
        nonMultipart.setContentType("application/json");
        assertThat(ApiRateLimitFilter.classify(nonMultipart, "/projects")).isEqualTo(ApiRateLimitFilter.Tier.GENERAL);

        // relativePath null URI, empty contextPath, non-matching contextPath
        MockHttpServletRequest nullUri = new MockHttpServletRequest();
        nullUri.setRequestURI(null);
        assertThat(ApiRateLimitFilter.relativePath(nullUri)).isEqualTo("/");
        MockHttpServletRequest noCtx = new MockHttpServletRequest("GET", "/projects");
        noCtx.setContextPath("");
        assertThat(ApiRateLimitFilter.relativePath(noCtx)).isEqualTo("/projects");
        MockHttpServletRequest otherCtx = new MockHttpServletRequest("GET", "/other/projects");
        otherCtx.setContextPath("/api");
        assertThat(ApiRateLimitFilter.relativePath(otherCtx)).isEqualTo("/other/projects");
        MockHttpServletRequest nullCtx = new MockHttpServletRequest("GET", "/projects");
        nullCtx.setContextPath(null);
        assertThat(ApiRateLimitFilter.relativePath(nullCtx)).isEqualTo("/projects");

        // Exercise UPLOAD, HEAVY, PUBLIC, and unauthenticated GENERAL tiers plus bucket eviction & overflow clear
        ApiRateLimitFilter bounded = new ApiRateLimitFilter(clock, true, new ApiRateLimitFilter.Limits(5, 5, 5, 5, 5, 5), 2);
        MockHttpServletRequest up = request("POST", "/api/files", "10.0.0.1");
        up.setContentType("multipart/form-data; boundary=x");
        bounded.doFilter(up, new MockHttpServletResponse(), new MockFilterChain());
        bounded.doFilter(request("GET", "/api/application-profile/dossier", "10.0.0.2"), new MockHttpServletResponse(), new MockFilterChain());
        bounded.doFilter(request("GET", "/api/public/ping", "10.0.0.3"), new MockHttpServletResponse(), new MockFilterChain());
        // 4th key triggers eviction (unexpired windows stay); 5th & 6th trigger overflow clear (> 2 * maxTrackedKeys)
        bounded.doFilter(request("GET", "/api/projects", "10.0.0.4"), new MockHttpServletResponse(), new MockFilterChain());
        bounded.doFilter(request("GET", "/api/projects", "10.0.0.5"), new MockHttpServletResponse(), new MockFilterChain());
        bounded.doFilter(request("GET", "/api/projects", "10.0.0.6"), new MockHttpServletResponse(), new MockFilterChain());

        // Advance past window and trigger expired-window eviction
        bounded.doFilter(request("GET", "/api/projects", "10.0.0.7"), new MockHttpServletResponse(), new MockFilterChain());
        bounded.doFilter(request("GET", "/api/projects", "10.0.0.8"), new MockHttpServletResponse(), new MockFilterChain());
        clock.advance(Duration.ofSeconds(61));
        MockHttpServletResponse afterEvict = new MockHttpServletResponse();
        bounded.doFilter(request("GET", "/api/projects", "10.0.0.9"), afterEvict, new MockFilterChain());
        assertThat(afterEvict.getStatus()).isEqualTo(200);
    }

    @Test
    void classifiesAuthWritesAndPass15HeavyRoutes() {
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/auth/login", "1.2.3.4"), "/auth/login"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/auth/register", "1.2.3.4"), "/auth/register"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("POST", "/api/auth/password/forgot", "1.2.3.4"), "/auth/password/forgot"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/auth/sso", "1.2.3.4"), "/auth/sso"))
            .isEqualTo(ApiRateLimitFilter.Tier.PUBLIC_HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/support/requests/5/attachments/2", "1.2.3.4"), "/support/requests/5/attachments/2"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/search/posts", "1.2.3.4"), "/network/search/posts"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/search/members", "1.2.3.4"), "/network/search/members"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/conversations/search", "1.2.3.4"), "/network/conversations/search"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/feed/for-you", "1.2.3.4"), "/network/feed/for-you"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
        assertThat(ApiRateLimitFilter.classify(request("GET", "/api/network/feed/missions/matches", "1.2.3.4"), "/network/feed/missions/matches"))
            .isEqualTo(ApiRateLimitFilter.Tier.HEAVY);
    }

    private static MockHttpServletRequest request(String method, String uri, String remoteAddr) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setContextPath("/api");
        req.setRemoteAddr(remoteAddr);
        return req;
    }
}
