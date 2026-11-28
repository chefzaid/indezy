package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.model.AiUsage;
import dev.swirlit.indezy.repository.AiUsageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Counts an AI request in the account's usage of the month, in a transaction of its own: when two requests create the
 * month's row at once, the one that loses fails here alone (its caller counts it again into the row now there), never
 * the AI answer it follows.
 */
@Component
@RequiredArgsConstructor
public class AiUsageRecorder {

    private final AiUsageRepository usage;

    /** One request: whose, which month and feature, on which key, its tokens and its cost in millionths of a dollar. */
    public record Request(Long userId, String month, AiFeature feature, boolean ownKey, long inputTokens, long outputTokens, long costMicros) {
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void count(Request request) {
        AiUsage row = usage.findByUserIdAndMonthAndFeatureAndOwnKey(request.userId(), request.month(), request.feature(), request.ownKey())
            .orElseGet(() -> {
                AiUsage created = new AiUsage();
                created.setUserId(request.userId());
                created.setMonth(request.month());
                created.setFeature(request.feature());
                created.setOwnKey(request.ownKey());
                return created;
            });
        row.setRequests(row.getRequests() + 1);
        row.setInputTokens(row.getInputTokens() + request.inputTokens());
        row.setOutputTokens(row.getOutputTokens() + request.outputTokens());
        row.setCostMicros(row.getCostMicros() + request.costMicros());
        usage.saveAndFlush(row);
    }
}
