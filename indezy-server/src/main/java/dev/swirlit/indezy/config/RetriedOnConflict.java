package dev.swirlit.indezy.config;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.resilience.annotation.Retryable;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A change made of the fields a request names alone, tried again (in a transaction of its own each time) when another
 * request changed the same rows at the same moment: their version refused the save, or they were created at once (see
 * {@link RetriedOnRace}). Tried again on what the other request left, the change keeps both. Only on a method called from
 * outside a transaction, and only where doing it again on newer rows is what the request asked for.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Retryable(includes = {DataIntegrityViolationException.class, OptimisticLockingFailureException.class}, maxRetries = 4, delay = 10, jitter = 10)
public @interface RetriedOnConflict {
}
