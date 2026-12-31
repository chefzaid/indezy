package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * Anonymizes the contacts dormant beyond their account's retention period (see docs/features.md#contact-privacy), for
 * the accounts that set one: no exchange, no change and no opportunity of their company changed for that many years.
 * Their name, email, phone, notes, exchange summaries, link notes, drafts, scheduled emails, forwarded inbox metadata,
 * testimonials and invitations are cleared; the contact stays, named {@value #PLACEHOLDER}, so the counts and the org
 * chart keep their shape.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ContactRetentionService {

    /** The name an anonymized contact keeps; the app shows it translated. */
    public static final String PLACEHOLDER = "Anonymized";

    private final FreelanceRepository freelances;
    private final ContactRepository contacts;
    private final AccountEventService accountEvents;
    private AutopilotDraftRepository autopilotDrafts;
    private ScheduledContactEmailRepository scheduledEmails;
    private InboxEmailRepository inboxEmails;
    private TestimonialRepository testimonials;
    private NetworkInvitationRepository invitations;
    private BookingRepository bookings;
    private ProjectSubcontractorRepository subcontractors;
    private MissionPortalLinkRepository missionPortalLinks;
    private dev.swirlit.indezy.repository.CampaignRecipientRepository campaignRecipients;
    private ForwardedExpenseDraftRepository forwardedExpenseDrafts;
    private ActivityReportRepository activityReports;

    @Autowired(required = false)
    void setForwardedExpenseDraftRepository(ForwardedExpenseDraftRepository repo) {
        this.forwardedExpenseDrafts = repo;
    }

    @Autowired(required = false)
    void setActivityReportRepository(ActivityReportRepository repo) {
        this.activityReports = repo;
    }

    @Autowired(required = false)
    void setCampaignRecipientRepository(dev.swirlit.indezy.repository.CampaignRecipientRepository repo) {
        this.campaignRecipients = repo;
    }

    @Autowired(required = false)
    void setMissionPortalLinkRepository(MissionPortalLinkRepository portalLinkRepo) {
        this.missionPortalLinks = portalLinkRepo;
    }

    @Autowired(required = false)
    void setCleanupRepositories(AutopilotDraftRepository draftRepo, ScheduledContactEmailRepository scheduledRepo,
                                InboxEmailRepository inboxRepo, TestimonialRepository testimonialRepo,
                                NetworkInvitationRepository invitationRepo) {
        this.autopilotDrafts = draftRepo;
        this.scheduledEmails = scheduledRepo;
        this.inboxEmails = inboxRepo;
        this.testimonials = testimonialRepo;
        this.invitations = invitationRepo;
    }

    @Autowired(required = false)
    void setBookingRepository(BookingRepository bookingRepo) {
        this.bookings = bookingRepo;
    }

    @Autowired(required = false)
    void setProjectSubcontractorRepository(ProjectSubcontractorRepository subcontractorRepo) {
        this.subcontractors = subcontractorRepo;
    }

    /** Anonymizes every opted-in workspace's dormant contacts as of {@code now}; how many it anonymized. */
    @Transactional
    public int anonymizeDormant(LocalDateTime now) {
        int anonymized = 0;
        for (Object[] workspace : freelances.findContactRetentionWorkspaces()) {
            Long freelanceId = (Long) workspace[0];
            LocalDateTime before = now.minusYears((Integer) workspace[2]);
            List<Long> dormant = contacts.findDormant(freelanceId, before, before.toLocalDate());
            if (dormant.isEmpty()) {
                continue;
            }
            contacts.clearExchangeSummaries(dormant);
            contacts.clearLinkNotes(dormant);
            if (autopilotDrafts != null) {
                autopilotDrafts.deleteByContactIdIn(dormant);
            }
            if (scheduledEmails != null) {
                scheduledEmails.deleteByContactIdIn(dormant);
            }
            if (inboxEmails != null) {
                inboxEmails.anonymizeContacts(dormant);
            }
            if (testimonials != null) {
                testimonials.anonymizeContacts(dormant, PLACEHOLDER);
            }
            if (invitations != null) {
                invitations.clearContact(dormant);
            }
            if (bookings != null) {
                bookings.anonymizeContacts(dormant, PLACEHOLDER);
            }
            if (subcontractors != null) {
                subcontractors.anonymizeContacts(dormant, PLACEHOLDER);
            }
            boolean needsEmails = missionPortalLinks != null || bookings != null || testimonials != null ||
                forwardedExpenseDrafts != null || inboxEmails != null;
            List<String> emails = needsEmails ? contacts.findNonBlankEmailsByIdIn(dormant).stream()
                .filter(email -> email != null && !email.isBlank())
                .map(email -> email.strip().toLowerCase(Locale.ROOT))
                .distinct()
                .toList() : List.of();
            if (!emails.isEmpty()) {
                if (missionPortalLinks != null) {
                    missionPortalLinks.clearRecipientEmails(freelanceId, emails);
                }
                if (bookings != null) {
                    bookings.anonymizeByEmails(freelanceId, emails, PLACEHOLDER);
                }
                if (testimonials != null) {
                    testimonials.anonymizeByEmails(freelanceId, emails, PLACEHOLDER);
                }
                if (forwardedExpenseDrafts != null) {
                    forwardedExpenseDrafts.clearSenderByEmails(freelanceId, emails);
                }
                if (inboxEmails != null) {
                    inboxEmails.anonymizeBySenders(freelanceId, emails);
                }
            }
            if (activityReports != null) {
                List<String> names = contacts.findAllById(dormant).stream()
                    .map(ContactPrivacyService::fullNameOf)
                    .filter(name -> name != null && !name.isBlank())
                    .map(name -> name.toLowerCase(Locale.ROOT))
                    .distinct()
                    .toList();
                if (!names.isEmpty()) {
                    activityReports.anonymizeValidatorNames(freelanceId, names, PLACEHOLDER);
                }
            }
            if (campaignRecipients != null) {
                campaignRecipients.deleteByContactIdIn(dormant);
            }
            contacts.anonymize(dormant, PLACEHOLDER, now);
            accountEvents.record((Long) workspace[1], AccountEventType.CONTACTS_ANONYMIZED, String.valueOf(dormant.size()));
            anonymized += dormant.size();
        }
        if (anonymized > 0) {
            log.info("Anonymized {} dormant contacts", anonymized);
        }
        return anonymized;
    }
}
