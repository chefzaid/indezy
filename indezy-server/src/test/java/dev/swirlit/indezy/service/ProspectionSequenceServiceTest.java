package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.ProspectionSequenceDtos.CreateSequenceRequest;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.RecipientView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.SequenceView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.StepWrite;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.CampaignSequenceStep;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ProspectionCampaign;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.CampaignSequenceStepRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProspectionCampaignRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProspectionSequenceServiceTest {

    // Wednesday 2026-10-14 08:00 UTC = 10:00 Paris
    private static final Instant WORKDAY_MORNING = Instant.parse("2026-10-14T08:00:00Z");

    @Mock private ProspectionCampaignRepository campaigns;
    @Mock private CampaignSequenceStepRepository stepRepo;
    @Mock private CampaignRecipientRepository recipientRepo;
    @Mock private ContactRepository contacts;
    @Mock private ScheduledContactEmailRepository scheduledEmails;
    @Mock private ProspectionCampaignService campaignService;

    private ProspectionSequenceService service;

    @BeforeEach
    void setUp() {
        service = new ProspectionSequenceService(campaigns, stepRepo, recipientRepo, contacts,
            scheduledEmails, campaignService, Clock.fixed(WORKDAY_MORNING, ZoneOffset.UTC));
        lenient().when(stepRepo.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<CampaignSequenceStep> items = new java.util.ArrayList<>();
            for (Object o : (Iterable<?>) inv.getArgument(0)) {
                CampaignSequenceStep s = (CampaignSequenceStep) o;
                if (s.getId() == null) {
                    s.setId((long) s.getStepOrder());
                }
                items.add(s);
            }
            return items;
        });
        lenient().when(recipientRepo.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<CampaignRecipient> items = new java.util.ArrayList<>();
            for (Object o : (Iterable<?>) inv.getArgument(0)) {
                CampaignRecipient r = (CampaignRecipient) o;
                if (r.getId() == null) {
                    r.setId(r.getContactId() * 10);
                }
                items.add(r);
            }
            return items;
        });
    }

    private static Contact contact(Long id, String firstName, String companyName) {
        Contact c = new Contact();
        c.setId(id);
        c.setFirstName(firstName);
        c.setEmail(firstName.toLowerCase(java.util.Locale.ROOT) + "@example.test");
        if (companyName != null) {
            Client client = new Client();
            client.setCompanyName(companyName);
            c.setClient(client);
        }
        return c;
    }

    @Test
    void createFiltersDncAnonymizedBouncedAndComplainedContacts() {
        when(campaignService.start(7L, "Q4")).thenReturn(
            new ProspectionCampaignService.Campaign(100L, "Q4", null, 0, 0, 0, 0, 0, 0, 0, List.of()));

        Contact active = contact(1L, "Alice", "Acme");
        Contact dnc = contact(2L, "Bob", null);
        dnc.setDoNotContact(true);
        Contact anon = contact(3L, "Carol", "Beta");
        anon.setAnonymizedAt(LocalDateTime.of(2026, 10, 1, 10, 0));
        Contact bounced = contact(4L, "Dan", "Gamma");
        bounced.setEmailBouncedAt(LocalDateTime.of(2026, 10, 1, 10, 0));
        Contact complained = contact(5L, "Eve", "Delta");
        complained.setEmailComplainedAt(LocalDateTime.of(2026, 10, 1, 10, 0));
        Contact noEmail = contact(6L, "Frank", "Epsilon");
        noEmail.setEmail("   ");

        when(contacts.findWithClientByIdInAndFreelanceId(List.of(1L, 2L, 3L, 4L, 5L, 6L), 7L))
            .thenReturn(List.of(active, dnc, anon, bounced, complained, noEmail));

        CreateSequenceRequest req = new CreateSequenceRequest("Q4", List.of(
            new StepWrite(2, 0, "  Follow up ", " Body 2 ", true),
            new StepWrite(1, 3, "  Intro ", " Body 1 ", false)),
            List.of(1L, 2L, 3L, 4L, 5L, 6L));

        SequenceView view = service.create(7L, req);

        assertThat(view.campaignId()).isEqualTo(100L);
        assertThat(view.steps()).hasSize(2);
        assertThat(view.steps().get(0).delayBusinessDays()).isZero();
        assertThat(view.steps().get(1).delayBusinessDays()).isEqualTo(1);
        assertThat(view.recipients()).extracting(RecipientView::status).containsExactly(
            CampaignRecipientStatus.ACTIVE,
            CampaignRecipientStatus.STOPPED_DNC,
            CampaignRecipientStatus.STOPPED_DNC,
            CampaignRecipientStatus.STOPPED_DNC,
            CampaignRecipientStatus.STOPPED_DNC,
            CampaignRecipientStatus.STOPPED_DNC);
        assertThat(view.recipients().get(0).companyName()).isEqualTo("Acme");
        assertThat(view.recipients().get(1).companyName()).isEmpty();
    }

    @Test
    void listAndGetHandleEmptyAndPopulatedSequencesAndMissingContacts() {
        when(stepRepo.findByFreelanceIdOrderByCampaignIdDescStepOrderAsc(7L)).thenReturn(List.of());
        assertThat(service.list(7L)).isEmpty();

        CampaignSequenceStep step = new CampaignSequenceStep();
        step.setId(1L);
        step.setCampaignId(10L);
        step.setStepOrder(1);
        step.setDelayBusinessDays(0);
        step.setSubjectTemplate("Hi");
        step.setBodyTemplate("Body");
        when(stepRepo.findByFreelanceIdOrderByCampaignIdDescStepOrderAsc(7L)).thenReturn(List.of(step));
        when(campaigns.findAllById(anyCollection())).thenReturn(List.of());
        when(recipientRepo.findByFreelanceIdOrderByCampaignIdDescIdAsc(7L)).thenReturn(List.of());

        List<SequenceView> noRecs = service.list(7L);
        assertThat(noRecs).singleElement().satisfies(v -> {
            assertThat(v.campaignName()).isEqualTo("Sequence");
            assertThat(v.recipients()).isEmpty();
        });

        CampaignRecipient rec = new CampaignRecipient();
        rec.setId(50L);
        rec.setCampaignId(10L);
        rec.setFreelanceId(7L);
        rec.setContactId(99L);
        rec.setCurrentStep(1);
        rec.setStatus(CampaignRecipientStatus.ACTIVE);
        when(recipientRepo.findByFreelanceIdOrderByCampaignIdDescIdAsc(7L)).thenReturn(List.of(rec));
        Contact dup1 = contact(99L, "Nina", "Corp");
        Contact dup2 = contact(99L, "Nina2", "Corp2");
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(99L), 7L)).thenReturn(List.of(dup1, dup2));
        assertThat(service.list(7L).getFirst().recipients().getFirst().contactName()).isEqualTo("Nina");

        // get(): missing campaign, empty recipients, and recipient whose contact was deleted
        when(campaigns.findByIdAndFreelanceId(404L, 7L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(7L, 404L)).isInstanceOf(ResourceNotFoundException.class);

        ProspectionCampaign camp = new ProspectionCampaign();
        camp.setId(10L);
        camp.setName("Fall");
        when(campaigns.findByIdAndFreelanceId(10L, 7L)).thenReturn(Optional.of(camp));
        when(stepRepo.findByCampaignIdOrderByStepOrderAsc(10L)).thenReturn(List.of(step));
        when(recipientRepo.findByCampaignIdOrderByIdAsc(10L)).thenReturn(List.of());
        assertThat(service.get(7L, 10L).recipients()).isEmpty();

        when(recipientRepo.findByCampaignIdOrderByIdAsc(10L)).thenReturn(List.of(rec));
        when(contacts.findWithClientByIdInAndFreelanceId(List.of(99L), 7L)).thenReturn(List.of());
        RecipientView orphan = service.get(7L, 10L).recipients().getFirst();
        assertThat(orphan.contactName()).isEqualTo("#99");
        assertThat(orphan.companyName()).isEmpty();
    }

    @Test
    void pauseResumeStopForContactAndNextBusinessSlotCoverAllBranches() {
        CampaignRecipient r = new CampaignRecipient();
        r.setId(50L);
        r.setFreelanceId(7L);
        r.setCampaignId(10L);
        r.setContactId(1L);
        r.setCurrentStep(1);
        r.setStatus(CampaignRecipientStatus.ACTIVE);

        // requireRecipient rejects missing, wrong freelanceId, wrong campaignId
        when(recipientRepo.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.pauseRecipient(7L, 10L, 404L)).isInstanceOf(ResourceNotFoundException.class);
        when(recipientRepo.findById(50L)).thenReturn(Optional.of(r));
        assertThatThrownBy(() -> service.pauseRecipient(99L, 10L, 50L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.pauseRecipient(7L, 99L, 50L)).isInstanceOf(ResourceNotFoundException.class);

        // pause active -> PAUSED; pausing already-paused is idempotent
        Contact alice = contact(1L, "Alice", "Acme");
        when(contacts.findById(1L)).thenReturn(Optional.of(alice));
        when(recipientRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        assertThat(service.pauseRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.PAUSED);
        verify(scheduledEmails).deleteByFreelanceIdAndCampaignIdAndContactId(7L, 10L, 1L);
        assertThat(service.pauseRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.PAUSED);

        // resume paused -> ACTIVE; resume already-active stays ACTIVE without extra save
        assertThat(service.resumeRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        assertThat(service.resumeRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.ACTIVE);

        // resume when contact is missing / DNC / anonymized / bounced / complained -> STOPPED_DNC
        when(contacts.findById(1L)).thenReturn(Optional.empty());
        assertThat(service.resumeRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        Contact c1 = contact(1L, "A", null);
        c1.setDoNotContact(true);
        when(contacts.findById(1L)).thenReturn(Optional.of(c1));
        assertThat(service.resumeRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        Contact c2 = contact(1L, "A", null);
        c2.setAnonymizedAt(LocalDateTime.now());
        when(contacts.findById(1L)).thenReturn(Optional.of(c2));
        assertThat(service.resumeRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        Contact c3 = contact(1L, "A", null);
        c3.setEmailBouncedAt(LocalDateTime.of(2026, 10, 1, 10, 0));
        when(contacts.findById(1L)).thenReturn(Optional.of(c3));
        assertThat(service.resumeRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        Contact c4 = contact(1L, "A", null);
        c4.setEmailComplainedAt(LocalDateTime.of(2026, 10, 1, 10, 0));
        when(contacts.findById(1L)).thenReturn(Optional.of(c4));
        assertThat(service.resumeRecipient(7L, 10L, 50L).status()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        // stopForContact: null id, no active recipients, and active recipients stopped
        assertThat(service.stopForContact(null, CampaignRecipientStatus.REPLIED)).isZero();
        when(recipientRepo.findByContactIdAndStatusIn(eq(1L), any())).thenReturn(List.of());
        assertThat(service.stopForContact(1L, CampaignRecipientStatus.REPLIED)).isZero();
        verify(scheduledEmails, never()).deleteByContactIdAndCampaignIdIn(any(), anyCollection());

        r.setStatus(CampaignRecipientStatus.ACTIVE);
        when(recipientRepo.findByContactIdAndStatusIn(eq(1L), any())).thenReturn(List.of(r));
        assertThat(service.stopForContact(1L, CampaignRecipientStatus.REPLIED)).isEqualTo(1);
        assertThat(r.getStatus()).isEqualTo(CampaignRecipientStatus.REPLIED);
        verify(scheduledEmails).deleteByContactIdAndCampaignIdIn(1L, List.of(10L));

        // nextBusinessSlot: weekday morning (same day), after 17:30 Paris (next day), Saturday/Sunday & French holiday (July 14)
        ZoneId paris = ZoneId.of("Europe/Paris");
        Instant morning = ZonedDateTime.of(2026, 10, 14, 10, 0, 0, 0, paris).toInstant();
        assertThat(ProspectionSequenceService.nextBusinessSlot(morning, 0).atZone(paris).toLocalDate())
            .isEqualTo(java.time.LocalDate.of(2026, 10, 14));

        Instant evening = ZonedDateTime.of(2026, 10, 14, 18, 0, 0, 0, paris).toInstant();
        assertThat(ProspectionSequenceService.nextBusinessSlot(evening, 0).atZone(paris).toLocalDate())
            .isEqualTo(java.time.LocalDate.of(2026, 10, 15));

        Instant saturday = ZonedDateTime.of(2026, 10, 17, 10, 0, 0, 0, paris).toInstant();
        assertThat(ProspectionSequenceService.nextBusinessSlot(saturday, 0).atZone(paris).toLocalDate())
            .isEqualTo(java.time.LocalDate.of(2026, 10, 19));

        Instant beforeBastille = ZonedDateTime.of(2026, 7, 13, 10, 0, 0, 0, paris).toInstant();
        assertThat(ProspectionSequenceService.nextBusinessSlot(beforeBastille, 1).atZone(paris).toLocalDate())
            .isEqualTo(java.time.LocalDate.of(2026, 7, 15));
    }
}
