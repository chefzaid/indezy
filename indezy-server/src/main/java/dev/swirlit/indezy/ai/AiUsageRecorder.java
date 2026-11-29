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

    /**
     * Counts the request into its row, added to in the database so that two requests counted at once both count; the row
     * is created by the month's first request (two at once: one fails on the unique key, and AiService counts it again).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void count(Request request) {
        if (usage.add(request.userId(), request.month(), request.feature(), request.ownKey(), request.inputTokens(), request.outputTokens(),
            request.costMicros()) > 0) {
            return;
        }
        AiUsage created = new AiUsage();
        created.setUserId(request.userId());
        created.setMonth(request.month());
        created.setFeature(request.feature());
        created.setOwnKey(request.ownKey());
        created.setRequests(1);
        created.setInputTokens(request.inputTokens());
        created.setOutputTokens(request.outputTokens());
        created.setCostMicros(request.costMicros());
        usage.saveAndFlush(created);
    }
}
