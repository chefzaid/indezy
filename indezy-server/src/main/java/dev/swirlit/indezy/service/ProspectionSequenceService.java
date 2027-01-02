package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ProspectionSequenceDtos.CreateSequenceRequest;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.RecipientView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.SequenceView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.StepView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.StepWrite;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.CampaignSequenceStep;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ProspectionCampaign;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProspectionCampaignRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.util.FrenchPublicHolidays;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Manages 1-to-3 step prospection drip sequences, per-recipient Pause/Resume, French business-day
 * send-window calculation, and immediate auto-stop on reply, DNC, bounce, or manual interaction.
 */
@Service
@RequiredArgsConstructor
public class ProspectionSequenceService {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final LocalTime SEND_HOUR = LocalTime.of(9, 30);
    private static final Set<CampaignRecipientStatus> STOPPABLE = Set.of(
        CampaignRecipientStatus.ACTIVE, CampaignRecipientStatus.PAUSED);

    private final ProspectionCampaignRepository campaigns;
    private final CampaignSequenceStepRepository stepRepo;
    private final CampaignRecipientRepository recipientRepo;
    private final ContactRepository contacts;
    private final ScheduledContactEmailRepository scheduledEmails;
    private final ProspectionCampaignService campaignService;
    private final Clock clock;

    /** Creates a new multi-step prospection campaign sequence and enrolls contacts. */
    @Transactional
    public SequenceView create(Long freelanceId, CreateSequenceRequest req) {
        ProspectionCampaignService.Campaign started = campaignService.start(freelanceId, req.campaignName());
        Long campaignId = started.id();

        List<StepWrite> ordered = req.steps().stream()
            .sorted(Comparator.comparingInt(StepWrite::stepOrder))
            .toList();
        List<CampaignSequenceStep> stepsToSave = new ArrayList<>();
        int idx = 1;
        for (StepWrite sw : ordered) {
            CampaignSequenceStep step = new CampaignSequenceStep();
            step.setCampaignId(campaignId);
            step.setFreelanceId(freelanceId);
            step.setStepOrder(idx);
            step.setDelayBusinessDays(idx == 1 ? 0 : Math.max(1, sw.delayBusinessDays()));
            step.setSubjectTemplate(sw.subjectTemplate().strip());
            step.setBodyTemplate(sw.bodyTemplate().strip());
            step.setIncludeBookingLink(sw.includeBookingLink());
            stepsToSave.add(step);
            idx++;
        }
        List<CampaignSequenceStep> savedSteps = stepRepo.saveAllAndFlush(stepsToSave);

        List<Contact> foundContacts = contacts.findWithClientByIdInAndFreelanceId(req.contactIds(), freelanceId);
        Instant firstSend = nextBusinessSlot(clock.instant(), savedSteps.getFirst().getDelayBusinessDays());
        List<CampaignRecipient> recipientsToSave = new ArrayList<>();
        for (Contact c : foundContacts) {
            CampaignRecipient r = new CampaignRecipient();
            r.setCampaignId(campaignId);
            r.setFreelanceId(freelanceId);
            r.setContactId(c.getId());
            r.setCurrentStep(1);
            if (!isContactable(c)) {
                r.setStatus(CampaignRecipientStatus.STOPPED_DNC);
                r.setNextSendAt(null);
            } else {
                r.setStatus(CampaignRecipientStatus.ACTIVE);
                r.setNextSendAt(firstSend);
            }
            recipientsToSave.add(r);
        }
        List<CampaignRecipient> savedRecipients = recipientsToSave.isEmpty() ? List.of() : recipientRepo.saveAllAndFlush(recipientsToSave);

        return buildView(campaignId, started.name(), savedSteps, savedRecipients, foundContacts);
    }

