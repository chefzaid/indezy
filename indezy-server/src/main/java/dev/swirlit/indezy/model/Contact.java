package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.ContactLegalBasis;
import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;

@Entity
@Table(name = "contacts", indexes = {
    @Index(name = "idx_contacts_freelance", columnList = "freelance_id"),
    @Index(name = "idx_contacts_client", columnList = "client_id"),
    @Index(name = "idx_contacts_manager", columnList = "manager_id"),
    @Index(name = "idx_contacts_email", columnList = "email"),
    @Index(name = "idx_contacts_freelance_anonymized_updated", columnList = "freelance_id, anonymized_at, updated_at")
})
@Getter
@Setter
public class Contact extends BaseEntity {

    @NotBlank
    @Column(name = "first_name", nullable = false)
    private String firstName;

    @Column(name = "last_name")
    private String lastName;

    @Column(name = "job_title")
    private String jobTitle;

    @Email
    @Column(name = "email")
    private String email;

    @Column(name = "phone")
    private String phone;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    /** When the contact was anonymized after the retention period; null while it is not. */
    @Column(name = "anonymized_at")
    private LocalDateTime anonymizedAt;

    /** Why the freelancer keeps the contact's data; a null column reads as legitimate interest. */
    @Enumerated(EnumType.STRING)
    @Column(name = "legal_basis", length = 30)
    private ContactLegalBasis legalBasis = ContactLegalBasis.LEGITIMATE_INTEREST;

    /** The contact asked not to be prospected: never offered in an announcement again. Null reads as false. */
    @Column(name = "do_not_contact")
    private Boolean doNotContact;

    /** When an email sent to this contact bounced (from Resend webhook); cleared when email changes. */
    @Column(name = "email_bounced_at")
    private LocalDateTime emailBouncedAt;

    /** Short reason reported by the mail provider when the contact's email bounced. */
    @Column(name = "email_bounce_reason", length = 255)
    private String emailBounceReason;

    /** When an email sent to this contact triggered a spam complaint (from Resend webhook). */
    @Column(name = "email_complained_at")
    private LocalDateTime emailComplainedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "freelance_id", nullable = false)
    private Freelance freelance;

    /** Whom the contact reports to, at the same company or another; the link goes when the manager is deleted. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "manager_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private Contact manager;

    // Helper method
    public String getFullName() {
        if (lastName != null && !lastName.trim().isEmpty()) {
            return firstName + " " + lastName;
        }
        return firstName;
    }

    public ContactLegalBasis getLegalBasis() {
        return legalBasis == null ? ContactLegalBasis.LEGITIMATE_INTEREST : legalBasis;
    }
}
