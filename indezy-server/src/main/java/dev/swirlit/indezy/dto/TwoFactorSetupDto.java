package dev.swirlit.indezy.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.util.List;

/**
 * Data returned when starting two-factor setup: the shared secret, its provisioning URI, and one-time recovery codes.
 * Spring MVC logs response bodies at DEBUG through {@code toString}, so it prints none of them.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TwoFactorSetupDto {
    @ToString.Exclude
    private String secret;
    @ToString.Exclude
    private String otpauthUri;
    @ToString.Exclude
    private List<String> recoveryCodes;

    public TwoFactorSetupDto(String secret, String otpauthUri) {
        this(secret, otpauthUri, List.of());
    }
}
