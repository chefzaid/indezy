package dev.swirlit.indezy.config;

import dev.swirlit.indezy.service.AccountSessionService;
import dev.swirlit.indezy.service.ApiTokenService;
import dev.swirlit.indezy.util.JwtUtil;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void coversNonBearerHeaderExistingAuthenticationAndInvalidTokenFlag() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        AccountSessionService sessions = mock(AccountSessionService.class);
        ApiTokenService apiTokens = mock(ApiTokenService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, sessions, apiTokens);
        FilterChain chain = mock(FilterChain.class);

        // 1. Non-Bearer Authorization header ignored
        MockHttpServletRequest basic = new MockHttpServletRequest();
        basic.addHeader("Authorization", "Basic dXNlcjpwYXNz");
        filter.doFilterInternal(basic, new MockHttpServletResponse(), chain);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // 2. Bearer token when SecurityContext already authenticated -> skipped
        var existing = new UsernamePasswordAuthenticationToken(99L, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(existing);
        MockHttpServletRequest alreadyAuth = new MockHttpServletRequest();
        alreadyAuth.addHeader("Authorization", "Bearer some-token");
        filter.doFilterInternal(alreadyAuth, new MockHttpServletResponse(), chain);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);
        verify(jwtUtil, never()).extractUsername("some-token");

        // 3. Bearer JWT where validateToken returns false -> anonymous
        SecurityContextHolder.clearContext();
        MockHttpServletRequest invalidJwt = new MockHttpServletRequest();
        invalidJwt.addHeader("Authorization", "Bearer invalid-jwt");
        when(jwtUtil.extractUsername("invalid-jwt")).thenReturn("alice@example.test");
        when(jwtUtil.extractUserId("invalid-jwt")).thenReturn(1L);
        when(jwtUtil.validateToken("invalid-jwt", "alice@example.test")).thenReturn(false);
        filter.doFilterInternal(invalidJwt, new MockHttpServletResponse(), chain);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(sessions, never()).authenticate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
