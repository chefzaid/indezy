package dev.swirlit.indezy.config;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.resilience.annotation.Retryable;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A find-or-create on a unique key, tried once more when another request created the same row at the same moment: the
 * second insert breaks the unique key, its transaction is undone whole, and the second try (in a transaction of its own,
 * the retry running outside {@code @Transactional}) finds the row the other request created. Only on a method called
 * from outside a transaction: inside one, the caller's transaction is already marked to roll back.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Retryable(includes = DataIntegrityViolationException.class, maxRetries = 1, delay = 0)
public @interface RetriedOnRace {
}
