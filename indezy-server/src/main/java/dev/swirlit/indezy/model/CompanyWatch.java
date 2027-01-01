package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

/**
 * A company or ESN watched by a member in the Reputation Hub to receive alerts on new community reviews
 * or financial health changes.
 */
@Entity
@EntityListeners(AuditingEntityListener.class)
@Table(name = "company_watches",
    indexes = {
        @Index(name = "idx_company_watch_key", columnList = "company_key"),
        @Index(name = "idx_company_watch_user_created", columnList = "user_id, created_at")
    },
    uniqueConstraints = @UniqueConstraint(name = "uk_company_watch_user_key", columnNames = {"user_id", "company_key"}))
@Getter
@Setter
@NoArgsConstructor
public class CompanyWatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "company_key", nullable = false, length = 160)
    private String companyKey;

    @Column(name = "company_name", nullable = false, length = 255)
    private String companyName;

    @Column(length = 9)
    private String siren;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private NetworkReviewKind kind = NetworkReviewKind.CLIENT;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (kind == null) {
            kind = NetworkReviewKind.CLIENT;
        }
    }
}
