package dev.swirlit.indezy.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts sensitive persisted secrets (such as TOTP seeds and webhook signing keys) at rest using AES-256-GCM
 * with a random 96-bit nonce per write. Values written before encryption was enabled (lacking the {@value #PREFIX}
 * marker) are read back seamlessly as plaintext and encrypted on the next update.
 */
@Component
@Converter
public final class EncryptedStringConverter implements AttributeConverter<String, String> {

    static final String PREFIX = "enc:v1:";
    private static final int NONCE = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static volatile EncryptedStringConverter active;

    private final SecretKeySpec primaryKey;
    private final SecretKeySpec fallbackKey;

    /** Used by JPA when instantiating the converter without Spring; delegates to the Spring-configured instance. */
    public EncryptedStringConverter() {
        this.primaryKey = null;
        this.fallbackKey = null;
    }

    @Autowired
    public EncryptedStringConverter(@Value("${indezy.encryption.key:}") String encryptionKey,
                                    @Value("${jwt.secret}") String jwtSecret) {
        String primarySecret = encryptionKey != null && !encryptionKey.isBlank() ? encryptionKey : jwtSecret;
        this.primaryKey = derive(primarySecret);
        this.fallbackKey = encryptionKey != null && !encryptionKey.isBlank() && !encryptionKey.equals(jwtSecret) ?
            derive(jwtSecret) : null;
        registerActive(this);
    }

    private static void registerActive(EncryptedStringConverter converter) {
        active = converter;
    }

    private EncryptedStringConverter delegate() {
        if (primaryKey != null) {
            return this;
        }
        return active;
    }

    @Override
    public String convertToDatabaseColumn(String attribute) {
        if (attribute == null || attribute.isBlank() || attribute.startsWith(PREFIX)) {
            return attribute;
        }
        EncryptedStringConverter converter = delegate();
        if (converter == null) {
            throw new IllegalStateException("Encryption converter is not initialized");
        }
        return converter.encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        if (dbData == null || !dbData.startsWith(PREFIX)) {
            return dbData;
        }
        EncryptedStringConverter converter = delegate();
        if (converter == null) {
            throw new IllegalStateException("Encryption converter is not initialized");
        }
        return converter.decrypt(dbData.substring(PREFIX.length()));
    }

    String encrypt(String plain) {
        try {
            byte[] nonce = new byte[NONCE];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, primaryKey, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] combined = ByteBuffer.allocate(NONCE + sealed.length).put(nonce).put(sealed).array();
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Secret could not be encrypted", e);
        }
    }

    String decrypt(String encoded) {
        byte[] bytes = Base64.getDecoder().decode(encoded);
        try {
            return decryptWith(primaryKey, bytes);
        } catch (GeneralSecurityException primaryFailure) {
            if (fallbackKey != null) {
                try {
                    return decryptWith(fallbackKey, bytes);
                } catch (GeneralSecurityException ignored) {
                    // Fall through to report the primary failure.
                }
            }
            throw new IllegalStateException("Stored secret could not be decrypted", primaryFailure);
        }
    }

    private static String decryptWith(SecretKeySpec key, byte[] bytes) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, bytes, 0, NONCE));
        return new String(cipher.doFinal(bytes, NONCE, bytes.length - NONCE), StandardCharsets.UTF_8);
    }

    private static SecretKeySpec derive(String secret) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(("indezy-at-rest-v1:" + secret).getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(digest, "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }
}
