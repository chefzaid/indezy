package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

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
    private CompliancePackRepository compliancePacks;
    private CvShareRepository cvShares;
    private ProjectReferralRepository referrals;
    private ProjectRepository projects;
    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setProjectRepository(ProjectRepository projectRepo) {
        this.projects = projectRepo;
    }

    @Autowired(required = false)
    void setProjectReferralRepository(ProjectReferralRepository referralRepo) {
        this.referrals = referralRepo;
    }

    @Autowired(required = false)
    void setRecipientRepositories(CompliancePackRepository packRepo, CvShareRepository shareRepo) {
        this.compliancePacks = packRepo;
        this.cvShares = shareRepo;
    }

    @Autowired(required = false)
    void setTransactions(Transactions tx) {
        this.transactions = tx == null ? Transactions.inline() : tx;
    }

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
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int anonymizeDormant(LocalDateTime now) {
        int anonymized = 0;
        List<Object[]> workspaces = transactions.read(freelances::findContactRetentionWorkspaces);
        for (Object[] workspace : workspaces) {
            Long freelanceId = (Long) workspace[0];
            Long userId = (Long) workspace[1];
            LocalDateTime before = now.minusYears((Integer) workspace[2]);
            int count = transactions.write(() -> anonymizeWorkspace(freelanceId, userId, before, now));
            if (count > 0) {
                accountEvents.record(userId, AccountEventType.CONTACTS_ANONYMIZED, String.valueOf(count));
                anonymized += count;
            }
        }
        if (anonymized > 0) {
            log.info("Anonymized {} dormant contacts", anonymized);
        }
        return anonymized;
    }

    private int anonymizeWorkspace(Long freelanceId, Long userId, LocalDateTime before, LocalDateTime now) {
        LocalDate beforeDay = before.atZone(ZoneId.systemDefault())
            .withZoneSameInstant(dev.swirlit.indezy.scraping.FrenchDates.PARIS).toLocalDate();
        List<Long> dormant = contacts.findDormant(freelanceId, before, beforeDay);
        if (dormant.isEmpty()) {
            return 0;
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
            invitations.deleteByContactIdIn(dormant);
        }
        if (bookings != null) {
            bookings.anonymizeContacts(dormant, PLACEHOLDER);
        }
        if (subcontractors != null) {
            subcontractors.anonymizeContacts(dormant, PLACEHOLDER);
        }
        if (projects != null) {
            projects.clearActivityValidator(dormant);
            projects.clearSecondaryActivityValidator(dormant);
        }
        boolean needsEmails = missionPortalLinks != null || bookings != null || testimonials != null ||
            forwardedExpenseDrafts != null || inboxEmails != null || invitations != null ||
            compliancePacks != null || cvShares != null || referrals != null;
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
            if (invitations != null && userId != null) {
                List<String> hashes = emails.stream().map(NetworkInvitationService::hash).distinct().toList();
                invitations.deleteByInviterIdAndEmailHashIn(userId, hashes);
            }
        }
        boolean needsNames = activityReports != null || subcontractors != null || testimonials != null ||
            bookings != null || compliancePacks != null || cvShares != null || referrals != null;
        List<String> names = needsNames ? contacts.findAllById(dormant).stream()
            .map(ContactPrivacyService::fullNameOf)
            .filter(name -> name != null && !name.isBlank())
            .map(name -> name.toLowerCase(Locale.ROOT))
            .distinct()
            .toList() : List.of();
        if (!names.isEmpty()) {
            if (activityReports != null) {
                activityReports.anonymizeValidatorNames(freelanceId, names, PLACEHOLDER);
            }
            if (subcontractors != null) {
                subcontractors.anonymizeByPartnerNames(freelanceId, names, PLACEHOLDER);
            }
            if (testimonials != null) {
                testimonials.anonymizeByNames(freelanceId, names, PLACEHOLDER);
            }
            if (bookings != null) {
                bookings.anonymizeByNames(freelanceId, names, PLACEHOLDER);
            }
        }
        if (compliancePacks != null || cvShares != null || referrals != null) {
            List<String> recipientTokens = Stream.concat(emails.stream(), names.stream()).distinct().toList();
            if (!recipientTokens.isEmpty()) {
                if (compliancePacks != null) {
                    compliancePacks.anonymizeRecipients(freelanceId, recipientTokens, PLACEHOLDER);
                }
                if (cvShares != null) {
                    cvShares.anonymizeRecipients(freelanceId, recipientTokens, PLACEHOLDER);
                }
                if (referrals != null) {
                    referrals.anonymizeReferrers(freelanceId, recipientTokens, PLACEHOLDER);
                }
            }
        }
        if (campaignRecipients != null) {
            campaignRecipients.deleteByContactIdIn(dormant);
        }
        contacts.anonymize(dormant, PLACEHOLDER, now);
        return dormant.size();
    }
}
