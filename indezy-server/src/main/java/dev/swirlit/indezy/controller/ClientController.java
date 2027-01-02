package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.BulkDeleteRequest;
import dev.swirlit.indezy.dto.BulkDeleteResult;
import dev.swirlit.indezy.dto.ClientDto;
import dev.swirlit.indezy.dto.CompanyHealthDto;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ClientService;
import dev.swirlit.indezy.service.CompanyHealthService;
import dev.swirlit.indezy.service.CompanyScorecardService;
import dev.swirlit.indezy.service.EsnScorecardService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/clients")
@RequiredArgsConstructor
@org.springframework.validation.annotation.Validated
@Tag(name = "Clients", description = "Final clients and intermediaries (ESNs)")
public class ClientController {

    private final ClientService clientService;
    private final AccessGuard accessGuard;
    private final CompanyHealthService companyHealthService;
    private final CompanyScorecardService companyScorecardService;
    private final EsnScorecardService esnScorecardService;

    @Operation(summary = "List the clients of a workspace")
    @GetMapping("/by-freelance/{freelanceId}")
    public ResponseEntity<List<ClientDto>> getClientsByFreelanceId(@PathVariable Long freelanceId,
                                                                   @RequestParam(required = false) @jakarta.validation.constraints.Min(0) Integer page,
                                                                   @RequestParam(required = false) @jakarta.validation.constraints.Min(1)
                                                                   @jakarta.validation.constraints.Max(OptionalPagination.MAX_SIZE) Integer size) {
        accessGuard.requireFreelance(freelanceId);
        return OptionalPagination.slice(clientService.findByFreelanceId(freelanceId), page, size);
    }

    @Operation(summary = "Get a client")
    @GetMapping("/{id}")
    public ClientDto getClientById(@PathVariable Long id) {
        accessGuard.requireClient(id);
        return clientService.findById(id);
    }

    @Operation(summary = "Check a client is still in business",
        description = "Closed according to the public directory, or under insolvency proceedings according to BODACC")
    @GetMapping("/{id}/health")
    public CompanyHealthDto getClientHealth(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean refresh) {
        accessGuard.requireClient(id);
        ClientDto client = clientService.findById(id);
        return companyHealthService.check(ClientService.resolveSiren(client.getSiren(), client.getSiret()), refresh);
    }

    @Operation(summary = "How a client or an ESN dealt with the workspace",
        description = "From the workspace's own opportunities and exchanges: offer rate, process length, the ESN's margin, answer time")
    @GetMapping("/{id}/scorecard")
    public CompanyScorecardService.Scorecard getClientScorecard(@PathVariable Long id) {
        accessGuard.requireClient(id);
        return companyScorecardService.scorecard(id);
    }

    @Operation(summary = "How an ESN deals with freelancers across members",
        description = "Matched by its name; each figure once five freelancers or more back it; for the network's members")
    @GetMapping("/{id}/scorecard/members")
    public EsnScorecardService.Figures getMembersScorecard(@PathVariable Long id) {
        accessGuard.requireClient(id);
        return esnScorecardService.company(SecurityUtils.getCurrentUserId(), id);
    }

    @Operation(summary = "Create a client")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ClientDto> createClient(@Valid @RequestBody ClientDto clientDto) {
        clientDto.setFreelanceId(accessGuard.resolveFreelanceId(clientDto.getFreelanceId()));
        return new ResponseEntity<>(clientService.create(clientDto), HttpStatus.CREATED);
    }

    @Operation(summary = "Update a client")
    @PutMapping("/{id}")
    public ClientDto updateClient(@PathVariable Long id, @Valid @RequestBody ClientDto clientDto) {
        accessGuard.requireClient(id);
        clientDto.setFreelanceId(accessGuard.resolveFreelanceId(clientDto.getFreelanceId()));
        return clientService.update(id, clientDto);
    }

    @Operation(summary = "Delete a client", description = "Refused (409) while projects still reference it")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteClient(@PathVariable Long id, @RequestParam(required = false) Long version) {
        accessGuard.requireClient(id);
        if (version != null) {
            clientService.delete(id, version);
        } else {
            clientService.delete(id);
        }
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Delete several clients, keeping those still linked to missions")
    @PostMapping("/bulk-delete")
    public BulkDeleteResult deleteAll(@Valid @RequestBody BulkDeleteRequest request) {
        accessGuard.requireClients(request.ids());
        return clientService.deleteAll(request.ids());
    }
}
