package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.Map;
import java.util.UUID;

import static dev.swirlit.indezy.integration.RacedOnce.racedOnce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * A first sign-in through Keycloak in two tabs at once: both requests find no account (or no workspace) and create it,
 * the second breaking the unique email; tried once more, it signs in to the account the first created. A registration
 * sent twice at once: the second is told the account exists.
 */
@MockitoSpyBean(types = {UserRepository.class, FreelanceRepository.class, org.springframework.security.crypto.password.PasswordEncoder.class})
class SignInRaceIntegrationTest extends TwoAccountsIntegrationTest {

    @MockitoBean
    private JwtDecoder keycloakJwtDecoder;

    @Autowired
    private UserRepository users;

    @Autowired
    private FreelanceRepository freelances;

    private String identity() {
        String email = "sso-" + UUID.randomUUID() + "@example.org";
        when(keycloakJwtDecoder.decode("keycloak-token")).thenReturn(Jwt.withTokenValue("keycloak-token").header("alg", "RS256")
            .claim("email", email).claim("preferred_username", "lea").claim("email_verified", true).claim("given_name", "Léa").build());
        return email;
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map> signIn() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Auth-Request-Access-Token", "keycloak-token");
        return exchange("/auth/sso", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void signsInToTheAccountAnotherTabCreatedAtTheSameMoment() {
        String email = identity();
        Object workspace = ((Map<String, Object>) signIn().getBody().get("user")).get("id");
        racedOnce(users).findByEmail(email);

        ResponseEntity<Map> again = signIn();

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Map<String, Object>) again.getBody().get("user")).containsEntry("id", workspace).containsEntry("email", email);
        assertThat(users.findAll()).filteredOn(user -> user.getEmail().equals(email)).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void signsInToTheWorkspaceAnotherTabCreatedAtTheSameMoment() {
        String email = identity();
        Object workspace = ((Map<String, Object>) signIn().getBody().get("user")).get("id");
        racedOnce(freelances).findByEmail(email);

        ResponseEntity<Map> again = signIn();

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((Map<String, Object>) again.getBody().get("user")).containsEntry("id", workspace);
        assertThat(freelances.findAll()).filteredOn(freelance -> email.equals(freelance.getEmail())).hasSize(1);
    }

    @Test
    void tellsASecondRegistrationAtTheSameMomentThatTheAccountExists() {
        String email = "twice-" + UUID.randomUUID() + "@example.org";
        Map<String, Object> form = Map.of("firstName", "Léa", "lastName", "Martin", "email", email, "password", PASSWORD);
        assertThat(post("/auth/register", form).getStatusCode()).isEqualTo(HttpStatus.OK);
        racedOnce(users).findByEmail(email);

        assertThat(post("/auth/register", form).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(users.findAll()).filteredOn(user -> user.getEmail().equals(email)).hasSize(1);
    }

    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwords;

    /**
     * Hashing a password takes a moment: registering, signing in and changing the password hash it with no transaction
     * open, so no connection is held.
     */
    @Test
    void hashesAndChecksPasswordsOutsideAnyTransaction() {
        java.util.List<Boolean> inTransaction = new java.util.concurrent.CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
            inTransaction.add(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(passwords).encode(any());
        doAnswer(invocation -> {
            inTransaction.add(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(passwords).matches(any(), any());

        String email = "hash." + UUID.randomUUID() + "@example.com";
        Account account = registerAs(email);
        dev.swirlit.indezy.dto.LoginRequest login = new dev.swirlit.indezy.dto.LoginRequest();
        login.setEmail(email);
        login.setPassword(PASSWORD);
        ResponseEntity<Map> signedIn = post("/auth/login", login);

        assertThat(signedIn.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(signedIn.getBody().get("token")).isNotNull();
        ResponseEntity<String> changed = call(account, HttpMethod.POST, "/users/change-password",
            Map.of("currentPassword", PASSWORD, "newPassword", "N3w-Password!", "confirmPassword", "N3w-Password!"), String.class);

        assertThat(changed.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(inTransaction).hasSize(4).containsOnly(false);
        login.setPassword("N3w-Password!");
        assertThat(post("/auth/login", login).getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
