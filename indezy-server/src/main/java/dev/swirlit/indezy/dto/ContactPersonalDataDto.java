package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.enums.ContactLegalBasis;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * What the workspace holds about one contact, handed to them on request (GDPR article 15): their details, why and
 * since when they are kept, the exchanges with them, the notes on whom they work with, and any scheduled emails,
 * AI drafts, forwarded inbox items, testimonials, or network invitation tied to them. Others' names are left out.
 */
public record ContactPersonalDataDto(String keptBy, LocalDate exportedOn, String firstName, String lastName, String jobTitle, String email,
                                     String phone, String company, String notes, ContactLegalBasis legalBasis, boolean doNotContact,
                                     LocalDateTime keptSince, LocalDateTime lastChanged, List<Exchange> exchanges, List<Link> worksWith,
                                     List<ScheduledEmail> scheduledEmails, List<Draft> autopilotDrafts,
                                     List<ForwardedEmail> inboxEmails, List<Recommendation> testimonials, boolean invitedToNetwork,
                                     List<BookedCall> bookings, List<SubcontractingRecord> subcontracting,
                                     List<PortalLinkRecord> missionPortalLinks, List<SequenceEnrollment> sequenceEnrollments,
                                     List<ForwardedExpenseRecord> forwardedExpenseDrafts, List<ValidatedReportRecord> validatedActivityReports,
                                     List<CompliancePackRecord> compliancePacks, List<CvShareRecord> cvShares,
                                     List<ReferralRecord> referrals, List<ValidatorAssignment> validatorAssignments) {

    public ContactPersonalDataDto {
        exchanges = exchanges == null ? List.of() : List.copyOf(exchanges);
        worksWith = worksWith == null ? List.of() : List.copyOf(worksWith);
        scheduledEmails = scheduledEmails == null ? List.of() : List.copyOf(scheduledEmails);
        autopilotDrafts = autopilotDrafts == null ? List.of() : List.copyOf(autopilotDrafts);
        inboxEmails = inboxEmails == null ? List.of() : List.copyOf(inboxEmails);
        testimonials = testimonials == null ? List.of() : List.copyOf(testimonials);
        bookings = bookings == null ? List.of() : List.copyOf(bookings);
        subcontracting = subcontracting == null ? List.of() : List.copyOf(subcontracting);
        missionPortalLinks = missionPortalLinks == null ? List.of() : List.copyOf(missionPortalLinks);
        sequenceEnrollments = sequenceEnrollments == null ? List.of() : List.copyOf(sequenceEnrollments);
        forwardedExpenseDrafts = forwardedExpenseDrafts == null ? List.of() : List.copyOf(forwardedExpenseDrafts);
        validatedActivityReports = validatedActivityReports == null ? List.of() : List.copyOf(validatedActivityReports);
        compliancePacks = compliancePacks == null ? List.of() : List.copyOf(compliancePacks);
        cvShares = cvShares == null ? List.of() : List.copyOf(cvShares);
        referrals = referrals == null ? List.of() : List.copyOf(referrals);
        validatorAssignments = validatorAssignments == null ? List.of() : List.copyOf(validatorAssignments);
    }

    /** Active project CRA validator assignment referencing this contact. */
    public record ValidatorAssignment(Long projectId, String role, boolean secondary) {
        @Override
        public String toString() {
            return "ValidatorAssignment[" + projectId + "," + secondary + "]";
        }
    }

    /** A mission co-optation / referral matching the contact's full name or email. */
    public record ReferralRecord(String referrer, String direction, String status, String note) {
        @Override
        public String toString() {
            return "ReferralRecord[" + direction + "," + status + "]";
        }
    }

    /** A compliance document pack addressed to a recipient matching the contact's email or full name. */
    public record CompliancePackRecord(String recipient, LocalDateTime createdAt, Instant expiresAt, Instant revokedAt) {
        @Override
        public String toString() {
            return "CompliancePackRecord[" + createdAt + "]";
        }
    }

    /** A shared CV link addressed to a recipient matching the contact's email or full name. */
    public record CvShareRecord(String recipient, LocalDateTime createdAt, Instant expiresAt, Instant revokedAt) {
        @Override
        public String toString() {
            return "CvShareRecord[" + createdAt + "]";
        }
    }

    /** A forwarded expense draft whose sender email matches the contact. */
    public record ForwardedExpenseRecord(String senderEmail, String subject, LocalDate spentOn) {
        @Override
        public String toString() {
            return "ForwardedExpenseRecord[" + spentOn + "]";
        }
    }

    /** An activity report validated by a person matching the contact's name. */
    public record ValidatedReportRecord(int year, int month, String validatorName, String decisionComment) {
        @Override
        public String toString() {
            return "ValidatedReportRecord[" + year + "-" + month + "]";
        }
    }

    /** A client mission portal link addressed to the contact's email. */
    public record PortalLinkRecord(String label, String recipientEmail, Instant expiresAt, Instant revokedAt) {
        @Override
        public String toString() {
            return "PortalLinkRecord[" + expiresAt + "]";
        }
    }

    /** A prospection sequence enrollment referencing the contact. */
    public record SequenceEnrollment(Long campaignId, String status, int currentStep, Instant nextSendAt) {
    }

    /** A subcontracting assignment referencing the contact. */
    public record SubcontractingRecord(String partnerName, String role, String notes) {
        @Override
        public String toString() {
            return "SubcontractingRecord[" + role + "]";
        }
    }

    /** A call booked by or linked to the contact. */
    public record BookedCall(Instant startsAt, Instant endsAt, String name, String email, String company, String phone,
                             String message, Instant cancelledAt) {
        @Override
        public String toString() {
            // Personal name/email/phone/message kept out of logs.
            return "BookedCall[" + startsAt + "]";
        }
    }

    /** One exchange with the contact. */
    public record Exchange(LocalDate on, InteractionChannel channel, InteractionDirection direction, Boolean answered, String summary) {
    }

    /** Someone the contact works with, by company only, and the note on how. */
    public record Link(String company, String note) {
    }

    /** A scheduled email waiting to go to the contact. */
    public record ScheduledEmail(Instant sendAt, String subject, String body) {
    }

    /** An AI follow-up or reply draft prepared for the contact. */
    public record Draft(LocalDateTime createdAt, String subject, String body) {
    }

    /** A forwarded email recorded against the contact. */
    public record ForwardedEmail(LocalDateTime createdAt, String sender, String subject) {
        @Override
        public String toString() {
            return "ForwardedEmail[" + createdAt + "]";
        }
    }

    /** A testimonial requested from or written by the contact. */
    public record Recommendation(String status, String recipientName, String recipientEmail, String authorName, String authorTitle, String text) {
        @Override
        public String toString() {
            return "Recommendation[" + status + "]";
        }
    }

    @Override
    public String toString() {
        // Personal data, kept out of logs.
        return "ContactPersonalData[" + exportedOn + "]";
    }
}
