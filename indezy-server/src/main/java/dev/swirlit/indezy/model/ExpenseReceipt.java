package dev.swirlit.indezy.model;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * The receipt or invoice of an expense, a PDF or an image, with its type as read from its content. Uploaded before the
 * expense is saved (so that it can be read and the expense prefilled), it is the workspace's until an expense takes it;
 * one never taken goes after a day. Listing reads only its name, type and size (see {@code ExpenseReceiptRepository}).
 */
@Entity
@Table(name = "expense_receipts", indexes = {
    @Index(name = "idx_expense_receipts_freelance", columnList = "freelance_id"),
    @Index(name = "idx_expense_receipts_freelance_expense", columnList = "freelance_id, expense_id"),
    @Index(name = "idx_expense_receipts_created_at", columnList = "created_at")
}, uniqueConstraints = @UniqueConstraint(name = "uk_expense_receipts_expense", columnNames = "expense_id"))
@Getter
@Setter
public class ExpenseReceipt extends BaseEntity {

    public static final int MAX_BYTES = 10 * 1024 * 1024;
    public static final int NAME_MAX = 255;

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    /** The expense it supports; null until one is saved with it. */
    @Column(name = "expense_id")
    private Long expenseId;

    @Column(name = "file_name", nullable = false, length = NAME_MAX)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Basic(fetch = FetchType.LAZY)
    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "content", nullable = false, length = MAX_BYTES)
    private byte[] content;
}
