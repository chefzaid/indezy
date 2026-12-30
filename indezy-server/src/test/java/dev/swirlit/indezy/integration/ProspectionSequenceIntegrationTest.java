package dev.swirlit.indezy.integration;

import dev.swirlit.indezy.dto.ContactDto;
import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.CreateSequenceRequest;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.RecipientView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.SequenceView;
import dev.swirlit.indezy.dto.ProspectionSequenceDtos.StepWrite;
import dev.swirlit.indezy.mail.ResendMailer;
import dev.swirlit.indezy.model.CampaignRecipient;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.InteractionChannel;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.repository.CampaignRecipientRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.service.ProspectionSequenceJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@TestPropertySource(properties = "indezy.mail.resend-api-key=re_test")
class ProspectionSequenceIntegrationTest extends TwoAccountsIntegrationTest {

    @MockitoBean private ResendMailer mailer;
    @Autowired private ClientRepository clients;
    @Autowired private ContactRepository contacts;
    @Autowired private FreelanceRepository freelances;
    @Autowired private CampaignRecipientRepository recipientRepo;
    @Autowired private ContactInteractionRepository interactionRepo;
    @Autowired private ProspectionSequenceJob sequenceJob;

    @Test
    void multiStepSequencePauseResumeAndAutoStopOnManualInteractionAndDnc() {
        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client esn = new Client();
        esn.setFreelance(aliceFreelance);
        esn.setCompanyName("Drip ESN");
        esn.setCity("Paris");
        esn.setIsFinal(false);
        esn = clients.save(esn);

        Contact c1 = new Contact();
        c1.setFreelance(aliceFreelance);
        c1.setClient(esn);
        c1.setFirstName("Nadia");
        c1.setLastName("Martin");
        c1.setEmail("nadia@dripesn.fr");
        c1 = contacts.save(c1);

        Contact c2 = new Contact();
        c2.setFreelance(aliceFreelance);
        c2.setClient(esn);
        c2.setFirstName("Thomas");
        c2.setLastName("Bernard");
        c2.setEmail("thomas@dripesn.fr");
        c2 = contacts.save(c2);

        CreateSequenceRequest req = new CreateSequenceRequest(
            "Disponibilité Janvier",
            List.of(
                new StepWrite(1, 0, "Disponible Java Senior", "Bonjour {{firstName}}", true),
                new StepWrite(2, 4, "Relance disponibilité", "Petit suivi {{firstName}}", false)
            ),
            List.of(c1.getId(), c2.getId())
        );
        ResponseEntity<SequenceView> created = call(alice, HttpMethod.POST, "/prospection-sequences", req, SequenceView.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        SequenceView seq = created.getBody();
        assertThat(seq.steps()).hasSize(2);
        assertThat(seq.recipients()).hasSize(2);
        assertThat(seq.recipients()).allMatch(r -> r.status() == CampaignRecipientStatus.ACTIVE);

        RecipientView r1 = seq.recipients().get(0);
        RecipientView r2 = seq.recipients().get(1);

        // Pause and resume r1
        ResponseEntity<RecipientView> paused = call(alice, HttpMethod.POST,
            "/prospection-sequences/" + seq.campaignId() + "/recipients/" + r1.id() + "/pause", null, RecipientView.class);
        assertThat(paused.getBody().status()).isEqualTo(CampaignRecipientStatus.PAUSED);

        ResponseEntity<RecipientView> resumed = call(alice, HttpMethod.POST,
            "/prospection-sequences/" + seq.campaignId() + "/recipients/" + r1.id() + "/resume", null, RecipientView.class);
        assertThat(resumed.getBody().status()).isEqualTo(CampaignRecipientStatus.ACTIVE);

        // Auto-stop r1 on manual interaction
        ContactInteractionDto interactionReq = new ContactInteractionDto(
            null, r1.contactId(), null, LocalDate.now(), InteractionChannel.PHONE, InteractionDirection.INCOMING,
            true, "Called back about a mission", null, null, null, null, null, null);
        call(alice, HttpMethod.POST, "/contacts/" + r1.contactId() + "/interactions", interactionReq, String.class);

        // Auto-stop r2 on DNC toggle
        ContactDto dncUpdate = call(alice, HttpMethod.GET, "/contacts/" + r2.contactId(), null, ContactDto.class).getBody();
        dncUpdate.setDoNotContact(true);
        call(alice, HttpMethod.PUT, "/contacts/" + r2.contactId(), dncUpdate, ContactDto.class);

        ResponseEntity<SequenceView> reloaded = call(alice, HttpMethod.GET,
            "/prospection-sequences/" + seq.campaignId(), null, SequenceView.class);
        assertThat(reloaded.getBody().recipients())
            .anyMatch(r -> r.contactId().equals(r1.contactId()) && r.status() == CampaignRecipientStatus.REPLIED)
            .anyMatch(r -> r.contactId().equals(r2.contactId()) && r.status() == CampaignRecipientStatus.STOPPED_DNC);

        // Bob workspace isolation
        assertThat(call(bob, HttpMethod.GET, "/prospection-sequences/" + seq.campaignId(), null, String.class).getStatusCode())
            .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void dispatchDueAdvancesMultiStepRecipientsOutsideTransactionsAndStopsUncontactable() throws Exception {
        reset(mailer);
        when(mailer.configured()).thenReturn(true);
        when(mailer.send(any())).thenAnswer(inv -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("Emailed inside a transaction");
            }
            return "resend-seq-1";
        });

        Freelance aliceFreelance = freelances.findById(alice.freelanceId()).orElseThrow();
        Client esn = clients.findById(aliceClientId).orElseThrow();

        Contact reachable = new Contact();
        reachable.setFreelance(aliceFreelance);
        reachable.setClient(esn);
        reachable.setFirstName("Claire");
        reachable.setLastName("Dupont");
        reachable.setEmail("claire.seq@dripesn.fr");
        reachable = contacts.save(reachable);

        Contact blankEmail = new Contact();
        blankEmail.setFreelance(aliceFreelance);
        blankEmail.setClient(esn);
        blankEmail.setFirstName("NoEmail");
        blankEmail.setLastName("Person");
        blankEmail.setEmail(null);
        blankEmail = contacts.save(blankEmail);

        CreateSequenceRequest req = new CreateSequenceRequest(
            "Drip Dispatch Test",
            List.of(
                new StepWrite(1, 0, "Step 1 {{firstName}}", "Hello {{firstName}}", false),
                new StepWrite(2, 3, "Step 2 {{firstName}}", "Follow up {{firstName}}", false)
            ),
            List.of(reachable.getId(), blankEmail.getId())
        );
        ResponseEntity<SequenceView> created = call(alice, HttpMethod.POST, "/prospection-sequences", req, SequenceView.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long campaignId = created.getBody().campaignId();

        // Blank-email contact is immediately marked STOPPED_DNC on enrollment
        Long blankEmailId = blankEmail.getId();
        Long reachableId = reachable.getId();
        CampaignRecipient blankRec = recipientRepo.findByCampaignIdOrderByIdAsc(campaignId).stream()
            .filter(r -> r.getContactId().equals(blankEmailId)).findFirst().orElseThrow();
        assertThat(blankRec.getStatus()).isEqualTo(CampaignRecipientStatus.STOPPED_DNC);

        // Make step 1 due now and dispatch
        CampaignRecipient rec = recipientRepo.findByCampaignIdOrderByIdAsc(campaignId).stream()
            .filter(r -> r.getContactId().equals(reachableId)).findFirst().orElseThrow();
        rec.setNextSendAt(Instant.now().minus(5, ChronoUnit.MINUTES));
        recipientRepo.saveAndFlush(rec);

        assertThat(sequenceJob.dispatchDue()).isEqualTo(1);
        CampaignRecipient afterStep1 = recipientRepo.findById(rec.getId()).orElseThrow();
        assertThat(afterStep1.getCurrentStep()).isEqualTo(2);
        assertThat(afterStep1.getStatus()).isEqualTo(CampaignRecipientStatus.ACTIVE);
        assertThat(interactionRepo.findByContactIdOrderByOccurredOnDescIdDesc(reachable.getId())).hasSize(1);

        // Make step 2 due now and dispatch -> COMPLETED
        afterStep1.setNextSendAt(Instant.now().minus(5, ChronoUnit.MINUTES));
        recipientRepo.saveAndFlush(afterStep1);
        assertThat(sequenceJob.dispatchDue()).isEqualTo(1);

        CampaignRecipient afterStep2 = recipientRepo.findById(rec.getId()).orElseThrow();
        assertThat(afterStep2.getStatus()).isEqualTo(CampaignRecipientStatus.COMPLETED);
        assertThat(afterStep2.getNextSendAt()).isNull();
        assertThat(interactionRepo.findByContactIdOrderByOccurredOnDescIdDesc(reachable.getId())).hasSize(2);
        verify(mailer, times(2)).send(any());
    }
}
