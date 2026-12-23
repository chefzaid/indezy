package dev.swirlit.indezy.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * RFC 6238 time-based one-time passwords (TOTP), compatible with authenticator apps
 * such as Google Authenticator (HMAC-SHA1, 6 digits, 30-second period).
 */
@Service
public class TotpService {

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int RECOVERY_CODE_COUNT = 8;
    private static final int RECOVERY_CODE_HALF = 4;
    private static final int SECRET_BYTES = 20;
    private static final int DIGITS = 6;
    private static final int PERIOD_SECONDS = 30;
    /** Accept codes from the adjacent time steps to tolerate clock drift. */
    private static final int WINDOW = 1;

    private final SecureRandom secureRandom = new SecureRandom();
    private final Clock clock;

    public TotpService() {
        this(Clock.systemUTC());
    }

    @Autowired
    public TotpService(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /** Generates a new random Base32-encoded shared secret. */
    public String generateSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        secureRandom.nextBytes(bytes);
        return base32Encode(bytes);
    }

    /** Generates one-time recovery codes formatted as {@code XXXX-XXXX}. */
    public List<String> generateRecoveryCodes() {
        List<String> codes = new ArrayList<>(RECOVERY_CODE_COUNT);
        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            StringBuilder code = new StringBuilder(RECOVERY_CODE_HALF * 2 + 1);
            for (int c = 0; c < RECOVERY_CODE_HALF * 2; c++) {
                if (c == RECOVERY_CODE_HALF) {
                    code.append('-');
                }
                code.append(RECOVERY_ALPHABET.charAt(secureRandom.nextInt(RECOVERY_ALPHABET.length())));
            }
            codes.add(code.toString());
        }
        return List.copyOf(codes);
    }

    /** Hashes a list of recovery codes with SHA-256 for storage, one hex digest per line. */
    public String encodeRecoveryCodes(List<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return null;
        }
        return codes.stream().map(this::hashRecoveryCode).collect(java.util.stream.Collectors.joining("\n"));
    }

    /**
     * Checks {@code candidate} against the stored newline-separated SHA-256 hashes in constant time.
     * When matched, returns the remaining hashes string (empty when the last code was used).
     */
    public Optional<String> consumeRecoveryCode(String storedHashes, String candidate) {
        if (storedHashes == null || storedHashes.isBlank() || candidate == null || candidate.isBlank()) {
            return Optional.empty();
        }
        String normalized = candidate.replace("-", "").replace(" ", "").trim().toUpperCase(Locale.ROOT);
        if (normalized.length() != RECOVERY_CODE_HALF * 2) {
            return Optional.empty();
        }
        byte[] candidateHash = hashRecoveryCode(normalized).getBytes(StandardCharsets.UTF_8);
        String[] lines = storedHashes.split("\\R");
        List<String> remaining = new ArrayList<>(lines.length);
        boolean matched = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!matched && MessageDigest.isEqual(trimmed.getBytes(StandardCharsets.UTF_8), candidateHash)) {
                matched = true;
            } else {
                remaining.add(trimmed);
            }
        }
        return matched ? Optional.of(String.join("\n", remaining)) : Optional.empty();
    }

    private String hashRecoveryCode(String code) {
        String normalized = code.replace("-", "").replace(" ", "").trim().toUpperCase(Locale.ROOT);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** Builds the {@code otpauth://} provisioning URI an authenticator app can consume. */
    public String buildProvisioningUri(String secret, String account, String issuer) {
        String encodedIssuer = urlEncode(issuer);
        return "otpauth://totp/" + encodedIssuer + ":" + urlEncode(account) +
            "?secret=" + secret +
            "&issuer=" + encodedIssuer +
            "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD_SECONDS;
    }

    /** Returns the TOTP valid right now for the given Base32 secret. */
    public String generateCurrentCode(String secret) {
        long counter = (clock.millis() / 1000L) / PERIOD_SECONDS;
        return generateCode(base32Decode(secret), counter);
    }

    /** True when {@code code} matches the current TOTP for {@code secret} (± one time step). */
    public boolean validateCode(String secret, String code) {
        return matchingStep(secret, code, null).isPresent();
    }

    /**
     * Returns the matched 30-second time-step counter when {@code code} matches {@code secret} (± one time step)
     * in constant time and is strictly newer than {@code lastAcceptedStep} (when provided), preventing replay.
     */
    public OptionalLong matchingStep(String secret, String code, Long lastAcceptedStep) {
        if (secret == null || code == null || code.length() != DIGITS) {
            return OptionalLong.empty();
        }
        byte[] key = base32Decode(secret);
        byte[] supplied = code.getBytes(StandardCharsets.UTF_8);
        long counter = (clock.millis() / 1000L) / PERIOD_SECONDS;
        OptionalLong matched = OptionalLong.empty();
        for (int offset = -WINDOW; offset <= WINDOW; offset++) {
            long step = counter + offset;
            byte[] expected = generateCode(key, step).getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(expected, supplied) &&
                    (lastAcceptedStep == null || step > lastAcceptedStep) &&
                    matched.isEmpty()) {
                matched = OptionalLong.of(step);
            }
        }
        return matched;
    }

    /** Computes the {@value #DIGITS}-digit TOTP for a raw key and time-step counter. */
    String generateCode(byte[] key, long counter) {
        byte[] counterBytes = new byte[8];
        for (int i = 7; i >= 0; i--) {
            counterBytes[i] = (byte) (counter & 0xff);
            counter >>= 8;
        }
        byte[] hash = hmacSha1(key, counterBytes);
        int start = hash[hash.length - 1] & 0x0f;
        int binary = ((hash[start] & 0x7f) << 24) |
            ((hash[start + 1] & 0xff) << 16) |
            ((hash[start + 2] & 0xff) << 8) |
            (hash[start + 3] & 0xff);
        int otp = binary % (int) Math.pow(10, DIGITS);
        return String.format("%0" + DIGITS + "d", otp);
    }

    private byte[] hmacSha1(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to compute TOTP", e);
        }
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String base32Encode(byte[] data) {
        StringBuilder result = new StringBuilder();
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                bitsLeft -= 5;
                result.append(BASE32_ALPHABET.charAt((buffer >> bitsLeft) & 0x1f));
            }
        }
        if (bitsLeft > 0) {
            result.append(BASE32_ALPHABET.charAt((buffer << (5 - bitsLeft)) & 0x1f));
        }
        return result.toString();
    }

    private byte[] base32Decode(String encoded) {
        String cleaned = encoded.trim().replace("=", "").replace(" ", "").toUpperCase(java.util.Locale.ROOT);
        int outputLength = cleaned.length() * 5 / 8;
        byte[] result = new byte[outputLength];
        int buffer = 0;
        int bitsLeft = 0;
        int index = 0;
        for (char c : cleaned.toCharArray()) {
            int value = BASE32_ALPHABET.indexOf(c);
            if (value < 0) {
                continue;
            }
            buffer = (buffer << 5) | value;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                bitsLeft -= 8;
                result[index++] = (byte) ((buffer >> bitsLeft) & 0xff);
            }
        }
        return result;
    }
}
