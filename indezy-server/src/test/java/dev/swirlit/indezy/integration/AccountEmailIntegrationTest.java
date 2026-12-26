package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.mail.Email;
import dev.swirlit.indezy.mail.ResendMailer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Accounts with a password in production, Resend replaced: registering sends a confirmation link and opens nothing,
 * signing in waits for it, the link signs in; a forgotten password gets a link that sets a new one and ends the other
 * sessions; asking for an unknown address answers the same.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"indezy.security.permit-all=false", "indezy.auth.email-verification=true", "indezy.mail.resend-api-key=re_test"})
@AutoConfigureRestTestClient
@ActiveProfiles("test")
class AccountEmailIntegrationTest {

    private static final Pattern TOKEN = Pattern.compile("/(?:verify-email|reset-password)#([A-Za-z0-9%_-]+)");

    @Autowired
    private RestTestClient rest;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private ResendMailer mailer;

    private EntityExchangeResult<Map> post(String path, Object body) {
        return rest.post().uri(path).body(body).exchange().returnResult(Map.class);
    }

    private String sentToken() throws Exception {
        ArgumentCaptor<Email> sent = ArgumentCaptor.forClass(Email.class);
        verify(mailer).send(sent.capture());
        Matcher match = TOKEN.matcher(sent.getValue().text());
        assertThat(match.find()).isTrue();
        clearInvocations(mailer);
        return URLDecoder.decode(match.group(1), StandardCharsets.UTF_8);
    }

    @Test
    void confirmsTheEmailBeforeSigningInAndResetsAForgottenPassword() throws Exception {
        when(mailer.configured()).thenReturn(true);
        // Each email goes once its link is committed: another connection already finds it.
        when(mailer.send(any())).thenAnswer(invocation -> {
            Integer saved = jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ? AND (email_verification_hash IS NOT NULL OR " +
                "password_reset_hash IS NOT NULL)", Integer.class, invocation.getArgument(0, Email.class).to());
            if (saved == null || saved != 1) {
                throw new IllegalStateException("Emailed before its link was committed");
            }
            return "e-1";
        });
        String email = "camille." + UUID.randomUUID() + "@example.com";
        Map<String, Object> registration = Map.of("firstName", "Camille", "lastName", "Test", "email", email, "password", "Password123!");

        EntityExchangeResult<Map> registered = post("/auth/register", registration);
        assertThat(registered.getStatus()).isEqualTo(HttpStatus.OK);
        assertThat(registered.getResponseBody()).containsEntry("emailVerificationRequired", true).containsEntry("token", null);
        String verification = sentToken();
        // Signing in waits for the link; asking again within two minutes sends nothing more.
        EntityExchangeResult<Map> early = post("/auth/login", Map.of("email", email, "password", "Password123!"));
        assertThat(early.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(early.getResponseBody()).containsEntry("emailVerificationRequired", true);
        assertThat(post("/auth/verify-email/resend", Map.of("email", email)).getStatus()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(mailer, never()).send(any());
        assertThat(post("/auth/verify-email", Map.of("token", "wrong")).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);

        EntityExchangeResult<Map> verified = post("/auth/verify-email", Map.of("token", verification));
        assertThat(verified.getStatus()).isEqualTo(HttpStatus.OK);
        String session = (String) verified.getResponseBody().get("token");
        assertThat(session).isNotBlank();
        assertThat(post("/auth/verify-email", Map.of("token", verification)).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("/auth/login", Map.of("email", email, "password", "Password123!")).getStatus()).isEqualTo(HttpStatus.OK);

        // A forgotten password: an unknown address answers the same, and sends nothing.
        assertThat(post("/auth/password/forgot", Map.of("email", "nobody." + UUID.randomUUID() + "@example.com")).getStatus())
            .isEqualTo(HttpStatus.NO_CONTENT);
        verify(mailer, never()).send(any());
        jdbc.update("UPDATE users SET account_email_sent_at = NULL WHERE email = ?", email);
        assertThat(post("/auth/password/forgot", Map.of("email", email)).getStatus()).isEqualTo(HttpStatus.NO_CONTENT);
        String reset = sentToken();
        assertThat(post("/auth/password/reset", Map.of("token", reset, "password", "short")).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        EntityExchangeResult<Map> renewed = post("/auth/password/reset", Map.of("token", reset, "password", "NewPassword456!"));
        assertThat(renewed.getStatus()).isEqualTo(HttpStatus.OK);
        assertThat((String) renewed.getResponseBody().get("token")).isNotBlank();
        assertThat(post("/auth/password/reset", Map.of("token", reset, "password", "NewPassword456!")).getStatus())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("/auth/login", Map.of("email", email, "password", "Password123!")).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post("/auth/login", Map.of("email", email, "password", "NewPassword456!")).getStatus()).isEqualTo(HttpStatus.OK);
        // The session opened before the reset ended with it.
        assertThat(rest.get().uri("/users/profile").headers(h -> h.setBearerAuth(session))
            .exchange().returnResult(String.class).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // An expired link works no more.
        jdbc.update("UPDATE users SET account_email_sent_at = NULL WHERE email = ?", email);
        post("/auth/password/forgot", Map.of("email", email));
        String late = sentToken();
        jdbc.update("UPDATE users SET password_reset_expires_at = ? WHERE email = ?",
            java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)), email);
        assertThat(post("/auth/password/reset", Map.of("token", late, "password", "Another789!")).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
