package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ContactPersonalDataDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Booking;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.ProjectSubcontractor;
import dev.swirlit.indezy.model.Testimonial;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CompliancePackRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.ForwardedExpenseDraftRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.MissionPortalLinkRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.ProjectReferralRepository;
import dev.swirlit.indezy.repository.ProjectSubcontractorRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A contact's requests about their own data (see docs/features.md#contact-privacy): what the workspace holds about them,
 * and its erasure. Each is recorded in the account's activity by the contact's id only, so the freelancer can show the
 * request was handled without keeping who made it.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ContactPrivacyService {

    private final ContactRepository contacts;
    private final ContactInteractionRepository interactions;
    private final ContactRelationRepository relations;
    private final ContactService contactService;
    private final AccountEventService accountEvents;
    private final Clock clock;
    private ScheduledContactEmailRepository scheduledEmails;
    private AutopilotDraftRepository autopilotDrafts;
    private InboxEmailRepository inboxEmails;
    private TestimonialRepository testimonials;
    private NetworkInvitationRepository invitations;
    private BookingRepository bookings;
    private ProjectSubcontractorRepository subcontractors;
    private MissionPortalLinkRepository missionPortalLinks;
    private CampaignRecipientRepository campaignRecipients;
    private ForwardedExpenseDraftRepository forwardedExpenseDrafts;
    private ActivityReportRepository activityReports;
    private CompliancePackRepository compliancePacks;
    private CvShareRepository cvShares;
    private ProjectReferralRepository referrals;
    private dev.swirlit.indezy.repository.ProjectRepository projects;
    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setProjectRepository(dev.swirlit.indezy.repository.ProjectRepository projectRepo) {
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
    void setForwardedExpenseDraftRepository(ForwardedExpenseDraftRepository repo) {
        this.forwardedExpenseDrafts = repo;
    }

    @Autowired(required = false)
    void setActivityReportRepository(ActivityReportRepository repo) {
        this.activityReports = repo;
    }

    @Autowired(required = false)
    void setTransactions(Transactions tx) {
        this.transactions = tx == null ? Transactions.inline() : tx;
    }

    @Autowired(required = false)
    void setSupplementaryRepositories(ScheduledContactEmailRepository scheduledRepo, AutopilotDraftRepository draftRepo,
                                      InboxEmailRepository inboxRepo, TestimonialRepository testimonialRepo,
                                      NetworkInvitationRepository invitationRepo) {
        this.scheduledEmails = scheduledRepo;
        this.autopilotDrafts = draftRepo;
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

    @Autowired(required = false)
    void setMissionPortalLinkRepository(MissionPortalLinkRepository portalLinkRepo) {
        this.missionPortalLinks = portalLinkRepo;
    }

    @Autowired(required = false)
    void setCampaignRecipientRepository(CampaignRecipientRepository campaignRecipientRepo) {
        this.campaignRecipients = campaignRecipientRepo;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ContactPersonalDataDto personalData(Long contactId, Long userId) {
        ContactPersonalDataDto dto = transactions.read(() -> loadPersonalData(contactId, userId));
        accountEvents.record(userId, AccountEventType.CONTACT_DATA_EXPORTED, "contact " + contactId);
        return dto;
    }

    private ContactPersonalDataDto loadPersonalData(Long contactId, Long userId) {
        Contact contact = contacts.findById(contactId)
            .orElseThrow(() -> new ResourceNotFoundException("Contact not found: " + contactId));
        Long freelanceId = contact.getFreelance() == null ? null : contact.getFreelance().getId();
        String normalizedEmail = contact.getEmail() == null || contact.getEmail().isBlank() ? null : contact.getEmail().strip();
        String fullName = fullNameOf(contact);
        List<ContactPersonalDataDto.Exchange> exchanges = interactions.findByContactIdOrderByOccurredOnDescIdDesc(contactId).stream()
            .map(exchange -> new ContactPersonalDataDto.Exchange(exchange.getOccurredOn(), exchange.getChannel(), exchange.getDirection(),
                exchange.getReplied(), exchange.getSummary()))
            .toList();
        List<ContactPersonalDataDto.Link> links = relations.findInvolving(List.of(contactId)).stream()
            .map(relation -> {
                Contact other = relation.other(contactId);
                return new ContactPersonalDataDto.Link(other.getClient() == null ? null : other.getClient().getCompanyName(), relation.getNote());
            })
            .toList();
        List<ContactPersonalDataDto.ScheduledEmail> waiting = scheduledEmails == null ? List.of() :
            scheduledEmails.findByContactIdOrderBySendAtAsc(contactId).stream()
                .map(email -> new ContactPersonalDataDto.ScheduledEmail(email.getSendAt(), email.getSubject(), email.getBody()))
                .toList();
        List<ContactPersonalDataDto.Draft> drafts = autopilotDrafts == null ? List.of() :
            autopilotDrafts.findByContactIdOrderByCreatedAtDesc(contactId).stream()
                .map(draft -> new ContactPersonalDataDto.Draft(draft.getCreatedAt(), draft.getSubject(), draft.getBody()))
                .toList();
        List<ContactPersonalDataDto.ForwardedEmail> forwarded = loadForwardedEmails(contactId, freelanceId, normalizedEmail);
        List<ContactPersonalDataDto.Recommendation> recommendations = loadRecommendations(contactId, freelanceId, normalizedEmail, fullName);
        boolean invited = invitations != null && (invitations.existsByContactId(contactId) ||
            (userId != null && normalizedEmail != null &&
                invitations.findFirstByInviterIdAndEmailHash(userId, NetworkInvitationService.hash(normalizedEmail)).isPresent()));
        List<ContactPersonalDataDto.BookedCall> bookedCalls = loadBookedCalls(contactId, freelanceId, normalizedEmail, fullName);
        List<ContactPersonalDataDto.SubcontractingRecord> subcontracting = loadSubcontracting(contactId, freelanceId, fullName);
        MissionPortalLinkRepository portalRepo = this.missionPortalLinks;
        List<ContactPersonalDataDto.PortalLinkRecord> portalLinks =
            portalRepo == null || freelanceId == null || normalizedEmail == null ? List.of() :
                portalRepo.findByFreelanceIdAndRecipientEmailIgnoreCaseOrderByIdAsc(freelanceId, normalizedEmail).stream()
                    .map(l -> new ContactPersonalDataDto.PortalLinkRecord(
                        l.getLabel(), l.getRecipientEmail(), l.getExpiresAt(), l.getRevokedAt()))
                    .toList();
        CampaignRecipientRepository sequenceRepo = this.campaignRecipients;
        List<ContactPersonalDataDto.SequenceEnrollment> sequenceEnrollments = sequenceRepo == null ? List.of() :
            sequenceRepo.findByContactIdOrderByIdAsc(contactId).stream()
                .map(r -> new ContactPersonalDataDto.SequenceEnrollment(
                    r.getCampaignId(), r.getStatus() == null ? null : r.getStatus().name(), r.getCurrentStep(), r.getNextSendAt()))
                .toList();
        ForwardedExpenseDraftRepository expenseDraftRepo = this.forwardedExpenseDrafts;
        List<ContactPersonalDataDto.ForwardedExpenseRecord> expenseDrafts =
            expenseDraftRepo == null || freelanceId == null || normalizedEmail == null ? List.of() :
                expenseDraftRepo.findByFreelanceIdAndSenderEmailIgnoreCaseOrderByIdDesc(freelanceId, normalizedEmail).stream()
                    .map(d -> new ContactPersonalDataDto.ForwardedExpenseRecord(d.getSenderEmail(), d.getSubject(), d.getSpentOn()))
                    .toList();
        ActivityReportRepository reportRepo = this.activityReports;
        List<ContactPersonalDataDto.ValidatedReportRecord> validatedReports =
            reportRepo == null || freelanceId == null || fullName == null ? List.of() :
                reportRepo.findByProjectFreelanceIdAndValidatorNameIgnoreCaseOrderByReportYearDescReportMonthDesc(freelanceId, fullName).stream()
                    .map(r -> new ContactPersonalDataDto.ValidatedReportRecord(
                        r.getReportYear(), r.getReportMonth(), r.getValidatorName(), r.getDecisionComment()))
                    .toList();
        List<String> recipientTokens = recipientTokens(normalizedEmail, fullName);
        CompliancePackRepository packRepo = this.compliancePacks;
        List<ContactPersonalDataDto.CompliancePackRecord> packs =
            packRepo == null || freelanceId == null || recipientTokens.isEmpty() ? List.of() :
                packRepo.findByFreelanceIdAndRecipientLowerIn(freelanceId, recipientTokens).stream()
                    .map(p -> new ContactPersonalDataDto.CompliancePackRecord(
                        p.getRecipient(), p.getCreatedAt(), p.getExpiresAt(), p.getRevokedAt()))
                    .toList();
        CvShareRepository shareRepo = this.cvShares;
        List<ContactPersonalDataDto.CvShareRecord> shares =
            shareRepo == null || freelanceId == null || recipientTokens.isEmpty() ? List.of() :
                shareRepo.findByFreelanceIdAndRecipientLowerIn(freelanceId, recipientTokens).stream()
                    .map(s -> new ContactPersonalDataDto.CvShareRecord(
                        s.getRecipient(), s.getCreatedAt(), s.getExpiresAt(), s.getRevokedAt()))
                    .toList();
        ProjectReferralRepository referralRepo = this.referrals;
        List<ContactPersonalDataDto.ReferralRecord> referralRecords =
            referralRepo == null || freelanceId == null || recipientTokens.isEmpty() ? List.of() :
                referralRepo.findByFreelanceIdAndReferrerLowerIn(freelanceId, recipientTokens).stream()
                    .map(r -> new ContactPersonalDataDto.ReferralRecord(
                        r.getReferrer(), r.getDirection() == null ? null : r.getDirection().name(),
                        r.getStatus() == null ? null : r.getStatus().name(), r.getNote()))
                    .toList();
        dev.swirlit.indezy.repository.ProjectRepository projectRepo = this.projects;
        List<ContactPersonalDataDto.ValidatorAssignment> validatorAssignments = projectRepo == null ? List.of() :
            projectRepo.findByActivityValidatorIdOrSecondaryActivityValidatorId(contactId, contactId).stream()
                .map(p -> new ContactPersonalDataDto.ValidatorAssignment(
                    p.getId(), p.getRole(),
                    p.getSecondaryActivityValidator() != null && contactId.equals(p.getSecondaryActivityValidator().getId())))
                .toList();
        return new ContactPersonalDataDto(keeper(contact.getFreelance()), LocalDate.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)),
            contact.getFirstName(), contact.getLastName(), contact.getJobTitle(), contact.getEmail(), contact.getPhone(),
            contact.getClient() == null ? null : contact.getClient().getCompanyName(),
            contact.getNotes(), contact.getLegalBasis(), Boolean.TRUE.equals(contact.getDoNotContact()), contact.getCreatedAt(),
            contact.getUpdatedAt(), exchanges, links, waiting, drafts, forwarded, recommendations, invited, bookedCalls,
            subcontracting, portalLinks, sequenceEnrollments, expenseDrafts, validatedReports, packs, shares, referralRecords,
            validatorAssignments);
    }

    private List<ContactPersonalDataDto.SubcontractingRecord> loadSubcontracting(Long contactId, Long freelanceId, String fullName) {
        ProjectSubcontractorRepository subcontractorRepo = this.subcontractors;
        if (subcontractorRepo == null) {
            return List.of();
        }
        Map<Long, ProjectSubcontractor> byId = new LinkedHashMap<>();
        subcontractorRepo.findByContactIdOrderByIdAsc(contactId).forEach(s -> byId.put(s.getId(), s));
        if (freelanceId != null && fullName != null) {
            subcontractorRepo.findByFreelanceIdAndPartnerNameIgnoreCaseOrderByIdAsc(freelanceId, fullName)
                .forEach(s -> byId.putIfAbsent(s.getId(), s));
        }
        return byId.values().stream()
            .map(s -> new ContactPersonalDataDto.SubcontractingRecord(s.getPartnerName(), s.getRole(), s.getNotes()))
            .toList();
    }

    private List<ContactPersonalDataDto.ForwardedEmail> loadForwardedEmails(Long contactId, Long freelanceId, String email) {
        if (inboxEmails == null) {
            return List.of();
        }
        Map<Long, InboxEmail> byId = new LinkedHashMap<>();
        inboxEmails.findByContactIdOrderByCreatedAtDesc(contactId).forEach(e -> byId.put(e.getId(), e));
        if (freelanceId != null && email != null) {
            inboxEmails.findByFreelanceIdAndSenderIgnoreCaseOrderByCreatedAtDesc(freelanceId, email)
                .forEach(e -> byId.putIfAbsent(e.getId(), e));
        }
        return byId.values().stream()
            .map(e -> new ContactPersonalDataDto.ForwardedEmail(e.getCreatedAt(), e.getSender(), e.getSubject()))
            .toList();
    }

    private List<ContactPersonalDataDto.Recommendation> loadRecommendations(Long contactId, Long freelanceId,
                                                                            String email, String fullName) {
        if (testimonials == null) {
            return List.of();
        }
        Map<Long, Testimonial> byId = new LinkedHashMap<>();
        testimonials.findByContactIdOrderByIdDesc(contactId).forEach(t -> byId.put(t.getId(), t));
        if (freelanceId != null && email != null) {
            testimonials.findByFreelanceIdAndRecipientEmailIgnoreCaseOrderByIdDesc(freelanceId, email)
                .forEach(t -> byId.putIfAbsent(t.getId(), t));
        }
        if (freelanceId != null && fullName != null) {
            testimonials.findByFreelanceIdAndNameLowerIn(freelanceId, List.of(fullName.toLowerCase(Locale.ROOT)))
                .forEach(t -> byId.putIfAbsent(t.getId(), t));
        }
        return byId.values().stream()
            .map(t -> new ContactPersonalDataDto.Recommendation(t.getStatus().name(), t.getRecipientName(), t.getRecipientEmail(),
                t.getAuthorName(), t.getAuthorTitle(), t.getText()))
            .toList();
    }

    private List<ContactPersonalDataDto.BookedCall> loadBookedCalls(Long contactId, Long freelanceId,
                                                                    String email, String fullName) {
        if (bookings == null) {
            return List.of();
        }
        Map<Long, Booking> byId = new LinkedHashMap<>();
        bookings.findByContactIdOrderByStartsAtAsc(contactId).forEach(b -> byId.put(b.getId(), b));
        if (freelanceId != null && email != null) {
            bookings.findByFreelanceIdAndEmailIgnoreCaseOrderByStartsAtAsc(freelanceId, email)
                .forEach(b -> byId.putIfAbsent(b.getId(), b));
        }
        if (freelanceId != null && fullName != null) {
            bookings.findByFreelanceIdAndNameIgnoreCaseOrderByStartsAtAsc(freelanceId, fullName)
                .forEach(b -> byId.putIfAbsent(b.getId(), b));
        }
        return byId.values().stream()
            .map(b -> new ContactPersonalDataDto.BookedCall(
                b.getStartsAt(), b.getEndsAt(), b.getName(), b.getEmail(), b.getCompany(), b.getPhone(), b.getMessage(), b.getCancelledAt()))
            .toList();
    }

    /** Erases the contact on their request: the contact, its exchanges and links go, linked and email-matched PII is scrubbed, and the request is recorded outside the DB transaction. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void erase(Long contactId, Long userId) {
        transactions.write(() -> {
            contacts.findById(contactId).ifPresent(contact -> {
                Long freelanceId = contact.getFreelance() == null ? null : contact.getFreelance().getId();
                String email = contact.getEmail();
                String normalizedEmail = email == null || email.isBlank() ? null : email.strip();
                String fullName = fullNameOf(contact);
                if (freelanceId != null && normalizedEmail != null) {
                    List<String> emails = List.of(normalizedEmail.toLowerCase(Locale.ROOT));
                    if (missionPortalLinks != null) {
                        missionPortalLinks.clearRecipientEmails(freelanceId, emails);
                    }
                    if (bookings != null) {
                        bookings.anonymizeByEmails(freelanceId, emails, ContactRetentionService.PLACEHOLDER);
                    }
                    if (testimonials != null) {
                        testimonials.deleteByFreelanceIdAndEmails(freelanceId, emails);
                    }
                    if (forwardedExpenseDrafts != null) {
                        forwardedExpenseDrafts.clearSenderByEmails(freelanceId, emails);
                    }
                    if (inboxEmails != null) {
                        inboxEmails.anonymizeBySenders(freelanceId, emails);
                    }
                    if (invitations != null && userId != null) {
                        invitations.deleteByInviterIdAndEmailHashIn(userId, List.of(NetworkInvitationService.hash(normalizedEmail)));
                    }
                }
                if (freelanceId != null && fullName != null) {
                    List<String> names = List.of(fullName.toLowerCase(Locale.ROOT));
                    if (activityReports != null) {
                        activityReports.anonymizeValidatorNames(freelanceId, names, ContactRetentionService.PLACEHOLDER);
                    }
                    if (subcontractors != null) {
                        subcontractors.anonymizeByPartnerNames(freelanceId, names, ContactRetentionService.PLACEHOLDER);
                    }
                    if (testimonials != null) {
                        testimonials.deleteByFreelanceIdAndNames(freelanceId, names);
                    }
                    if (bookings != null) {
                        bookings.anonymizeByNames(freelanceId, names, ContactRetentionService.PLACEHOLDER);
                    }
                }
                List<String> tokens = recipientTokens(normalizedEmail, fullName);
                if (freelanceId != null && !tokens.isEmpty()) {
                    if (compliancePacks != null) {
                        compliancePacks.anonymizeRecipients(freelanceId, tokens, ContactRetentionService.PLACEHOLDER);
                    }
                    if (cvShares != null) {
                        cvShares.anonymizeRecipients(freelanceId, tokens, ContactRetentionService.PLACEHOLDER);
                    }
                    if (referrals != null) {
                        referrals.anonymizeReferrers(freelanceId, tokens, ContactRetentionService.PLACEHOLDER);
                    }
                }
            });
            BookingRepository bookingRepo = this.bookings;
            if (bookingRepo != null) {
                bookingRepo.anonymizeContacts(List.of(contactId), ContactRetentionService.PLACEHOLDER);
            }
            ProjectSubcontractorRepository subcontractorRepo = this.subcontractors;
            if (subcontractorRepo != null) {
                subcontractorRepo.anonymizeContacts(List.of(contactId), ContactRetentionService.PLACEHOLDER);
            }
            contactService.delete(contactId);
            return null;
        });
        accountEvents.record(userId, AccountEventType.CONTACT_ERASED, "contact " + contactId);
        log.info("Contact {} erased on request", contactId);
    }

    static List<String> recipientTokens(String normalizedEmail, String fullName) {
        return Stream.of(normalizedEmail, fullName)
            .filter(value -> value != null && !value.isBlank())
            .map(value -> value.strip().toLowerCase(Locale.ROOT))
            .distinct()
            .toList();
    }

    static String fullNameOf(Contact contact) {
        if (contact == null) {
            return null;
        }
        String joined = Stream.of(contact.getFirstName(), contact.getLastName())
            .filter(part -> part != null && !part.isBlank())
            .map(String::strip)
            .collect(Collectors.joining(" "));
        return joined.isBlank() ? null : joined;
    }

    private static String keeper(Freelance freelance) {
        return freelance == null ? null : Stream.of(freelance.getFirstName(), freelance.getLastName())
            .filter(part -> part != null && !part.isBlank()).collect(Collectors.joining(" "));
    }
}
