package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.BulkDeleteResult;
import dev.swirlit.indezy.dto.ClientDto;
import dev.swirlit.indezy.exception.ResourceInUseException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.ClientMapper;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.InvoiceRepository;
import dev.swirlit.indezy.repository.PipelineTemplateRepository;
import dev.swirlit.indezy.repository.QuoteRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ClientService {

    private static final String CLIENT_NOT_FOUND = "Client not found with id: ";

    private final ClientRepository clientRepository;
    private final FreelanceRepository freelanceRepository;
    private final ClientMapper clientMapper;
    private final PipelineTemplateRepository pipelineTemplateRepository;
    private final ContactRepository contactRepository;
    private InvoiceRepository invoiceRepository;
    private QuoteRepository quoteRepository;
    private dev.swirlit.indezy.repository.ProjectRepository projectRepository;
    private ContactService contactService;
    private NetworkReviewService networkReviewService;
    private dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository externalSnapshots;
    private dev.swirlit.indezy.repository.NetworkReviewRepository networkReviews;

    @Autowired(required = false)
    void setProjectRepository(dev.swirlit.indezy.repository.ProjectRepository repo) {
        this.projectRepository = repo;
    }

    @Autowired(required = false)
    void setNetworkReviewService(NetworkReviewService service) {
        this.networkReviewService = service;
    }

    @Autowired(required = false)
    void setNetworkReviewRepository(dev.swirlit.indezy.repository.NetworkReviewRepository repo) {
        this.networkReviews = repo;
    }

    @Autowired(required = false)
    void setExternalSnapshots(dev.swirlit.indezy.repository.ExternalCompanySnapshotRepository repo) {
        this.externalSnapshots = repo;
    }

    /** Derives a clean 9-digit SIREN from {@code siren} or a 14-digit {@code siret}; null if neither yields 9 digits. */
    public static String resolveSiren(String siren, String siret) {
        String cleanSiren = siren == null ? "" : siren.replaceAll("\\D", "");
        if (cleanSiren.length() == 9) {
            return cleanSiren;
        }
        if (cleanSiren.length() == 14) {
            return cleanSiren.substring(0, 9);
        }
        String cleanSiret = siret == null ? "" : siret.replaceAll("\\D", "");
        return cleanSiret.length() == 14 ? cleanSiret.substring(0, 9) : null;
    }

    @Autowired(required = false)
    void setDocumentRepositories(InvoiceRepository invoices, QuoteRepository quotes) {
        this.invoiceRepository = invoices;
        this.quoteRepository = quotes;
    }

    @Autowired(required = false)
    void setContactService(ContactService contacts) {
        this.contactService = contacts;
    }

    @Transactional(readOnly = true)
    public ClientDto findById(Long id) {
        log.debug("Finding client by id: {}", id);
        Client client = clientRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(CLIENT_NOT_FOUND + id));
        return clientMapper.toDto(client);
    }

    public ClientDto create(ClientDto clientDto) {
        log.debug("Creating new client");
        
        // Validate freelance exists
        Freelance freelance = freelanceRepository.findById(clientDto.getFreelanceId())
            .orElseThrow(() -> new ResourceNotFoundException("Freelance not found with id: " + clientDto.getFreelanceId()));
        
        Client client = clientMapper.toEntity(clientDto);
        client.setId(null); // Ensure ID is null for creation
        client.setFreelance(freelance);
        normalizeSiren(client);

        Client savedClient = clientRepository.save(client);
        log.debug("Created client with id: {}", savedClient.getId());
        if (networkReviewService != null && savedClient.getSiren() != null) {
            networkReviewService.migrateNameKeyToSiren(savedClient);
        }

        return clientMapper.toDto(savedClient);
    }

    public ClientDto update(Long id, ClientDto clientDto) {
        log.debug("Updating client with id: {}", id);

        Client existingClient = clientRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(CLIENT_NOT_FOUND + id));

        // Saved from a version changed meanwhile (the same record edited in another tab): refused, not overwritten.

        if (clientDto.getVersion() != null && !clientDto.getVersion().equals(existingClient.getVersion())) {

            throw new ObjectOptimisticLockingFailureException(Client.class, id);

        }

        // Validate freelance exists if changed
        if (!existingClient.getFreelance().getId().equals(clientDto.getFreelanceId())) {
            Freelance freelance = freelanceRepository.findById(clientDto.getFreelanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Freelance not found with id: " + clientDto.getFreelanceId()));
            existingClient.setFreelance(freelance);
        }

        String previousSiren = resolveSiren(existingClient.getSiren(), existingClient.getSiret());
        clientMapper.updateEntity(clientDto, existingClient);
        normalizeSiren(existingClient);

        // Flushed, the answer carries the new version for the next change.

        Client updatedClient = clientRepository.saveAndFlush(existingClient);
        String nextSiren = resolveSiren(updatedClient.getSiren(), updatedClient.getSiret());
        if (networkReviewService != null && nextSiren != null && !nextSiren.equals(previousSiren)) {
            networkReviewService.migrateNameKeyToSiren(updatedClient);
        }
        log.debug("Updated client with id: {}", updatedClient.getId());

        return clientMapper.toDto(updatedClient);
    }

    private static void normalizeSiren(Client client) {
        String derived = resolveSiren(client.getSiren(), client.getSiret());
        if (derived != null) {
            client.setSiren(derived);
        }
    }

    public void delete(Long id) {
        delete(id, null);
    }

    public void delete(Long id, Long version) {
        log.debug("Deleting client with id: {}", id);

        Client client = clientRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(CLIENT_NOT_FOUND + id));
        OptimisticLocks.check(client, version);

        // The JPA mapping cascades removals to projects; refuse instead of silently deleting
        // every mission delivered for (or intermediated by) this client. Contacts still go with it.
        if (hasProjects(client)) {
            throw new ResourceInUseException(String.format(ErrorMessages.CLIENT_HAS_PROJECTS, id));
        }
        if (hasFinancialDocuments(client)) {
            throw new ResourceInUseException(String.format(ErrorMessages.CLIENT_HAS_DOCUMENTS, id));
        }
        remove(client);
    }

    /** Deletes the clients of {@code ids} that no mission or billing document depends on, and keeps the others. */
    public BulkDeleteResult deleteAll(List<Long> ids) {
        Set<Long> uniqueIds = new LinkedHashSet<>(ids);
        if (uniqueIds.isEmpty()) {
            return new BulkDeleteResult(0, 0);
        }
        Set<Long> blockedByFinancialDocs = new java.util.HashSet<>();
        if (invoiceRepository != null) {
            List<Long> invoiced = invoiceRepository.findClientIdsWithInvoices(uniqueIds);
            if (invoiced != null) {
                blockedByFinancialDocs.addAll(invoiced);
            }
        }
        if (quoteRepository != null) {
            List<Long> quoted = quoteRepository.findClientIdsWithQuotes(uniqueIds);
            if (quoted != null) {
                blockedByFinancialDocs.addAll(quoted);
            }
        }
        if (projectRepository != null) {
            List<Long> primaryProjects = projectRepository.findClientIdsWithPrimaryProjects(uniqueIds);
            if (primaryProjects != null) {
                blockedByFinancialDocs.addAll(primaryProjects);
            }
            List<Long> middlemanProjects = projectRepository.findClientIdsWithMiddlemanProjects(uniqueIds);
            if (middlemanProjects != null) {
                blockedByFinancialDocs.addAll(middlemanProjects);
            }
        }
        List<Long> candidateIds = uniqueIds.stream()
            .filter(id -> !blockedByFinancialDocs.contains(id))
            .toList();
        List<Client> loaded = candidateIds.isEmpty() ? List.of() : clientRepository.findAllById(candidateIds);
        if (loaded.isEmpty() && !candidateIds.isEmpty()) {
            loaded = candidateIds.stream()
                .map(clientRepository::findById)
                .flatMap(java.util.Optional::stream)
                .toList();
        }
        List<Client> eligible = loaded.stream()
            .filter(client -> projectRepository != null || !hasProjects(client))
            .toList();
        int deleted = eligible.size();
        if (!eligible.isEmpty()) {
            List<Long> eligibleIds = eligible.stream().map(Client::getId).toList();
            List<Long> contactIds = contactRepository.findIdsByClientIdIn(eligibleIds);
            if (contactIds == null || contactIds.isEmpty()) {
                contactIds = eligible.stream()
                    .flatMap(client -> client.getContacts().stream())
                    .map(Contact::getId)
                    .toList();
            }
            if (!contactIds.isEmpty()) {
                ContactService contacts = this.contactService;
                if (contacts != null) {
                    contacts.cleanupContactReferences(contactIds);
                }
                contactRepository.clearManager(contactIds);
            }
            if (externalSnapshots != null) {
                externalSnapshots.deleteByClientIdIn(eligibleIds);
            }
            if (networkReviews != null) {
                networkReviews.clearClients(eligibleIds);
            }
            pipelineTemplateRepository.detachClients(eligibleIds);
            List<Client> toDelete = clientRepository.findAllById(eligibleIds);
            clientRepository.deleteAll(toDelete.isEmpty() ? eligible : toDelete);
        }
        log.info("Bulk deleted {} of {} clients", deleted, uniqueIds.size());
        return new BulkDeleteResult(deleted, uniqueIds.size() - deleted);
    }

    private static boolean hasProjects(Client client) {
        return !client.getProjects().isEmpty() || !client.getMiddlemanProjects().isEmpty();
    }

    private boolean hasFinancialDocuments(Client client) {
        boolean hasInvoices = invoiceRepository != null && invoiceRepository.existsByClientId(client.getId());
        boolean hasQuotes = quoteRepository != null && quoteRepository.existsByClientId(client.getId());
        return hasInvoices || hasQuotes;
    }

    private void remove(Client client) {
        Long clientId = client.getId();
        // Its contacts go with it: clean their auxiliary references and detach anyone reporting to them.
        List<Long> contactIds = client.getContacts().stream().map(Contact::getId).toList();
        if (!contactIds.isEmpty()) {
            ContactService contacts = this.contactService;
            if (contacts != null) {
                contacts.cleanupContactReferences(contactIds);
            }
            contactRepository.clearManager(contactIds);
        }
        if (externalSnapshots != null) {
            externalSnapshots.deleteByClientId(clientId);
        }
        if (networkReviews != null) {
            networkReviews.clearClient(clientId);
        }
        pipelineTemplateRepository.detachClient(clientId);
        clientRepository.findById(clientId).ifPresentOrElse(clientRepository::delete, () -> clientRepository.delete(client));
        log.debug("Deleted client with id: {}", clientId);
    }

    @Transactional(readOnly = true)
    public List<ClientDto> findByFreelanceId(Long freelanceId) {
        log.debug("Finding clients by freelance id: {}", freelanceId);
        return clientRepository.findByFreelanceId(freelanceId)
            .stream()
            .map(clientMapper::toDto)
            .toList();
    }

}
