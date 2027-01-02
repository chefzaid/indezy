package dev.swirlit.indezy.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The AI settings of an account. */
public final class AiDtos {

    private AiDtos() {
    }

    /**
     * Whether AI can be used, through whose key, the model chosen with the member's key (null when each task uses its own),
     * the model of each task, and with Indezy's key what the account spent this month and may spend, in US dollars;
     * {@code reason} says why not when it cannot ({@code NO_KEY}, {@code ACCOUNT_LIMIT}, {@code MONTHLY_LIMIT}).
     */
    public record Status(boolean available, String reason, boolean ownKey, String model, Map<AiFeature, String> models, double spentUsd,
                         double limitUsd, Map<AiFeature, String> chosen, Long userVersion) {

        public Status {
            models = Map.copyOf(models);
            chosen = chosen == null ? Map.of() : Map.copyOf(chosen);
        }
    }

    /** The models a member with their own key chooses for some tasks; the others keep the key's model or their own. */
    public record TaskModels(@Size(max = 30) Map<@NotNull AiFeature,
        @NotNull @Pattern(regexp = "claude-(opus|sonnet|haiku)-5-5", message = "Opus, Sonnet or Haiku 5.5") String> models,
                             Long version) {

        public TaskModels(Map<AiFeature, String> models) {
            this(models, null);
        }

        public TaskModels {
            models = models == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(models));
        }

        @Override
        public Map<AiFeature, String> models() {
            return Collections.unmodifiableMap(models);
        }
    }

    /** A member's own Anthropic key and, optionally, the one model every task should use; without one each uses its own. */
    public record OwnKey(
        @NotBlank @Size(max = 300) @Pattern(regexp = "sk-ant-[A-Za-z0-9_-]+", message = "An Anthropic key starts with sk-ant-") String apiKey,
        @Pattern(regexp = "claude-(opus|sonnet|haiku)-5-5", message = "Opus, Sonnet or Haiku 5.5") String model,
        Long version) {

        public OwnKey(String apiKey, String model) {
            this(apiKey, model, null);
        }

        // The key stays out of logs.
        @Override
        public String toString() {
            return "OwnKey[model=" + model + "]";
        }
    }
}
