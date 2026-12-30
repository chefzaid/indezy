package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ContactPersonalDataDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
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

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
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

    @Transactional(readOnly = true)
    public ContactPersonalDataDto personalData(Long contactId, Long userId) {
        Contact contact = contacts.findById(contactId)
            .orElseThrow(() -> new ResourceNotFoundException("Contact not found: " + contactId));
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
        List<ContactPersonalDataDto.ForwardedEmail> forwarded = inboxEmails == null ? List.of() :
            inboxEmails.findByContactIdOrderByCreatedAtDesc(contactId).stream()
                .map(email -> new ContactPersonalDataDto.ForwardedEmail(email.getCreatedAt(), email.getSender(), email.getSubject()))
                .toList();
        List<ContactPersonalDataDto.Recommendation> recommendations = testimonials == null ? List.of() :
            testimonials.findByContactIdOrderByIdDesc(contactId).stream()
                .map(t -> new ContactPersonalDataDto.Recommendation(t.getStatus().name(), t.getRecipientName(), t.getRecipientEmail(),
                    t.getAuthorName(), t.getAuthorTitle(), t.getText()))
                .toList();
        boolean invited = invitations != null && invitations.existsByContactId(contactId);
        BookingRepository bookingRepo = this.bookings;
        List<ContactPersonalDataDto.BookedCall> bookedCalls = bookingRepo == null ? List.of() :
            bookingRepo.findByContactIdOrderByStartsAtAsc(contactId).stream()
                .map(b -> new ContactPersonalDataDto.BookedCall(b.getStartsAt(), b.getEndsAt(), b.getCompany(), b.getMessage(), b.getCancelledAt()))
                .toList();
        ProjectSubcontractorRepository subcontractorRepo = this.subcontractors;
        List<ContactPersonalDataDto.SubcontractingRecord> subcontracting = subcontractorRepo == null ? List.of() :
            subcontractorRepo.findByContactIdOrderByIdAsc(contactId).stream()
                .map(s -> new ContactPersonalDataDto.SubcontractingRecord(s.getPartnerName(), s.getRole(), s.getNotes()))
                .toList();
        MissionPortalLinkRepository portalRepo = this.missionPortalLinks;
        Long freelanceId = contact.getFreelance() == null ? null : contact.getFreelance().getId();
        List<ContactPersonalDataDto.PortalLinkRecord> portalLinks =
            portalRepo == null || freelanceId == null || contact.getEmail() == null || contact.getEmail().isBlank() ?
                List.of() :
                portalRepo.findByFreelanceIdAndRecipientEmailIgnoreCaseOrderByIdAsc(freelanceId, contact.getEmail().strip()).stream()
                    .map(l -> new ContactPersonalDataDto.PortalLinkRecord(
                        l.getLabel(), l.getRecipientEmail(), l.getExpiresAt(), l.getRevokedAt()))
                    .toList();
        CampaignRecipientRepository sequenceRepo = this.campaignRecipients;
        List<ContactPersonalDataDto.SequenceEnrollment> sequenceEnrollments = sequenceRepo == null ? List.of() :
            sequenceRepo.findByContactIdOrderByIdAsc(contactId).stream()
                .map(r -> new ContactPersonalDataDto.SequenceEnrollment(
                    r.getCampaignId(), r.getStatus() == null ? null : r.getStatus().name(), r.getCurrentStep(), r.getNextSendAt()))
                .toList();
        accountEvents.record(userId, AccountEventType.CONTACT_DATA_EXPORTED, "contact " + contactId);
        return new ContactPersonalDataDto(keeper(contact.getFreelance()), LocalDate.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)),
            contact.getFirstName(), contact.getLastName(), contact.getJobTitle(), contact.getEmail(), contact.getPhone(),
            contact.getClient() == null ? null : contact.getClient().getCompanyName(),
            contact.getNotes(), contact.getLegalBasis(), Boolean.TRUE.equals(contact.getDoNotContact()), contact.getCreatedAt(),
            contact.getUpdatedAt(), exchanges, links, waiting, drafts, forwarded, recommendations, invited, bookedCalls,
            subcontracting, portalLinks, sequenceEnrollments);
    }

    /** Erases the contact on their request: the contact, its exchanges and links go, booking/subcontractor/portal PII is scrubbed, and the request is recorded. */
    @Transactional
    public void erase(Long contactId, Long userId) {
        MissionPortalLinkRepository portalRepo = this.missionPortalLinks;
        if (portalRepo != null) {
            contacts.findById(contactId).ifPresent(contact -> {
                Long freelanceId = contact.getFreelance() == null ? null : contact.getFreelance().getId();
                String email = contact.getEmail();
                if (freelanceId != null && email != null && !email.isBlank()) {
                    portalRepo.clearRecipientEmails(freelanceId, List.of(email.strip().toLowerCase(Locale.ROOT)));
                }
            });
        }
        BookingRepository bookingRepo = this.bookings;
        if (bookingRepo != null) {
            bookingRepo.anonymizeContacts(List.of(contactId), ContactRetentionService.PLACEHOLDER);
        }
        ProjectSubcontractorRepository subcontractorRepo = this.subcontractors;
        if (subcontractorRepo != null) {
            subcontractorRepo.anonymizeContacts(List.of(contactId), ContactRetentionService.PLACEHOLDER);
        }
        contactService.delete(contactId);
        accountEvents.record(userId, AccountEventType.CONTACT_ERASED, "contact " + contactId);
        log.info("Contact {} erased on request", contactId);
    }

    private static String keeper(Freelance freelance) {
        return freelance == null ? null : Stream.of(freelance.getFirstName(), freelance.getLastName())
            .filter(part -> part != null && !part.isBlank()).collect(Collectors.joining(" "));
    }
}