    @Transactional(readOnly = true)
    public List<SequenceView> list(Long freelanceId) {
        List<CampaignSequenceStep> allSteps = stepRepo.findByFreelanceIdOrderByCampaignIdDescStepOrderAsc(freelanceId);
        if (allSteps.isEmpty()) {
            return List.of();
        }
        Map<Long, List<CampaignSequenceStep>> byCampaign = allSteps.stream()
            .collect(Collectors.groupingBy(CampaignSequenceStep::getCampaignId));
        Map<Long, String> names = campaigns.findAllById(byCampaign.keySet()).stream()
            .collect(Collectors.toMap(ProspectionCampaign::getId, ProspectionCampaign::getName));
        List<CampaignRecipient> allRecs = recipientRepo.findByFreelanceIdOrderByCampaignIdDescIdAsc(freelanceId);
        Map<Long, List<CampaignRecipient>> recsByCampaign = allRecs.stream()
            .collect(Collectors.groupingBy(CampaignRecipient::getCampaignId));
        List<Long> contactIds = allRecs.stream().map(CampaignRecipient::getContactId).distinct().toList();
        List<Contact> contactList = contactIds.isEmpty() ? List.of() :
            contacts.findWithClientByIdInAndFreelanceId(contactIds, freelanceId);

        return byCampaign.entrySet().stream()
            .sorted(Map.Entry.<Long, List<CampaignSequenceStep>>comparingByKey().reversed())
            .map(e -> buildView(e.getKey(), names.getOrDefault(e.getKey(), "Sequence"),
                e.getValue(), recsByCampaign.getOrDefault(e.getKey(), List.of()), contactList))
            .toList();
    }

    @Transactional(readOnly = true)
    public SequenceView get(Long freelanceId, Long campaignId) {
        ProspectionCampaign campaign = campaigns.findByIdAndFreelanceId(campaignId, freelanceId)
            .orElseThrow(() -> new ResourceNotFoundException("Campaign not found"));
        List<CampaignSequenceStep> steps = stepRepo.findByCampaignIdOrderByStepOrderAsc(campaignId);
        List<CampaignRecipient> recs = recipientRepo.findByCampaignIdOrderByIdAsc(campaignId);
        List<Long> contactIds = recs.stream().map(CampaignRecipient::getContactId).distinct().toList();
        List<Contact> contactList = contactIds.isEmpty() ? List.of() :
            contacts.findWithClientByIdInAndFreelanceId(contactIds, freelanceId);
        return buildView(campaignId, campaign.getName(), steps, recs, contactList);
    }

    @Transactional
    public RecipientView pauseRecipient(Long freelanceId, Long campaignId, Long recipientId) {
        return pauseRecipient(freelanceId, campaignId, recipientId, null);
    }

    @Transactional
    public RecipientView pauseRecipient(Long freelanceId, Long campaignId, Long recipientId, Long version) {
        CampaignRecipient r = requireRecipient(freelanceId, campaignId, recipientId);
        OptimisticLocks.check(CampaignRecipient.class, recipientId, version, r.getVersion());
        if (r.getStatus() == CampaignRecipientStatus.ACTIVE) {
            r.setStatus(CampaignRecipientStatus.PAUSED);
            r.setNextSendAt(null);
            r = recipientRepo.saveAndFlush(r);
            scheduledEmails.deleteByFreelanceIdAndCampaignIdAndContactId(freelanceId, campaignId, r.getContactId());
        }
        return toRecipientView(r, contacts.findById(r.getContactId()).orElse(null));
    }

    @Transactional
    public RecipientView resumeRecipient(Long freelanceId, Long campaignId, Long recipientId) {
        return resumeRecipient(freelanceId, campaignId, recipientId, null);
    }

    @Transactional
    public RecipientView resumeRecipient(Long freelanceId, Long campaignId, Long recipientId, Long version) {
        CampaignRecipient r = requireRecipient(freelanceId, campaignId, recipientId);
        OptimisticLocks.check(CampaignRecipient.class, recipientId, version, r.getVersion());
        Contact contact = contacts.findById(r.getContactId()).orElse(null);
        if (contact == null || !isContactable(contact)) {
            r.setStatus(CampaignRecipientStatus.STOPPED_DNC);
            r.setNextSendAt(null);
            r = recipientRepo.saveAndFlush(r);
            return toRecipientView(r, contact);
        }
        if (r.getStatus() == CampaignRecipientStatus.PAUSED) {
            r.setStatus(CampaignRecipientStatus.ACTIVE);
            r.setNextSendAt(nextBusinessSlot(clock.instant(), 1));
            r = recipientRepo.saveAndFlush(r);
        }
        return toRecipientView(r, contact);
    }

    /**
     * Immediately stops all active/paused drip sequences for {@code contactId} (called on inbound reply,
     * manual interaction, bounce/complaint, or DNC toggle) and cancels pending scheduled emails.
     */
    @Transactional
    public int stopForContact(Long contactId, CampaignRecipientStatus reason) {
        if (contactId == null) {
            return 0;
        }
        List<CampaignRecipient> active = recipientRepo.findByContactIdAndStatusIn(contactId, STOPPABLE);
        if (active.isEmpty()) {
            return 0;
        }
        List<Long> campaignIds = active.stream().map(CampaignRecipient::getCampaignId).distinct().toList();
        for (CampaignRecipient r : active) {
            r.setStatus(reason);
            r.setNextSendAt(null);
        }
        recipientRepo.saveAllAndFlush(active);
        scheduledEmails.deleteByContactIdAndCampaignIdIn(contactId, campaignIds);
        return active.size();
    }

