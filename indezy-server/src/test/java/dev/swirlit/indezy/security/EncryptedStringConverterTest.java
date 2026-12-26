package dev.swirlit.indezy.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EncryptedStringConverterTest {

    @Test
    void encryptsDecryptsRotatesKeysAndHandlesPlaintextNullAndCorruptValues() {
        // Fallback to jwtSecret when encryptionKey is blank or null, or equals jwtSecret
        EncryptedStringConverter jwtOnly = new EncryptedStringConverter("   ", "jwt-secret-1");
        EncryptedStringConverter nullKey = new EncryptedStringConverter(null, "jwt-secret-1");
        EncryptedStringConverter sameKey = new EncryptedStringConverter("jwt-secret-1", "jwt-secret-1");

        // Null, blank, and already-encrypted pass through unchanged
        assertThat(jwtOnly.convertToDatabaseColumn(null)).isNull();
        assertThat(jwtOnly.convertToDatabaseColumn("   ")).isEqualTo("   ");
        assertThat(jwtOnly.convertToDatabaseColumn("enc:v1:already")).isEqualTo("enc:v1:already");
        assertThat(jwtOnly.convertToEntityAttribute(null)).isNull();
        assertThat(jwtOnly.convertToEntityAttribute("legacy-plain")).isEqualTo("legacy-plain");

        // Round-trip encrypt & decrypt
        String sealedWithJwt = jwtOnly.convertToDatabaseColumn("totp-seed-123");
        assertThat(sealedWithJwt).startsWith(EncryptedStringConverter.PREFIX);
        assertThat(nullKey.convertToEntityAttribute(sealedWithJwt)).isEqualTo("totp-seed-123");
        assertThat(sameKey.convertToEntityAttribute(sealedWithJwt)).isEqualTo("totp-seed-123");

        // Key rotation: primary encryptionKey differs from jwtSecret -> reads legacy ciphertext via fallbackKey
        EncryptedStringConverter rotated = new EncryptedStringConverter("new-primary-key", "jwt-secret-1");
        assertThat(rotated.convertToEntityAttribute(sealedWithJwt)).isEqualTo("totp-seed-123");
        String sealedWithNew = rotated.convertToDatabaseColumn("webhook-secret");
        assertThat(rotated.convertToEntityAttribute(sealedWithNew)).isEqualTo("webhook-secret");

        // No-arg JPA constructor delegates to the most recently registered Spring converter
        EncryptedStringConverter jpa = new EncryptedStringConverter();
        assertThat(jpa.convertToEntityAttribute(sealedWithNew)).isEqualTo("webhook-secret");
        assertThat(jpa.convertToDatabaseColumn("via-jpa")).startsWith(EncryptedStringConverter.PREFIX);

        // Tampered ciphertext fails both primary and fallback keys cleanly
        String corrupt = EncryptedStringConverter.PREFIX +
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> rotated.convertToEntityAttribute(corrupt))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("decrypted");
        assertThatThrownBy(() -> jwtOnly.convertToEntityAttribute(corrupt))
            .isInstanceOf(IllegalStateException.class);

        // Uninitialized static converter throws cleanly for both directions
        Object previous = org.springframework.test.util.ReflectionTestUtils.getField(EncryptedStringConverter.class, "active");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(EncryptedStringConverter.class, "active", null);
            assertThatThrownBy(() -> jpa.convertToDatabaseColumn("secret")).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> jpa.convertToEntityAttribute("enc:v1:abc")).isInstanceOf(IllegalStateException.class);
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(EncryptedStringConverter.class, "active", previous);
        }
    }
}
