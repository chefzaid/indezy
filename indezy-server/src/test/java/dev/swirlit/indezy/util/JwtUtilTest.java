package dev.swirlit.indezy.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class JwtUtilTest {

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "test-secret-key-for-jwt-token-generation-and-validation");
        ReflectionTestUtils.setField(jwtUtil, "expiration", 86400000L); // 24 hours
    }

    @Test
    void generateToken_ShouldCreateValidToken() {
        // Given
        String username = "test@example.com";
        Long userId = 1L;

        // When
        String token = jwtUtil.generateToken(username, userId, "session-key");

        // Then
        assertThat(token).isNotNull();
        assertThat(token).isNotEmpty();
        assertThat(token.split("\\.")).hasSize(3); // JWT has 3 parts separated by dots
    }

    @Test
    void extractUsername_ShouldReturnCorrectUsername() {
        // Given
        String username = "test@example.com";
        Long userId = 1L;
        String token = jwtUtil.generateToken(username, userId, "session-key");

        // When
        String extractedUsername = jwtUtil.extractUsername(token);

        // Then
        assertThat(extractedUsername).isEqualTo(username);
    }

    @Test
    void extractUserId_ShouldReturnCorrectUserId() {
        // Given
        String username = "test@example.com";
        Long userId = 1L;
        String token = jwtUtil.generateToken(username, userId, "session-key");

        // When
        Long extractedUserId = jwtUtil.extractUserId(token);
        assertThat(jwtUtil.extractSessionKey(token)).isEqualTo("session-key");

        // Then
        assertThat(extractedUserId).isEqualTo(userId);
    }

    @Test
    void validateToken_ShouldReturnTrue_WhenTokenIsValid() {
        // Given
        String username = "test@example.com";
        Long userId = 1L;
        String token = jwtUtil.generateToken(username, userId, "session-key");

        // When
        Boolean isValid = jwtUtil.validateToken(token, username);

        // Then
        assertThat(isValid).isTrue();
    }

    @Test
    void validateToken_ShouldReturnFalse_WhenUsernameDoesNotMatch() {
        // Given
        String username = "test@example.com";
        String differentUsername = "different@example.com";
        Long userId = 1L;
        String token = jwtUtil.generateToken(username, userId, "session-key");

        // When
        Boolean isValid = jwtUtil.validateToken(token, differentUsername);

        // Then
        assertThat(isValid).isFalse();
    }

    @Test
    void extractExpiration_ShouldReturnFutureInstant() {
        // Given
        String username = "test@example.com";
        Long userId = 1L;
        String token = jwtUtil.generateToken(username, userId, "session-key");

        // When
        var expiration = jwtUtil.extractExpiration(token);

        // Then
        assertThat(expiration).isAfter(java.time.Instant.now());
    }

    @Test
    void coversClockSetterStrongSecretValidationAndClockSkewedExpiry() {
        // Null clock is ignored; non-null clock replaces system clock
        jwtUtil.setClock(null);
        String token = jwtUtil.generateToken("test@example.com", 1L, "sid-1");
        assertThat(jwtUtil.validateToken(token, "test@example.com")).isTrue();

        // Advance JwtUtil's clock past expiration while JJWT parser still sees wall-clock valid token
        jwtUtil.setClock(java.time.Clock.fixed(java.time.Instant.now().plusSeconds(100_000), java.time.ZoneOffset.UTC));
        assertThat(jwtUtil.validateToken(token, "test@example.com")).isFalse();

        // Strong secret enforcement rejects null, blank, default dev secret, and short secrets; accepts strong secret
        ReflectionTestUtils.setField(jwtUtil, "requireStrongSecret", true);
        jwtUtil.validateSecret();

        for (String weak : new String[] {null, "   ", JwtUtil.DEFAULT_DEV_SECRET, "too-short"}) {
            ReflectionTestUtils.setField(jwtUtil, "secret", weak);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> jwtUtil.validateSecret())
                .isInstanceOf(IllegalStateException.class);
        }
    }
}
