package dev.swirlit.indezy.ai;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiKeyCipherTest {

    @Test
    void keepsAKeyUnreadableWithoutTheServersSecret() {
        AiKeyCipher cipher = new AiKeyCipher("server-secret");
        String sealed = cipher.encrypt("sk-ant-abc123");
        assertThat(sealed).doesNotContain("sk-ant").isNotEqualTo(cipher.encrypt("sk-ant-abc123"));
        assertThat(cipher.decrypt(sealed)).isEqualTo("sk-ant-abc123");
        assertThatThrownBy(() -> new AiKeyCipher("another-secret").decrypt(sealed)).isInstanceOf(IllegalStateException.class);

        // Dedicated encryption key decrypts keys sealed with legacy JWT secret via fallbackKey
        AiKeyCipher rotated = new AiKeyCipher("dedicated-encryption-key", "server-secret");
        assertThat(rotated.decrypt(sealed)).isEqualTo("sk-ant-abc123");
        String fresh = rotated.encrypt("sk-ant-new");
        assertThat(rotated.decrypt(fresh)).isEqualTo("sk-ant-new");

        // Blank, null, or equal encryptionKey falls back cleanly without separate fallbackKey
        assertThat(new AiKeyCipher("   ", "server-secret").decrypt(sealed)).isEqualTo("sk-ant-abc123");
        assertThat(new AiKeyCipher(null, "server-secret").decrypt(sealed)).isEqualTo("sk-ant-abc123");
        assertThat(new AiKeyCipher("server-secret", "server-secret").decrypt(sealed)).isEqualTo("sk-ant-abc123");
    }
}
