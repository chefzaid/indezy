package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.controller.AccountDeletionController;
import dev.swirlit.indezy.dto.LoginRequest;
import dev.swirlit.indezy.dto.LoginResponse;
import dev.swirlit.indezy.dto.TwoFactorCodeRequest;
import dev.swirlit.indezy.dto.TwoFactorSetupDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.service.TotpService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end HTTP integration tests for 2FA login (TOTP, same-step replay rejection, one-time recovery codes,
 * account-on-hold restore with 2FA, recovery-code disable) and Contact CRA-validator FK deletion cleanup.
 */
class TwoFactorLoginIntegrationTest extends TwoAccountsIntegrationTest {

    @Autowired
    private TotpService totpService;

    @Autowired
    private FreelanceRepository freelances;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ContactRepository contacts;

    @Autowired
    private ProjectRepository projects;

    private ResponseEntity<LoginResponse> login(String email, String code, Boolean restore) {
        LoginRequest req = new LoginRequest();
        req.setEmail(email);
        req.setPassword(PASSWORD);
        req.setTotpCode(code);
        req.setRestore(restore);
        return exchange("/auth/login", HttpMethod.POST, new HttpEntity<>(req), LoginResponse.class);
    }

    @Test
    void enforcesTotpReplayRecoveryCodesAccountRestoreAndDisableOverHttp() {
        // 1. Start 2FA setup -> returns secret + 8 recovery codes; verify to activate
        ResponseEntity<TwoFactorSetupDto> setup = call(alice, HttpMethod.POST, "/users/security/2fa/enable", "{}",
            TwoFactorSetupDto.class);
        assertThat(setup.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(setup.getBody()).isNotNull();
        String secret = setup.getBody().getSecret();
        List<String> recoveryCodes = setup.getBody().getRecoveryCodes();
        assertThat(recoveryCodes).hasSize(8);

        TwoFactorCodeRequest verifyReq = new TwoFactorCodeRequest();
        verifyReq.setCode(totpService.generateCurrentCode(secret));
        ResponseEntity<Boolean> verified = call(alice, HttpMethod.POST, "/users/security/2fa/verify", verifyReq, Boolean.class);
        assertThat(verified.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verified.getBody()).isTrue();

        // 2. Password-only login returns 401 with twoFactorRequired=true
        ResponseEntity<LoginResponse> challenge = login(aliceEmail, null, null);
        assertThat(challenge.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(challenge.getBody()).isNotNull();
        assertThat(challenge.getBody().getTwoFactorRequired()).isTrue();

        // 3. Login with valid TOTP (next step within +/-1 window since verify consumed current step); replaying it fails with 401
        String nextStepTotp = new TotpService(Clock.offset(Clock.systemUTC(), Duration.ofSeconds(30))).generateCurrentCode(secret);
        ResponseEntity<LoginResponse> totpLogin = login(aliceEmail, nextStepTotp, null);
        assertThat(totpLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(totpLogin.getBody()).isNotNull();
        assertThat(totpLogin.getBody().getToken()).isNotBlank();

        ResponseEntity<LoginResponse> replay = login(aliceEmail, nextStepTotp, null);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 4. Login with a one-time recovery code succeeds; reusing the same code is rejected
        String code0 = recoveryCodes.get(0);
        ResponseEntity<LoginResponse> recLogin = login(aliceEmail, code0, null);
        assertThat(recLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(recLogin.getBody().getToken()).isNotBlank();

        ResponseEntity<LoginResponse> recReplay = login(aliceEmail, code0, null);
        assertThat(recReplay.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 5. Put account on hold (requires confirmation email + currentPassword + valid 2FA/recovery code)
        Account freshAlice = new Account(recLogin.getBody().getToken(), alice.freelanceId());
        ResponseEntity<String> hold = call(freshAlice, HttpMethod.POST, "/users/me/deletion",
            new AccountDeletionController.Request(aliceEmail, PASSWORD, recoveryCodes.get(1)), String.class);
        assertThat(hold.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        // 6. Login while on hold without restore -> 409 accountOnHold=true; with restore=true -> 200 restored
        ResponseEntity<LoginResponse> onHoldResp = login(aliceEmail, recoveryCodes.get(2), null);
        assertThat(onHoldResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(onHoldResp.getBody()).isNotNull();
        assertThat(onHoldResp.getBody().getAccountOnHold()).isTrue();

        ResponseEntity<LoginResponse> restored = login(aliceEmail, recoveryCodes.get(3), true);
        assertThat(restored.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restored.getBody().getToken()).isNotBlank();

        // 7. Disable 2FA with a remaining recovery code -> password login works without 2FA
        Account restoredAlice = new Account(restored.getBody().getToken(), alice.freelanceId());
        TwoFactorCodeRequest disableReq = new TwoFactorCodeRequest();
        disableReq.setCode(recoveryCodes.get(4));
        ResponseEntity<Boolean> disabled = call(restoredAlice, HttpMethod.POST, "/users/security/2fa/disable",
            disableReq, Boolean.class);
        assertThat(disabled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(disabled.getBody()).isTrue();

        ResponseEntity<LoginResponse> plainLogin = login(aliceEmail, null, null);
        assertThat(plainLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(plainLogin.getBody().getToken()).isNotBlank();
    }

    @Test
    void deletingContactAssignedAsPrimaryAndSecondaryCraValidatorSucceedsAndClearsProjectRefs() {
        Freelance f = freelances.findById(alice.freelanceId()).orElseThrow();
        Client client = clients.findById(aliceClientId).orElseThrow();

        Contact validator = new Contact();
        validator.setFreelance(f);
        validator.setClient(client);
        validator.setFirstName("Claire");
        validator.setLastName("Validator");
        validator.setEmail("claire.validator@example.com");
        validator = contacts.save(validator);

        Project project = new Project();
        project.setFreelance(f);
        project.setClient(client);
        project.setRole("Cloud Platform Mission");
        project.setDailyRate(650);
        project.setStatus(ProjectStatus.WON);
        project.setActivityValidator(validator);
        project.setSecondaryActivityValidator(validator);
        project = projects.save(project);

        ResponseEntity<Void> deleted = call(alice, HttpMethod.DELETE, "/contacts/" + validator.getId(), null, Void.class);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        Project reloaded = projects.findById(project.getId()).orElseThrow();
        assertThat(reloaded.getActivityValidator()).isNull();
        assertThat(reloaded.getSecondaryActivityValidator()).isNull();
    }
}
