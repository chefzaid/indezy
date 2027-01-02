package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.AdminDtos;
import dev.swirlit.indezy.config.RetriedOnRace;
import dev.swirlit.indezy.model.FeatureFlagState;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.repository.FeatureFlagStateRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Which features are on. The states are read again at most every {@code REFRESH} seconds, so every replica follows a
 * change within that time; the one that made it follows at once.
 */
@Service
public class FeatureFlagService {

    static final Duration REFRESH = Duration.ofSeconds(30);

    private final FeatureFlagStateRepository states;
    private final Clock clock;
    private volatile Map<FeatureFlag, Boolean> snapshot = Map.of();
    private volatile Instant readAt = Instant.MIN;

    public FeatureFlagService(FeatureFlagStateRepository states) {
        this(states, Clock.systemUTC());
    }

    @Autowired
    FeatureFlagService(FeatureFlagStateRepository states, Clock clock) {
        this.states = states;
        this.clock = clock;
    }

    public boolean isEnabled(FeatureFlag flag) {
        return all().get(flag);
    }

    /** Every feature and whether it is on. */
    public Map<FeatureFlag, Boolean> all() {
        if (Duration.between(readAt, clock.instant()).compareTo(REFRESH) >= 0) {
            read(false);
        }
        return Map.copyOf(snapshot);
    }

    /** Every feature with its persisted optimistic-lock version (null for defaults not yet persisted). */
    @Transactional(readOnly = true)
    public List<AdminDtos.FeatureState> states() {
        Map<FeatureFlag, FeatureFlagState> persisted = new EnumMap<>(FeatureFlag.class);
        for (FeatureFlagState row : states.findAll()) {
            persisted.put(row.getFlag(), row);
        }
        return Arrays.stream(FeatureFlag.values())
            .map(flag -> {
                FeatureFlagState row = persisted.get(flag);
                return row != null ?
                    new AdminDtos.FeatureState(flag, row.isEnabled(), row.getVersion()) :
                    new AdminDtos.FeatureState(flag, flag.enabledByDefault(), null);
            })
            .toList();
    }

    @RetriedOnRace
    @Transactional
    public Map<FeatureFlag, Boolean> set(FeatureFlag flag, boolean enabled) {
        return set(flag, enabled, null);
    }

    /** Updates a feature flag, enforcing an optional optimistic-lock version when the flag row already exists. */
    @RetriedOnRace
    @Transactional
    public Map<FeatureFlag, Boolean> set(FeatureFlag flag, boolean enabled, Long version) {
        FeatureFlagState state = states.findByFlag(flag).orElseGet(() -> {
            FeatureFlagState created = new FeatureFlagState();
            created.setFlag(flag);
            return created;
        });
        if (state.getId() != null) {
            OptimisticLocks.check(FeatureFlagState.class, state.getId(), version, state.getVersion());
        }
        state.setEnabled(enabled);
        states.saveAndFlush(state);
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            Map<FeatureFlag, Boolean> updated = loadStates();
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        read(true);
                    }
                });
            return updated;
        }
        read(true);
        return Map.copyOf(snapshot);
    }

    private synchronized void read(boolean force) {
        if (!force && Duration.between(readAt, clock.instant()).compareTo(REFRESH) < 0) {
            return;
        }
        snapshot = loadStates();
        readAt = clock.instant();
    }

    private Map<FeatureFlag, Boolean> loadStates() {
        Map<FeatureFlag, Boolean> read = new EnumMap<>(FeatureFlag.class);
        for (FeatureFlag flag : FeatureFlag.values()) {
            read.put(flag, flag.enabledByDefault());
        }
        states.findAll().forEach(state -> read.put(state.getFlag(), state.isEnabled()));
        return Map.copyOf(read);
    }
}
