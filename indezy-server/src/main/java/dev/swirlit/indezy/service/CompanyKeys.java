package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;

import java.util.List;

/**
 * Canonical cross-workspace company key and SIREN normalization shared across reviews, reputation hub,
 * watchlists, interview cheat sheets, and external benchmarks.
 */
final class CompanyKeys {

    /** Matches {@code network_reviews.company_key} column length. */
    static final int MAX_KEY_LENGTH = 140;
    private static final String SIREN_PREFIX = "siren:";
    private static final String NAME_PREFIX = "name:";

    private CompanyKeys() {
    }

    /** Resolves a 9-digit SIREN from raw SIREN or 14-digit SIRET (stripping spaces and hyphens). */
    static String resolveSiren(String siren, String siret) {
        return ClientService.resolveSiren(siren, siret);
    }

    /** Folded lowercase company name without accents or punctuation. */
    static String foldName(String companyName) {
        return NetworkReviewFilter.fold(companyName);
    }

    /** Canonical {@code name:<folded>} key capped to {@value #MAX_KEY_LENGTH} chars, or {@code null} when blank. */
    static String nameKey(String companyName) {
        String folded = foldName(companyName);
        if (folded.isBlank()) {
            return null;
        }
        return truncate(NAME_PREFIX + folded);
    }

    /** Canonical key for a company: {@code siren:<9digits>} when SIREN/SIRET is known, else {@code name:<folded>}. */
    static String key(String companyName, String siren, String siret) {
        String resolved = resolveSiren(siren, siret);
        if (resolved != null) {
            return SIREN_PREFIX + resolved;
        }
        String folded = foldName(companyName);
        return truncate(NAME_PREFIX + folded);
    }

    static String key(Client client) {
        return key(client.getCompanyName(), client.getSiren(), client.getSiret());
    }

    /** Canonicalizes a user-provided key or falls back to SIREN/name resolution. */
    static String canonicalize(String rawKey, String companyName, String siren) {
        if (rawKey != null && !rawKey.isBlank()) {
            String trimmed = rawKey.strip();
            if (trimmed.regionMatches(true, 0, SIREN_PREFIX, 0, SIREN_PREFIX.length())) {
                String resolved = resolveSiren(trimmed.substring(SIREN_PREFIX.length()), null);
                if (resolved != null) {
                    return SIREN_PREFIX + resolved;
                }
            } else if (trimmed.regionMatches(true, 0, NAME_PREFIX, 0, NAME_PREFIX.length())) {
                String nk = nameKey(trimmed.substring(NAME_PREFIX.length()));
                if (nk != null) {
                    return nk;
                }
            } else {
                String resolved = resolveSiren(trimmed, null);
                if (resolved != null) {
                    return SIREN_PREFIX + resolved;
                }
            }
        }
        return key(companyName, siren, null);
    }

    /** Primary key plus legacy {@code name:<folded>} fallback when a SIREN is present. */
    static List<String> lookupKeys(Client client) {
        return lookupKeys(client.getCompanyName(), client.getSiren(), client.getSiret());
    }

    static List<String> lookupKeys(String companyName, String siren, String siret) {
        String primary = key(companyName, siren, siret);
        if (primary.startsWith(SIREN_PREFIX)) {
            String fallback = nameKey(companyName);
            if (fallback != null && !fallback.equals(primary)) {
                return List.of(primary, fallback);
            }
        }
        return List.of(primary);
    }

    private static String truncate(String value) {
        return value.length() <= MAX_KEY_LENGTH ? value : value.substring(0, MAX_KEY_LENGTH);
    }
}
