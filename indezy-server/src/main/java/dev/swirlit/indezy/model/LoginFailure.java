package dev.swirlit.indezy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * The failed sign-ins of one email address within a lockout window, kept in the database so that every replica of the
 * API counts the same and a restart forgets nothing. The address is kept only as the SHA-256 of its normalized form;
 * a row whose window ended is dropped every night.
 */
@Entity
@Table(name = "login_failures", indexes = {
    @Index(name = "idx_login_failures_window_ends", columnList = "window_ends_at"),
    @Index(name = "idx_login_failures_key_window", columnList = "account_key, window_ends_at")
})
@Getter
@Setter
public class LoginFailure extends BaseEntity {

    @Column(name = "account_key", nullable = false, unique = true, length = 64)
    private String accountKey;

    @Column(name = "failures", nullable = false)
    private int failures;

    @Column(name = "window_ends_at", nullable = false)
    private Instant windowEndsAt;
}
