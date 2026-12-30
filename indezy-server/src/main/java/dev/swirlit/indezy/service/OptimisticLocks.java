package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.BaseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

/**
 * Guards updates against stale client versions before writing, turning concurrent edits into HTTP 409 Conflict
 * through {@code GlobalExceptionHandler}.
 */
public final class OptimisticLocks {

    private OptimisticLocks() {
    }

    /** Throws {@link ObjectOptimisticLockingFailureException} when {@code expected} is provided and differs from {@code entity.getVersion()}. */
    public static void check(BaseEntity entity, Long expected) {
        check(entity.getClass(), entity.getId(), expected, entity.getVersion());
    }

    /** Throws {@link ObjectOptimisticLockingFailureException} when {@code expected} is provided and differs from {@code actual}. */
    public static void check(Class<?> entityType, Long id, Long expected, Long actual) {
        if (expected != null && !expected.equals(actual)) {
            throw new ObjectOptimisticLockingFailureException(entityType, id);
        }
    }
}
