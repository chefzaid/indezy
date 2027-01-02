package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.InvoiceKind;
import dev.swirlit.indezy.model.enums.InvoiceStatus;
import dev.swirlit.indezy.model.enums.VatTreatment;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * An invoice of a workspace to one of its clients. The workspace, client, mission and activity report are held by id,
 * not by relation: an issued invoice must be kept ten years, whatever happens to the mission or the client, and it states
 * the seller and buyer as they were when it was issued.
 */
@Entity
@Table(name = "invoices",
    indexes = {
        @Index(name = "idx_invoices_freelance", columnList = "freelance_id"),
        @Index(name = "idx_invoices_freelance_created", columnList = "freelance_id, created_at"),
        @Index(name = "idx_invoices_freelance_status_due", columnList = "freelance_id, status, due_date"),
        @Index(name = "idx_invoices_freelance_status_client", columnList = "freelance_id, status, client_id"),
        @Index(name = "idx_invoices_client", columnList = "client_id"),
        @Index(name = "idx_invoices_project", columnList = "project_id"),
        @Index(name = "idx_invoices_activity_report", columnList = "activity_report_id"),
        @Index(name = "idx_invoices_activity_report_status", columnList = "activity_report_id, status"),
        @Index(name = "idx_invoices_credited_invoice", columnList = "credited_invoice_id"),
        @Index(name = "idx_invoices_credited_invoice_number", columnList = "credited_invoice_id, number"),
        @Index(name = "idx_invoices_quote", columnList = "quote_id"),
        @Index(name = "idx_invoices_freelance_quote", columnList = "freelance_id, quote_id"),
        @Index(name = "idx_invoices_seller_logo", columnList = "seller_logo_id"),
        @Index(name = "idx_invoices_seller_letterhead", columnList = "seller_letterhead_id"),
        @Index(name = "idx_invoices_seller_font", columnList = "seller_font_file_id")
    },
    uniqueConstraints = @UniqueConstraint(name = "uk_invoices_number", columnNames = {"freelance_id", "number"}))
@Getter
@Setter
public class Invoice extends BaseEntity {

    @Column(name = "freelance_id", nullable = false)
    private Long freelanceId;

    @Column(name = "client_id", nullable = false)
    private Long clientId;

    @Column(name = "project_id")
    private Long projectId;

    /** The mission's role, kept for the list once the mission is gone. */
    @Column(name = "project_role", length = 255)
    private String projectRole;

    @Column(name = "activity_report_id")
    private Long activityReportId;

    /** An invoice, or a credit note; a null column, as invoices had before credit notes, reads as an invoice. */
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", length = 20)
    private InvoiceKind kind = InvoiceKind.INVOICE;

    /** The invoice a credit note credits, and its number and issue date, as the credit note states them. */
    @Column(name = "credited_invoice_id")
    private Long creditedInvoiceId;

    @Column(name = "credited_number", length = 30)
    private String creditedNumber;

    @Column(name = "credited_issue_date")
    private LocalDate creditedIssueDate;

    /** The accepted quote the invoice bills, and its number, as the invoice states it. */
    @Column(name = "quote_id")
    private Long quoteId;

    @Column(name = "quote_number", length = 30)
    private String quoteNumber;

    /** Active purchase order number frozen at issue for Factur-X BT-13 (BuyerOrderReferencedDocument). */
    @Column(name = "purchase_order_number", length = 60)
    private String purchaseOrderNumber;

    /** Given when issued: prefix, year and a number that follows the last one with no gap ("F2026-0007"). */
    @Column(name = "number", length = 30)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private InvoiceStatus status = InvoiceStatus.DRAFT;

    @Column(name = "issue_date")
    private LocalDate issueDate;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "period_start")
    private LocalDate periodStart;

    @Column(name = "period_end")
    private LocalDate periodEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false, length = 2)
    private DocumentLanguage language = DocumentLanguage.FR;

    @Column(name = "notes", length = 2000)
    private String notes;

    @Column(name = "paid_on")
    private LocalDate paidOn;

    /** Cumulative amount paid so far (in invoice currency) for partial-payment tracking; null until a payment is recorded. */
    @Column(name = "paid_amount", precision = 12, scale = 2)
    private BigDecimal paidAmount;

    /** The day the client was last reminded of it from Indezy, while overdue; null when never. */
    @Column(name = "reminded_on")
    private LocalDate remindedOn;

    /** The currency of the lines and totals; a null column, as on invoices older than the field, reads as the euro. */
    @Enumerated(EnumType.STRING)
    @Column(name = "currency", length = 3)
    private InvoiceCurrency currency;

    /** Euros for one unit of {@link #currency}, as typed for the issue date; null in euros. */
    @Column(name = "exchange_rate", precision = 14, scale = 6)
    private BigDecimal exchangeRate;

    /** Explicit VAT treatment (standard FR, franchise, intra-EU reverse charge, non-EU export); null infers from seller vatExempt. */
    @Enumerated(EnumType.STRING)
    @Column(name = "vat_treatment", length = 30)
    private VatTreatment vatTreatment;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "invoice_lines", joinColumns = @JoinColumn(name = "invoice_id"),
        indexes = @jakarta.persistence.Index(name = "idx_invoice_lines_invoice", columnList = "invoice_id"))
    @OrderColumn(name = "position")
    @org.hibernate.annotations.BatchSize(size = 50)
    private List<InvoiceLine> lines = new ArrayList<>();

    @Embedded
    private InvoiceSeller seller;

    @Embedded
    private InvoiceBuyer buyer;

    public List<InvoiceLine> getLines() {
        return lines != null ? new ArrayList<>(lines) : new ArrayList<>();
    }

    public void setLines(final List<InvoiceLine> lines) {
        this.lines = lines != null ? new ArrayList<>(lines) : new ArrayList<>();
    }

    public InvoiceCurrency getCurrency() {
        return currency == null ? InvoiceCurrency.EUR : currency;
    }

    public boolean isCreditNote() {
        return kind == InvoiceKind.CREDIT_NOTE;
    }

    public boolean isDeposit() {
        return kind == InvoiceKind.DEPOSIT;
    }
}
