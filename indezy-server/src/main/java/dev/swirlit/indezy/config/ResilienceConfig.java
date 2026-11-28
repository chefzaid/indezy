package dev.swirlit.indezy.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;

/** Turns on {@code @Retryable} methods, such as the find-or-creates tried again on a race ({@link RetriedOnRace}). */
@Configuration
@EnableResilientMethods
public class ResilienceConfig {
}
