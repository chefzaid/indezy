package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.FeatureFlag;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** What the admin console reads and changes. */
public final class AdminDtos {

    private AdminDtos() {
    }

    /** Accounts, those disabled, sign-ups of the last 30 days, and workspaces using each feature. */
    public record Overview(long accounts, long disabledAccounts, long signupsLast30Days, Map<String, Long> featureWorkspaces) {

        public Overview {
            featureWorkspaces = Map.copyOf(featureWorkspaces);
        }
    }

    public record Account(Long id, String email, String firstName, String lastName, LocalDateTime createdAt,
                          LocalDateTime disabledAt, boolean deleted, boolean admin,
                          boolean emailVerified, boolean twoFactorEnabled, LocalDateTime lastLoginAt, Long version) {

        // Spring MVC logs bodies through toString at DEBUG: the id only (see docs/security.md).
        @Override
        public String toString() {
            return "Account[id=" + id + "]";
        }
    }

    public record AccountPage(List<Account> accounts, long total, int page, int size) {

        public AccountPage {
            accounts = List.copyOf(accounts);
        }
    }

    public record FeatureState(FeatureFlag flag, boolean enabled, Long version) {
        public FeatureState(FeatureFlag flag, boolean enabled) {
            this(flag, enabled, null);
        }
    }

    public record FeatureUpdate(boolean enabled, Long version) {
        public FeatureUpdate(boolean enabled) {
            this(enabled, null);
        }
    }

    /** What the signed-in account may open: the admin console, and which features are on. */
    public record Capabilities(boolean admin, Map<FeatureFlag, Boolean> features) {

        public Capabilities {
            features = Map.copyOf(features);
        }
    }

    /** AI usage and cost for one calendar month (YYYY-MM), in millionths of a dollar. */
    public record AiSpendSummary(String month, long totalRequests, long totalCostMicros, long indezyKeyCostMicros,
                                 long ownKeyCostMicros, List<AiFeatureSpend> byFeature, List<AiAccountSpend> topAccounts) {

        public AiSpendSummary {
            byFeature = List.copyOf(byFeature);
            topAccounts = List.copyOf(topAccounts);
        }
    }

    public record AiFeatureSpend(String feature, long requests, long inputTokens, long outputTokens, long costMicros) {
    }

    public record AiAccountSpend(Long accountId, String email, long requests, long costMicros, boolean ownKey) {

        @Override
        public String toString() {
            return "AiAccountSpend[accountId=" + accountId + ", costMicros=" + costMicros + "]";
        }
    }
}
