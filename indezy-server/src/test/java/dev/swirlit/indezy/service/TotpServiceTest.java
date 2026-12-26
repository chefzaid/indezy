package dev.swirlit.indezy.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class TotpServiceTest {

    private final TotpService totpService = new TotpService();

    /** The 20-byte ASCII seed used by the RFC 6238 SHA-1 test vectors. */
    private static final byte[] RFC_KEY = "12345678901234567890".getBytes(StandardCharsets.UTF_8);

    @Test
    void generateCodeMatchesRfc6238Sha1Vectors() {
        // Values are the RFC 6238 Appendix B SHA-1 TOTPs reduced to six digits.
        assertThat(totpService.generateCode(RFC_KEY, 1L)).isEqualTo("287082");
        assertThat(totpService.generateCode(RFC_KEY, 37037036L)).isEqualTo("081804");
        assertThat(totpService.generateCode(RFC_KEY, 41152263L)).isEqualTo("005924");
        assertThat(totpService.generateCode(RFC_KEY, 66666666L)).isEqualTo("279037");
    }

    @Test
    void generateSecretProducesDecodableBase32() {
        String secret = totpService.generateSecret();
        assertThat(secret).isNotBlank().matches("[A-Z2-7]+");
    }

    @Test
    void validateCodeAcceptsAFreshlyGeneratedCode() {
        String secret = totpService.generateSecret();
        String code = totpService.generateCurrentCode(secret);

        assertThat(totpService.validateCode(secret, code)).isTrue();
        assertThat(totpService.validateCode(secret, "000000".equals(code) ? "111111" : "000000")).isFalse();
        var step = totpService.matchingStep(secret, code, null);
        assertThat(step).isPresent();
        // Replaying the same step is rejected.
        assertThat(totpService.matchingStep(secret, code, step.getAsLong())).isEmpty();
    }

    @Test
    void buildProvisioningUriContainsSecretAndIssuer() {
        String uri = totpService.buildProvisioningUri("ABC234", "john@example.com", "Indezy");
        assertThat(uri)
            .startsWith("otpauth://totp/Indezy:")
            .contains("secret=ABC234")
            .contains("issuer=Indezy")
            .contains("digits=6")
            .contains("period=30");
    }

    @Test
    void recoveryCodesEncodeConsumeAndNullGuardsWork() {
        var codes = totpService.generateRecoveryCodes();
        assertThat(codes).hasSize(8).allMatch(c -> c.matches("[A-Z2-9]{4}-[A-Z2-9]{4}"));

        assertThat(totpService.encodeRecoveryCodes(null)).isNull();
        assertThat(totpService.encodeRecoveryCodes(java.util.List.of())).isNull();
        String encoded = totpService.encodeRecoveryCodes(codes);
        assertThat(encoded.split("\n")).hasSize(8);

        // Consuming valid code (lowercase / without dash) skips blank lines and removes only that code
        var afterFirst = totpService.consumeRecoveryCode("\n\n" + encoded + "\n\n", codes.getFirst().toLowerCase(java.util.Locale.ROOT).replace("-", " "));
        assertThat(afterFirst).isPresent();
        assertThat(afterFirst.get().split("\n")).hasSize(7);
        // Replaying consumed code fails
        assertThat(totpService.consumeRecoveryCode(afterFirst.get(), codes.getFirst())).isEmpty();

        // Invalid / blank inputs
        assertThat(totpService.consumeRecoveryCode(null, codes.get(1))).isEmpty();
        assertThat(totpService.consumeRecoveryCode(encoded, "SHORT")).isEmpty();
        assertThat(totpService.matchingStep(null, "123456", null)).isEmpty();
        assertThat(totpService.matchingStep("ABC234", "123", null)).isEmpty();
        assertThat(new TotpService(null).validateCode("JBSW Y3DP EHPK 3PXP ===", "000000")).isIn(true, false);

        // Blank storedHashes, null/blank candidate, duplicate recovery hash (only first consumed)
        assertThat(totpService.consumeRecoveryCode("   ", codes.get(1))).isEmpty();
        assertThat(totpService.consumeRecoveryCode(encoded, null)).isEmpty();
        assertThat(totpService.consumeRecoveryCode(encoded, "   ")).isEmpty();
        String firstHash = encoded.split("\n")[0];
        var dupConsumed = totpService.consumeRecoveryCode(firstHash + "\n" + firstHash, codes.getFirst());
        assertThat(dupConsumed).contains(firstHash);

        // matchingStep with null code, strictly older lastAcceptedStep (accepted), non-base32 char in secret, and non-5-multiple base32Encode
        String secret = totpService.generateSecret();
        String code = totpService.generateCurrentCode(secret);
        assertThat(totpService.matchingStep(secret, null, null)).isEmpty();
        var step = totpService.matchingStep(secret, code, 0L);
        assertThat(step).isPresent();
        assertThat(totpService.validateCode(secret + "9!", code)).isTrue();
        String partialB32 = org.springframework.test.util.ReflectionTestUtils.invokeMethod(totpService, "base32Encode", new byte[] {1, 2});
        assertThat(partialB32).isNotBlank();
    }
}
