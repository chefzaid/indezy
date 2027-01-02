package dev.swirlit.indezy.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.swirlit.indezy.dto.BulkDeleteResult;
import dev.swirlit.indezy.dto.ContactDto;
import dev.swirlit.indezy.exception.FieldRejectedException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.ContactMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.ContactLegalBasis;
import dev.swirlit.indezy.model.enums.EmploymentStatus;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.BookingRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.TestimonialRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.time.LocalDateTime;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContactServiceTest {

    @Mock
    private ContactRepository contactRepository;

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private FreelanceRepository freelanceRepository;

    @Mock
    private ContactMapper contactMapper;

    @Mock
    private ContactInteractionService contactInteractionService;

    @InjectMocks
    private ContactService contactService;

    private Freelance testFreelance;
    private Client testClient;
    private Contact testContact;
    private ContactDto testContactDto;

    @BeforeEach
    void setUp() {
        testFreelance = new Freelance();
        testFreelance.setId(1L);
        testFreelance.setFirstName("John");
        testFreelance.setLastName("Doe");
        testFreelance.setEmail("john.doe@example.com");
        testFreelance.setStatus(EmploymentStatus.FREELANCE);

        testClient = new Client();
        testClient.setId(1L);
        testClient.setCompanyName("Test Company");
        testClient.setFreelance(testFreelance);

        testContact = new Contact();
        testContact.setId(1L);
        testContact.setFirstName("Jane");
        testContact.setLastName("Smith");
        testContact.setEmail("jane.smith@example.com");
        testContact.setPhone("0123456789");
        testContact.setFreelance(testFreelance);
        testContact.setClient(testClient);

        testContactDto = new ContactDto();
        testContactDto.setId(1L);
        testContactDto.setFirstName("Jane");
        testContactDto.setLastName("Smith");
        testContactDto.setEmail("jane.smith@example.com");
        testContactDto.setPhone("0123456789");
        testContactDto.setFreelanceId(1L);
        testContactDto.setClientId(1L);
    }

    @Test
    void findById_WithExistingId_ShouldReturnContact() {
        when(contactRepository.findById(1L)).thenReturn(Optional.of(testContact));
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);

        ContactDto result = contactService.findById(1L);

        assertThat(result.getId()).isEqualTo(1L);
        verify(contactRepository).findById(1L);
    }

    @Test
    void findById_WithNonExistingId_ShouldThrowResourceNotFoundException() {
        when(contactRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> contactService.findById(999L))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void findByFreelanceId_ShouldReturnContactsForFreelance() {
        when(contactRepository.findByFreelanceId(1L)).thenReturn(List.of(testContact));
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);

        List<ContactDto> result = contactService.findByFreelanceId(1L);

        assertThat(result).hasSize(1);
        verify(contactRepository).findByFreelanceId(1L);
    }

    @Test
    void findByClientId_ShouldReturnContactsForClient() {
        when(contactRepository.findByClientId(1L)).thenReturn(List.of(testContact));
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);

        List<ContactDto> result = contactService.findByClientId(1L);

        assertThat(result).hasSize(1);
        verify(contactRepository).findByClientId(1L);
    }

    @Test
    void create_WithValidData_ShouldCreateContactAndLogItsIdOnly() {
        Logger logger = (Logger) LoggerFactory.getLogger(ContactService.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        Level level = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(contactMapper.toEntity(testContactDto)).thenReturn(testContact);
        when(contactRepository.save(any(Contact.class))).thenReturn(testContact);
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);

        ContactDto result;
        try {
            result = contactService.create(testContactDto);
        } finally {
            logger.detachAppender(logs);
            logger.setLevel(level);
        }

        assertThat(result).isNotNull();
        assertThat(result.getFirstName()).isEqualTo("Jane");
        verify(contactRepository).save(any(Contact.class));
        // Its debug lines name the contact by its id, never by its name.
        List<String> lines = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(lines).contains("Creating new contact").anyMatch(line -> line.startsWith("Created contact with id: "));
        assertThat(lines).noneMatch(line -> line.contains("Jane") || line.contains("Smith"));
    }

    @Test
    void create_WithInvalidFreelanceId_ShouldThrowResourceNotFoundException() {
        when(freelanceRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> contactService.create(testContactDto))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("Freelance not found");
        verify(contactRepository, never()).save(any());
    }

    @Test
    void create_WithInvalidClientId_ShouldThrowResourceNotFoundException() {
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> contactService.create(testContactDto))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining("Client not found");
        verify(contactRepository, never()).save(any());
    }

    @Test
    void update_WithValidData_ShouldUpdateContact() {
        testContact.setJobTitle("Lead Developer");
        testContactDto.setJobTitle("Engineering Manager");
        when(contactRepository.findById(1L)).thenReturn(Optional.of(testContact));
        when(contactRepository.saveAndFlush(testContact)).thenReturn(testContact);
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);

        ContactDto result = contactService.update(1L, testContactDto);

        assertThat(result).isNotNull();
        assertThat(testContact.getJobTitle()).isEqualTo("Engineering Manager");
        verify(contactMapper).updateEntity(testContactDto, testContact);
        verify(contactRepository).saveAndFlush(testContact);
    }

    @Test
    void update_WithClearedJobTitle_ShouldClearJobTitle() {
        testContact.setJobTitle("CTO");
        testContactDto.setJobTitle(null);
        when(contactRepository.findById(1L)).thenReturn(Optional.of(testContact));
        when(contactRepository.saveAndFlush(testContact)).thenReturn(testContact);
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);

        contactService.update(1L, testContactDto);

        assertThat(testContact.getJobTitle()).isNull();
    }

    @Test
    void update_WithChangedFreelanceAndClient_ShouldReassignRelationships() {
        Freelance otherFreelance = new Freelance();
        otherFreelance.setId(2L);
        Client otherClient = new Client();
        otherClient.setId(2L);

        testContactDto.setFreelanceId(2L);
        testContactDto.setClientId(2L);

        when(contactRepository.findById(1L)).thenReturn(Optional.of(testContact));
        when(freelanceRepository.findById(2L)).thenReturn(Optional.of(otherFreelance));
        when(clientRepository.findById(2L)).thenReturn(Optional.of(otherClient));
        when(contactRepository.saveAndFlush(testContact)).thenReturn(testContact);
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);

        contactService.update(1L, testContactDto);

        assertThat(testContact.getFreelance()).isEqualTo(otherFreelance);
        assertThat(testContact.getClient()).isEqualTo(otherClient);
    }

    @Test
    void update_WithNonExistingId_ShouldThrowResourceNotFoundException() {
        when(contactRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> contactService.update(999L, testContactDto))
            .isInstanceOf(ResourceNotFoundException.class);
        verify(contactRepository, never()).save(any());
    }

    @Test
    void delete_WithExistingId_ShouldDeleteContact() {
        ProspectionSequenceService sequences = org.mockito.Mockito.mock(ProspectionSequenceService.class);
        contactService.setProspectionSequences(sequences);
        when(contactRepository.existsById(1L)).thenReturn(true);

        contactService.delete(1L);

        verify(sequences).stopForContacts(List.of(1L), dev.swirlit.indezy.model.enums.CampaignRecipientStatus.STOPPED_DNC);
        verify(contactRepository).deleteById(1L);
    }

    @Test
    void delete_WithNonExistingId_ShouldThrowResourceNotFoundException() {
        when(contactRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> contactService.delete(999L))
            .isInstanceOf(ResourceNotFoundException.class);
        verify(contactRepository, never()).deleteById(any());
    }

    @Test
    void createAndUpdateEnforceOwnersOptimisticLockBounceResetDncAndManagerHierarchy() {
        // create missing owners
        ContactDto noFreelance = new ContactDto();
        noFreelance.setClientId(1L);
        assertThatThrownBy(() -> contactService.create(noFreelance)).isInstanceOf(IllegalArgumentException.class);
        ContactDto noClient = new ContactDto();
        noClient.setFreelanceId(1L);
        assertThatThrownBy(() -> contactService.create(noClient)).isInstanceOf(IllegalArgumentException.class);

        // create with managerId (new contact has id == null)
        Contact mgr = new Contact();
        mgr.setId(50L);
        testContactDto.setManagerId(50L);
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(contactMapper.toEntity(testContactDto)).thenReturn(testContact);
        when(contactRepository.findById(50L)).thenReturn(Optional.of(mgr));
        when(contactRepository.save(testContact)).thenReturn(testContact);
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);
        contactService.create(testContactDto);
        assertThat(testContact.getManager()).isSameAs(mgr);

        // update: version mismatch throws
        testContact.setId(1L);
        testContact.setVersion(5L);
        testContactDto.setVersion(4L);
        when(contactRepository.findById(1L)).thenReturn(Optional.of(testContact));
        assertThatThrownBy(() -> contactService.update(1L, testContactDto))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // update: missing new freelance / missing new client
        testContactDto.setVersion(5L);
        testContactDto.setFreelanceId(88L);
        when(freelanceRepository.findById(88L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> contactService.update(1L, testContactDto)).isInstanceOf(ResourceNotFoundException.class);
        testContactDto.setFreelanceId(null);
        testContactDto.setClientId(88L);
        when(clientRepository.findById(88L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> contactService.update(1L, testContactDto)).isInstanceOf(ResourceNotFoundException.class);

        // update: email changed clears bounce, blank firstName & null legalBasis restored, DNC stops sequences
        testContactDto.setClientId(null);
        testContactDto.setManagerId(null);
        testContact.setEmailBouncedAt(LocalDateTime.now());
        testContact.setEmailBounceReason("550");
        testContact.setEmailComplainedAt(LocalDateTime.now());
        testContact.setLegalBasis(ContactLegalBasis.LEGITIMATE_INTEREST);
        testContact.setDoNotContact(true);
        org.mockito.Mockito.doAnswer(inv -> {
            testContact.setEmail(null);
            testContact.setFirstName("   ");
            testContact.setLegalBasis(null);
            return null;
        }).when(contactMapper).updateEntity(testContactDto, testContact);
        when(contactRepository.saveAndFlush(testContact)).thenReturn(testContact);
        ProspectionSequenceService seq = org.mockito.Mockito.mock(ProspectionSequenceService.class);
        contactService.setProspectionSequences(seq);

        contactService.update(1L, testContactDto);
        assertThat(testContact.getEmailBouncedAt()).isNull();
        assertThat(testContact.getFirstName()).isEqualTo("Jane");
        assertThat(testContact.getLegalBasis()).isEqualTo(ContactLegalBasis.LEGITIMATE_INTEREST);
        verify(seq).stopForContact(1L, CampaignRecipientStatus.STOPPED_DNC);

        // update with doNotContact=true while prospectionSequences is null (no-op on sequence stop)
        contactService.setProspectionSequences(null);
        contactService.update(1L, testContactDto);
        contactService.setProspectionSequences(seq);

        // update: previousEmail null -> non-null, null firstName restored, explicit legalBasis kept
        testContact.setEmail(null);
        testContactDto.setLegalBasis(ContactLegalBasis.CONSENT);
        org.mockito.Mockito.doAnswer(inv -> {
            testContact.setEmail("new@example.com");
            testContact.setFirstName(null);
            testContact.setLegalBasis(ContactLegalBasis.CONSENT);
            return null;
        }).when(contactMapper).updateEntity(testContactDto, testContact);
        contactService.update(1L, testContactDto);
        assertThat(testContact.getFirstName()).isEqualTo("Jane");
        assertThat(testContact.getLegalBasis()).isEqualTo(ContactLegalBasis.CONSENT);
    }

    @Test
    void managerHierarchyRejectsSelfMissingAndLoopsAndBulkDeleteCleansAllRefs() {
        testContact.setId(1L);
        when(contactRepository.findById(1L)).thenReturn(Optional.of(testContact));
        testContactDto.setFreelanceId(null);
        testContactDto.setClientId(null);

        // Self-manager rejected
        testContactDto.setManagerId(1L);
        assertThatThrownBy(() -> contactService.update(1L, testContactDto)).isInstanceOf(FieldRejectedException.class);

        // Missing manager rejected
        testContactDto.setManagerId(404L);
        when(contactRepository.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> contactService.update(1L, testContactDto)).isInstanceOf(ResourceNotFoundException.class);

        // Loop rejected (subordinate -> contact)
        Contact sub = new Contact();
        sub.setId(2L);
        sub.setManager(testContact);
        testContactDto.setManagerId(2L);
        when(contactRepository.findById(2L)).thenReturn(Optional.of(sub));
        assertThatThrownBy(() -> contactService.update(1L, testContactDto)).isInstanceOf(FieldRejectedException.class);

        // Non-looping chain succeeds
        Contact boss = new Contact();
        boss.setId(3L);
        Contact vp = new Contact();
        vp.setId(4L);
        boss.setManager(vp);
        testContactDto.setManagerId(3L);
        when(contactRepository.findById(3L)).thenReturn(Optional.of(boss));
        when(contactRepository.saveAndFlush(testContact)).thenReturn(testContact);
        when(contactMapper.toDto(testContact)).thenReturn(testContactDto);
        contactService.update(1L, testContactDto);
        assertThat(testContact.getManager()).isSameAs(boss);

        // Pre-existing external manager cycle hits MAX_CHAIN guard without throwing or hanging
        Contact cycA = new Contact();
        cycA.setId(10L);
        Contact cycB = new Contact();
        cycB.setId(11L);
        cycA.setManager(cycB);
        cycB.setManager(cycA);
        testContactDto.setManagerId(10L);
        when(contactRepository.findById(10L)).thenReturn(Optional.of(cycA));
        contactService.update(1L, testContactDto);
        assertThat(testContact.getManager()).isSameAs(cycA);

        // deleteAll empty & non-empty with all cleanup repositories wired
        AutopilotDraftRepository drafts = org.mockito.Mockito.mock(AutopilotDraftRepository.class);
        InboxEmailRepository inbox = org.mockito.Mockito.mock(InboxEmailRepository.class);
        TestimonialRepository testimonials = org.mockito.Mockito.mock(TestimonialRepository.class);
        NetworkInvitationRepository invitations = org.mockito.Mockito.mock(NetworkInvitationRepository.class);
        ScheduledContactEmailRepository scheduled = org.mockito.Mockito.mock(ScheduledContactEmailRepository.class);
        BookingRepository bookings = org.mockito.Mockito.mock(BookingRepository.class);
        contactService.setCleanupRepositories(drafts, inbox, testimonials, invitations, scheduled);
        contactService.setBookingRepository(bookings);

        contactService.cleanupContactReferences(null);
        contactService.cleanupContactReferences(List.of());
        when(contactRepository.findAllById(List.of())).thenReturn(List.of());
        assertThat(contactService.deleteAll(List.of())).isEqualTo(new BulkDeleteResult(0, 0));

        when(contactRepository.findAllById(List.of(1L))).thenReturn(List.of(testContact));
        assertThat(contactService.deleteAll(List.of(1L))).isEqualTo(new BulkDeleteResult(1, 0));
        verify(drafts).deleteByContactIdIn(List.of(1L));
        verify(inbox).anonymizeContacts(List.of(1L));
        verify(testimonials).deleteByContactIdIn(List.of(1L));
        verify(invitations).deleteByContactIdIn(List.of(1L));
        verify(scheduled).deleteByContactIdIn(List.of(1L));
        verify(bookings).clearContact(List.of(1L));
    }

}