    /** Batched variant of {@link #stopForContact} for multi-contact delivery webhooks (bounces/complaints). */
    @Transactional
    public int stopForContacts(Collection<Long> contactIds, CampaignRecipientStatus reason) {
        if (contactIds == null || contactIds.isEmpty()) {
            return 0;
        }
        List<Long> ids = contactIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return 0;
        }
        if (ids.size() == 1) {
            return stopForContact(ids.getFirst(), reason);
        }
        List<CampaignRecipient> active = recipientRepo.findByContactIdInAndStatusIn(ids, STOPPABLE);
        if (active.isEmpty()) {
            return 0;
        }
        List<Long> stoppedContactIds = active.stream().map(CampaignRecipient::getContactId).distinct().toList();
        List<Long> campaignIds = active.stream().map(CampaignRecipient::getCampaignId).distinct().toList();
        for (CampaignRecipient r : active) {
            r.setStatus(reason);
            r.setNextSendAt(null);
        }
        recipientRepo.saveAllAndFlush(active);
        scheduledEmails.deleteByContactIdInAndCampaignIdIn(stoppedContactIds, campaignIds);
        return active.size();
    }

    /** True when a contact can legally and technically receive sequence emails. */
    static boolean isContactable(Contact c) {
        return c != null &&
            c.getEmail() != null && !c.getEmail().isBlank() &&
            !Boolean.TRUE.equals(c.getDoNotContact()) &&
            c.getAnonymizedAt() == null &&
            c.getEmailBouncedAt() == null &&
            c.getEmailComplainedAt() == null;
    }

    /** Computes the next French working-day send slot (Mon-Fri excluding public holidays, 09:30 Paris). */
    public static Instant nextBusinessSlot(Instant from, int businessDays) {
        ZonedDateTime paris = from.atZone(PARIS);
        LocalDate day = paris.toLocalDate();
        int remaining = Math.max(0, businessDays);
        if (remaining == 0 && (!isWorkingDay(day) || paris.toLocalTime().isAfter(LocalTime.of(17, 30)))) {
            remaining = 1;
        }
        while (remaining > 0) {
            day = day.plusDays(1);
            if (isWorkingDay(day)) {
                remaining--;
            }
        }
        return ZonedDateTime.of(day, SEND_HOUR, PARIS).toInstant();
    }

    private static boolean isWorkingDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return false;
        }
        return !FrenchPublicHolidays.of(date.getYear()).containsKey(date);
    }

    private CampaignRecipient requireRecipient(Long freelanceId, Long campaignId, Long recipientId) {
        return recipientRepo.findById(recipientId)
            .filter(r -> Objects.equals(r.getFreelanceId(), freelanceId) && Objects.equals(r.getCampaignId(), campaignId))
            .orElseThrow(() -> new ResourceNotFoundException("Campaign recipient not found"));
    }

    private SequenceView buildView(Long campaignId, String name, List<CampaignSequenceStep> steps,
                                   List<CampaignRecipient> recs, List<Contact> contactList) {
        Map<Long, Contact> byContact = contactList.stream().collect(Collectors.toMap(Contact::getId, c -> c, (a, b) -> a));
        List<StepView> stepViews = steps.stream()
            .sorted(Comparator.comparingInt(CampaignSequenceStep::getStepOrder))
            .map(s -> new StepView(s.getId(), s.getStepOrder(), s.getDelayBusinessDays(),
                s.getSubjectTemplate(), s.getBodyTemplate(), s.isIncludeBookingLink()))
            .toList();
        List<RecipientView> recViews = recs.stream()
            .map(r -> toRecipientView(r, byContact.get(r.getContactId())))
            .toList();
        return new SequenceView(campaignId, name, stepViews, recViews);
    }

    private RecipientView toRecipientView(CampaignRecipient r, Contact c) {
        String contactName = c != null ? c.getFullName() : "#" + r.getContactId();
        String company = c != null && c.getClient() != null ? c.getClient().getCompanyName() : "";
        return new RecipientView(r.getId(), r.getContactId(), contactName, company,
            r.getCurrentStep(), r.getNextSendAt(), r.getStatus(), r.getVersion());
    }
}
