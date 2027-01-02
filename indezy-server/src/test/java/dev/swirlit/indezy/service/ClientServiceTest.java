package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.BulkDeleteResult;
import dev.swirlit.indezy.dto.ClientDto;
import dev.swirlit.indezy.exception.ResourceInUseException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.ClientMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.EmploymentStatus;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientServiceTest {

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private FreelanceRepository freelanceRepository;

    @Mock
    private ClientMapper clientMapper;

    @Mock
    private PipelineTemplateRepository pipelineTemplateRepository;

    @Mock
    private ContactRepository contactRepository;

    @InjectMocks
    private ClientService clientService;

    private Client testClient;
    private ClientDto testClientDto;
    private Freelance testFreelance;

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
        testClient.setAddress("123 Test St");
        testClient.setCity("Test City");
        testClient.setDomain("Technology");
        testClient.setIsFinal(true);
        testClient.setNotes("Test notes");
        testClient.setFreelance(testFreelance);

        testClientDto = new ClientDto();
        testClientDto.setId(1L);
        testClientDto.setCompanyName("Test Company");
        testClientDto.setAddress("123 Test St");
        testClientDto.setCity("Test City");
        testClientDto.setDomain("Technology");
        testClientDto.setIsFinal(true);
        testClientDto.setNotes("Test notes");
        testClientDto.setFreelanceId(1L);
    }

    @Test
    void findById_WithExistingId_ShouldReturnClient() {
        // Given
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(clientMapper.toDto(testClient)).thenReturn(testClientDto);

        // When
        ClientDto result = clientService.findById(1L);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getCompanyName()).isEqualTo("Test Company");
        verify(clientRepository).findById(1L);
        verify(clientMapper).toDto(testClient);
    }

    @Test
    void findById_WithNonExistentId_ShouldThrowException() {
        // Given
        when(clientRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> clientService.findById(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Client not found with id: 999");

        verify(clientRepository).findById(999L);
        verify(clientMapper, never()).toDto(any());
    }

    @Test
    void create_WithValidData_ShouldCreateAndReturnClient() {
        // Given
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientMapper.toEntity(testClientDto)).thenReturn(testClient);
        when(clientRepository.save(testClient)).thenReturn(testClient);
        when(clientMapper.toDto(testClient)).thenReturn(testClientDto);

        // When
        ClientDto result = clientService.create(testClientDto);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getCompanyName()).isEqualTo("Test Company");
        verify(freelanceRepository).findById(1L);
        verify(clientMapper).toEntity(testClientDto);
        verify(clientRepository).save(testClient);
        verify(clientMapper).toDto(testClient);
    }

    @Test
    void create_WithNonExistentFreelance_ShouldThrowException() {
        // Given
        when(freelanceRepository.findById(1L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> clientService.create(testClientDto))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Freelance not found with id: 1");

        verify(freelanceRepository).findById(1L);
        verify(clientRepository, never()).save(any());
    }

    @Test
    void update_WithValidData_ShouldUpdateAndReturnClient() {
        // Given
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        when(clientRepository.saveAndFlush(testClient)).thenReturn(testClient);
        when(clientMapper.toDto(testClient)).thenReturn(testClientDto);

        testClientDto.setCompanyName("Updated Company");

        // When
        ClientDto result = clientService.update(1L, testClientDto);

        // Then
        assertThat(result).isNotNull();
        verify(clientRepository).findById(1L);
        verify(clientRepository).saveAndFlush(testClient);
        verify(clientMapper).toDto(testClient);
    }

    @Test
    void update_WithNonExistentId_ShouldThrowException() {
        // Given
        when(clientRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> clientService.update(999L, testClientDto))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Client not found with id: 999");

        verify(clientRepository).findById(999L);
        verify(clientRepository, never()).save(any());
    }

    @Test
    void delete_WithExistingId_ShouldDeleteClient() {
        // Given
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        doNothing().when(clientRepository).delete(testClient);

        // When
        clientService.delete(1L);

        // Then
        verify(clientRepository, org.mockito.Mockito.times(2)).findById(1L);
        verify(clientRepository).delete(testClient);
        // Its pipeline templates are kept, for anyone.
        verify(pipelineTemplateRepository).detachClient(1L);
    }

    @Test
    void delete_WithNonExistentId_ShouldThrowException() {
        // Given
        when(clientRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> clientService.delete(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Client not found with id: 999");

        verify(clientRepository).findById(999L);
        verify(clientRepository, never()).delete(any());
    }

    @Test
    void findByFreelanceId_ShouldReturnClientList() {
        // Given
        List<Client> clients = Arrays.asList(testClient);
        when(clientRepository.findByFreelanceId(1L)).thenReturn(clients);
        when(clientMapper.toDto(testClient)).thenReturn(testClientDto);

        // When
        List<ClientDto> result = clientService.findByFreelanceId(1L);

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getCompanyName()).isEqualTo("Test Company");
        verify(clientRepository).findByFreelanceId(1L);
        verify(clientMapper).toDto(testClient);
    }

    @Test
    void resolveSirenNormalizesSirenSiretAndInvalidInputs() {
        assertThat(ClientService.resolveSiren("552 100 554", null)).isEqualTo("552100554");
        assertThat(ClientService.resolveSiren("552 100 554 00018", null)).isEqualTo("552100554");
        assertThat(ClientService.resolveSiren("123", "552 100 554 00018")).isEqualTo("552100554");
        assertThat(ClientService.resolveSiren(null, "12345")).isNull();
        assertThat(ClientService.resolveSiren(null, null)).isNull();
    }

    @Test
    void createAndUpdateHandleOptimisticLockFreelanceChangeAndReviewMigration() {
        NetworkReviewService reviews = org.mockito.Mockito.mock(NetworkReviewService.class);
        clientService.setNetworkReviewService(reviews);

        // create with siren triggers migration; without siren does not
        testClient.setSiren("55210055400018");
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(clientMapper.toEntity(testClientDto)).thenReturn(testClient);
        when(clientRepository.save(testClient)).thenReturn(testClient);
        when(clientMapper.toDto(testClient)).thenReturn(testClientDto);
        clientService.create(testClientDto);
        assertThat(testClient.getSiren()).isEqualTo("552100554");
        verify(reviews).migrateNameKeyToSiren(testClient);

        // update: version mismatch throws optimistic locking failure
        testClient.setVersion(3L);
        testClientDto.setVersion(2L);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(testClient));
        assertThatThrownBy(() -> clientService.update(1L, testClientDto))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // update: matching version + freelance change (missing throws, present updates) + siren changed triggers migration
        testClientDto.setVersion(3L);
        testClientDto.setFreelanceId(2L);
        when(freelanceRepository.findById(2L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> clientService.update(1L, testClientDto))
            .isInstanceOf(ResourceNotFoundException.class);

        Freelance other = new Freelance();
        other.setId(2L);
        when(freelanceRepository.findById(2L)).thenReturn(Optional.of(other));
        org.mockito.Mockito.doAnswer(inv -> {
            testClient.setSiren("732829320");
            return null;
        }).when(clientMapper).updateEntity(testClientDto, testClient);
        when(clientRepository.saveAndFlush(testClient)).thenReturn(testClient);
        clientService.update(1L, testClientDto);
        assertThat(testClient.getFreelance()).isSameAs(other);
        verify(reviews, org.mockito.Mockito.times(2)).migrateNameKeyToSiren(testClient);

        // update with unchanged siren does not migrate again
        clientService.update(1L, testClientDto);
        verify(reviews, org.mockito.Mockito.times(2)).migrateNameKeyToSiren(testClient);
    }

    @Test
    void deleteAndDeleteAllEnforceInUseChecksAndCleanContactReferences() {
        InvoiceRepository invoices = org.mockito.Mockito.mock(InvoiceRepository.class);
        QuoteRepository quotes = org.mockito.Mockito.mock(QuoteRepository.class);
        ContactService contactService = org.mockito.Mockito.mock(ContactService.class);
        clientService.setDocumentRepositories(invoices, quotes);

        // Direct project blocks delete
        Client withProj = new Client();
        withProj.setId(10L);
        withProj.setProjects(List.of(new Project()));
        when(clientRepository.findById(10L)).thenReturn(Optional.of(withProj));
        assertThatThrownBy(() -> clientService.delete(10L)).isInstanceOf(ResourceInUseException.class);

        // Middleman project blocks delete
        Client withMid = new Client();
        withMid.setId(11L);
        withMid.setMiddlemanProjects(List.of(new Project()));
        when(clientRepository.findById(11L)).thenReturn(Optional.of(withMid));
        assertThatThrownBy(() -> clientService.delete(11L)).isInstanceOf(ResourceInUseException.class);

        // Invoice or quote blocks delete
        Client withInv = new Client();
        withInv.setId(12L);
        when(clientRepository.findById(12L)).thenReturn(Optional.of(withInv));
        when(invoices.existsByClientId(12L)).thenReturn(true);
        assertThatThrownBy(() -> clientService.delete(12L)).isInstanceOf(ResourceInUseException.class);

        Client withQuote = new Client();
        withQuote.setId(13L);
        when(clientRepository.findById(13L)).thenReturn(Optional.of(withQuote));
        when(invoices.existsByClientId(13L)).thenReturn(false);
        when(quotes.existsByClientId(13L)).thenReturn(true);
        assertThatThrownBy(() -> clientService.delete(13L)).isInstanceOf(ResourceInUseException.class);

        // Delete with contacts (contactService == null then non-null) and bulk deleteAll
        Contact c = new Contact();
        c.setId(50L);
        Client clean1 = new Client();
        clean1.setId(14L);
        clean1.setContacts(List.of(c));
        when(clientRepository.findById(14L)).thenReturn(Optional.of(clean1));
        when(invoices.existsByClientId(14L)).thenReturn(false);
        when(quotes.existsByClientId(14L)).thenReturn(false);
        clientService.delete(14L);
        verify(contactRepository).clearManager(List.of(50L));

        clientService.setContactService(contactService);
        when(invoices.findClientIdsWithInvoices(any())).thenReturn(List.of(12L));
        when(quotes.findClientIdsWithQuotes(any())).thenReturn(List.of());
        when(clientRepository.findById(99L)).thenReturn(Optional.empty());
        BulkDeleteResult res = clientService.deleteAll(List.of(10L, 12L, 14L, 99L, 14L));
        assertThat(res.deleted()).isEqualTo(1);
        assertThat(res.kept()).isEqualTo(3);
        verify(contactService).cleanupContactReferences(List.of(50L));
    }

}
