package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.ExpenseCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A supplier receipt forwarded to the workspace's dedicated email-to-expense address awaiting review. */
@Entity
@Table(name = "forwarded_expense_drafts", indexes = {
    @Index(name = "idx_forwarded_expenses_freelance_status", columnList = "freelance_id, status"),
    @Index(name = "idx_forwarded_expenses_freelance_status_spent", columnList = "freelance_id, status, spent_on"),
    @Index(name = "idx_forwarded_expenses_freelance_spent", columnList = "freelance_id, spent_on"),
    @Index(name = "idx_forwarded_expenses_freelance_sender", columnList = "freelance_id, sender_email"),
    @Index(name = "idx_forwarded_expenses_email_id", columnList = "inbound_email_id", unique = true),
    @Index(name = "idx_forwarded_expenses_receipt", columnList = "receipt_id")
})
@Getter
@Setter
public class ForwardedExpenseDraft extends BaseEntity {

    public enum Status {
        PENDING_REVIEW,
        CONFIRMED,
        DISMISSED
    }

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "inbound_email_id", nullable = false, length = 80, unique = true)
    private String inboundEmailId;

    @Column(name = "sender_email", length = 255)
    private String senderEmail;

    @Column(name = "subject", length = 255)
    private String subject;

    @Column(name = "spent_on", nullable = false)
    private LocalDate spentOn;

    @Column(name = "label", length = 200)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 20)
    private ExpenseCategory category = ExpenseCategory.OTHER;

    @Column(name = "amount_ttc", precision = 12, scale = 2)
    private BigDecimal amountTtc;

    @Column(name = "vat_rate", precision = 4, scale = 1)
    private BigDecimal vatRate;

    @Column(name = "receipt_id")
    private Long receiptId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_REVIEW;
}
