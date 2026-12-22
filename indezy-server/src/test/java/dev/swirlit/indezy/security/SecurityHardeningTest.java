package dev.swirlit.indezy.security;

import dev.swirlit.indezy.ai.AiKeyCipher;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.scraping.PublicHosts;
import dev.swirlit.indezy.service.WebhookAddresses;
import dev.swirlit.indezy.util.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.ByteBuffer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityHardeningTest {

    @Test
    void encryptsSecretsAtRestAndReadsLegacyPlaintextAndFallbackKey() {
        EncryptedStringConverter legacy = new EncryptedStringConverter("", "old-jwt-secret-of-sufficient-length-123456");
        String legacyCiphertext = legacy.convertToDatabaseColumn("JBSWY3DPEHPK3PXP");
        assertThat(legacyCiphertext).startsWith(EncryptedStringConverter.PREFIX).doesNotContain("JBSWY3DPEHPK3PXP");
        assertThat(legacy.convertToEntityAttribute(legacyCiphertext)).isEqualTo("JBSWY3DPEHPK3PXP");
        assertThat(legacy.convertToEntityAttribute("PLAIN_LEGACY_SECRET")).isEqualTo("PLAIN_LEGACY_SECRET");

        // Rotating to a dedicated INDEZY_ENCRYPTION_KEY still decrypts rows encrypted with the old JWT secret.
        EncryptedStringConverter rotated = new EncryptedStringConverter(
            "dedicated-encryption-key-of-sufficient-length-999",
            "old-jwt-secret-of-sufficient-length-123456");
        assertThat(rotated.convertToEntityAttribute(legacyCiphertext)).isEqualTo("JBSWY3DPEHPK3PXP");
        String freshCiphertext = rotated.convertToDatabaseColumn("whsec_new");
        assertThat(rotated.convertToEntityAttribute(freshCiphertext)).isEqualTo("whsec_new");
    }

    @Test
    void aiKeyCipherSupportsDedicatedKeyWithJwtFallback() {
        AiKeyCipher oldCipher = new AiKeyCipher("old-jwt-secret-of-sufficient-length-123456");
        String encrypted = oldCipher.encrypt("sk-ant-test-key");
        AiKeyCipher migrated = new AiKeyCipher("dedicated-encryption-key-of-sufficient-length-999",
            "old-jwt-secret-of-sufficient-length-123456");
        assertThat(migrated.decrypt(encrypted)).isEqualTo("sk-ant-test-key");
        String reencrypted = migrated.encrypt("sk-ant-new-key");
        assertThat(migrated.decrypt(reencrypted)).isEqualTo("sk-ant-new-key");
    }

    @Test
    void jwtUtilRejectsDefaultOrShortSecretsWhenStrictModeEnabled() {
        JwtUtil util = new JwtUtil();
        ReflectionTestUtils.setField(util, "requireStrongSecret", true);
        ReflectionTestUtils.setField(util, "secret", "indezy-super-secret-key-change-in-production");
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(util, "validateSecret"))
            .isInstanceOf(IllegalStateException.class);

        ReflectionTestUtils.setField(util, "secret", "too-short");
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(util, "validateSecret"))
            .isInstanceOf(IllegalStateException.class);

        ReflectionTestUtils.setField(util, "secret", "0123456789abcdef0123456789abcdef0123456789abcdef");
        ReflectionTestUtils.invokeMethod(util, "validateSecret");
    }

    @Test
    void blocksExtendedReservedRangesAndNonStandardWebhookPorts() throws Exception {
        assertThat(PublicHosts.isPublicAddress(InetAddress.getByName("192.0.0.1"))).isFalse();
        assertThat(PublicHosts.isPublicAddress(InetAddress.getByName("198.18.0.1"))).isFalse();
        assertThat(PublicHosts.isPublicAddress(InetAddress.getByName("240.0.0.1"))).isFalse();
        assertThat(PublicHosts.isPublicAddress(InetAddress.getByName("64:ff9b::1.2.3.4"))).isFalse();
        assertThat(PublicHosts.isPublicAddress(InetAddress.getByName("2002:c0a8:0101::1"))).isFalse();
        assertThat(PublicHosts.isPublicAddress(InetAddress.getByName("2001:0000:4136:e378::1"))).isFalse();
        assertThat(PublicHosts.isPublicAddress(InetAddress.getByName("1.1.1.1"))).isTrue();

        WebhookAddresses strict = new WebhookAddresses(false);
        assertThatThrownBy(() -> strict.requireValid("https://example.org:8443/hook"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("443");
    }

    @Test
    void imageDimensionsRejectsPixelBombsBeforeDecoding() throws Exception {
        BufferedImage small = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(small, "png", out);
        byte[] png = out.toByteArray();
        ImageDimensions.checkMaxPixels(png, ImageDimensions.MAX_PIXELS);

        // Patch PNG IHDR width/height (bytes 16..23) to 10000x10000 (100M pixels) without allocating anything.
        byte[] bomb = png.clone();
        ByteBuffer.wrap(bomb, 16, 8).putInt(10_000).putInt(10_000);
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(bomb, ImageDimensions.MAX_PIXELS))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
