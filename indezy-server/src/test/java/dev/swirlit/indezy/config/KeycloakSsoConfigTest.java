package dev.swirlit.indezy.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KeycloakSsoConfigTest {

    private static Jwt token(List<String> audience) {
        Jwt.Builder builder = Jwt.withTokenValue("token").header("alg", "RS256").subject("lea@example.com");
        return audience == null ? builder.build() : builder.audience(audience).build();
    }

    @Test
    void acceptsTheProxysAudienceAndRefusesAnotherOrNone() {
        OAuth2TokenValidator<Jwt> validator = KeycloakSsoConfig.audienceValidator("oauth2-proxy");

        assertThat(validator.validate(token(List.of("account", "oauth2-proxy"))).hasErrors()).isFalse();
        assertThat(validator.validate(token(List.of("account"))).hasErrors()).isTrue();
        // A token without an audience claim is refused as invalid, not a server error.
        assertThat(validator.validate(token(null)).hasErrors()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void keycloakJwtDecoderValidatesIssuerBeforeAudience() {
        var decoder = new KeycloakSsoConfig().keycloakJwtDecoder(
            "https://keycloak.test/realms/swirl",
            "https://keycloak.test/realms/swirl/protocol/openid-connect/certs",
            "oauth2-proxy");
        OAuth2TokenValidator<Jwt> combined = (OAuth2TokenValidator<Jwt>) org.springframework.test.util.ReflectionTestUtils
            .getField(decoder, "jwtValidator");

        Jwt wrongIssuer = Jwt.withTokenValue("t").header("alg", "RS256")
            .issuer("https://wrong.test").audience(List.of("oauth2-proxy"))
            .issuedAt(java.time.Instant.now()).expiresAt(java.time.Instant.now().plusSeconds(60)).build();
        assertThat(combined.validate(wrongIssuer).hasErrors()).isTrue();

        Jwt valid = Jwt.withTokenValue("t").header("alg", "RS256")
            .issuer("https://keycloak.test/realms/swirl").audience(List.of("oauth2-proxy"))
            .issuedAt(java.time.Instant.now()).expiresAt(java.time.Instant.now().plusSeconds(60)).build();
        assertThat(combined.validate(valid).hasErrors()).isFalse();
    }
}
