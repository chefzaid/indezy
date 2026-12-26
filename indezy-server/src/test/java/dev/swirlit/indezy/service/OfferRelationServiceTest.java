package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferRelationDto;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OfferRelationServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 22);

    private static Client company(String name) {
        Client client = new Client();
        client.setCompanyName(name);
        return client;
    }

    private static Project mission(ProjectStatus status, Client client, Client esn, Integer clauseMonths, LocalDate start, Integer months) {
        Project project = new Project();
        project.setStatus(status);
        project.setClient(client);
        project.setMiddleman(esn);
        project.setNonSolicitationMonths(clauseMonths);
        project.setStartDate(start);
        project.setDurationInMonths(months);
        return project;
    }

    @Test
    void marksThePublishersWorkedWithAndTheEndClientsAClauseCovers() {
        Map<String, OfferRelationDto> relations = OfferRelationService.of(List.of(
            // Through Conseil X for Airbus, 12 months of clause after its end on 2026-08-31: until 2027-08-31.
            mission(ProjectStatus.WON, company("Airbus"), company("Conseil X"), 12, LocalDate.of(2026, 3, 1), 6),
            // An older clause, run out.
            mission(ProjectStatus.WON, company("Thales"), company("Alten"), 3, LocalDate.of(2025, 1, 1), 3),
            // Only an opportunity: not worked with.
            mission(ProjectStatus.INTERVIEW, company("Safran"), company("Capgemini"), 12, null, null)), TODAY);

        assertThat(relations.get("conseil x")).isEqualTo(new OfferRelationDto(true, null, null));
        assertThat(relations.get("airbus")).isEqualTo(new OfferRelationDto(true, "Conseil X", LocalDate.of(2027, 8, 31)));
        assertThat(relations.get("thales")).isEqualTo(new OfferRelationDto(true, null, null));
        assertThat(relations).doesNotContainKeys("safran", "capgemini");
    }

    @Test
    void keepsTheClauseRunningLongestAnOpenEndedOneAbove() {
        Map<String, OfferRelationDto> relations = OfferRelationService.of(List.of(
            mission(ProjectStatus.WON, company("Airbus"), company("Conseil X"), 12, LocalDate.of(2026, 3, 1), 6),
            mission(ProjectStatus.WON, company("Airbus"), company("Conseil Y"), 6, LocalDate.of(2026, 10, 1), null)), TODAY);
        assertThat(relations.get("airbus")).isEqualTo(new OfferRelationDto(true, "Conseil Y", null));
    }

    @Test
    void marksThePublishersThatNeverAnswered() {
        Map<String, OfferRelationDto> relations = new java.util.HashMap<>(Map.of("conseil x", new OfferRelationDto(true, null, null)));
        OfferRelationService.withUnanswered(relations, Map.of("Conseil X", 4, "Conseil Muet", 3));
        assertThat(relations.get("conseil x")).isEqualTo(new OfferRelationDto(true, null, null, 4));
        assertThat(relations.get("conseil muet")).isEqualTo(new OfferRelationDto(false, null, null, 3));
    }

    @Test
    void guessesTheEndClientAnOfferNames() {
        dev.swirlit.indezy.model.JobOffer offer = new dev.swirlit.indezy.model.JobOffer();
        offer.setTitle("Lead Java H/F");
        offer.setCompany("Conseil X");
        offer.setDescription("Pour notre client la Société Générale, au sein de la DSI, mission Kafka.");
        List<String> endClients = List.of("Société Générale", "Airbus", "SG");

        assertThat(OfferRelationService.guessEndClient(offer, endClients)).isEqualTo("Société Générale");
        // A name inside another word is no mention; the publisher itself is not its own end client.
        offer.setDescription("Mission chez Airbusiness, en direct avec Conseil X.");
        assertThat(OfferRelationService.guessEndClient(offer, List.of("Airbus", "Conseil X"))).isNull();
        assertThat(OfferRelationService.guessEndClient(offer, List.of())).isNull();
    }

    @Test
    void addsTheGuessToWhatElseRelatesThePublisher() {
        dev.swirlit.indezy.model.JobOffer offer = new dev.swirlit.indezy.model.JobOffer();
        offer.setCompany("Conseil X");
        offer.setDescription("Client final : Airbus.");
        assertThat(OfferSearchService.relation(Map.of(), offer, List.of("Airbus"))).isEqualTo(new OfferRelationDto(false, null, null, null, "Airbus"));
        assertThat(OfferSearchService.relation(Map.of("conseil x", new OfferRelationDto(true, null, null)), offer, List.of("Airbus")))
            .isEqualTo(new OfferRelationDto(true, null, null, null, "Airbus"));
        assertThat(OfferSearchService.relation(Map.of(), offer, List.of())).isNull();
    }

    @Test
    void loadsEndClientsServiceRelationsHandlesArchivedDotsAndPrecomputedKeys() {
        dev.swirlit.indezy.repository.ProjectRepository projectRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ProjectRepository.class);
        dev.swirlit.indezy.repository.ContactInteractionRepository interactionRepo =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ContactInteractionRepository.class);
        dev.swirlit.indezy.repository.ClientRepository clientRepo = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.ClientRepository.class);
        OfferRelationService svc = new OfferRelationService(projectRepo, interactionRepo, clientRepo);

        org.mockito.Mockito.when(clientRepo.finalCompanyNames(1L)).thenReturn(List.of("SG", "Airbus", "Société Générale", " "));
        org.mockito.Mockito.when(projectRepo.endClientNames(1L)).thenReturn(List.of("Airbus", "Thales"));
        List<String> endClients = svc.endClients(1L);
        assertThat(endClients.get(0)).isEqualTo("Société Générale");
        assertThat(endClients).containsExactlyInAnyOrder("Société Générale", "Airbus", "Thales");

        Project archived = mission(ProjectStatus.WON, company("ArchivedCo"), company("ESN1"), 6, LocalDate.of(2026, 6, 1), 6);
        archived.setArchivedAt(java.time.LocalDateTime.now());
        Project archivedLonger = mission(ProjectStatus.WON, company("ArchivedCo"), company("ESN1B"), 12, LocalDate.of(2026, 6, 1), 6);
        archivedLonger.setArchivedAt(java.time.LocalDateTime.now());
        Project noClause = mission(ProjectStatus.WON, company("DirectCo"), null, null, null, null);
        Project shorter = mission(ProjectStatus.WON, company("Airbus"), company("ESN2"), 3, LocalDate.of(2026, 10, 1), 2);
        Project longer = mission(ProjectStatus.WON, company("Airbus"), company("ESN3"), 12, LocalDate.of(2026, 10, 1), 6);
        org.mockito.Mockito.when(projectRepo.findByFreelanceIdAndStatus(1L, ProjectStatus.WON))
            .thenReturn(List.of(archived, archivedLonger, noClause, shorter, longer));
        org.mockito.Mockito.when(interactionRepo.findByContactFreelanceIdOrderByContactIdAscOccurredOnDescIdDesc(1L)).thenReturn(List.of());

        Map<String, OfferRelationDto> result = svc.of(1L, TODAY);
        assertThat(result).containsKeys("directco", "airbus");
        assertThat(result.get("airbus").clauseEsn()).isEqualTo("ESN3");
        assertThat(result.get("archivedco").workedWith()).isFalse();
        assertThat(result.get("archivedco").clauseEsn()).isEqualTo("ESN1B");

        // Trailing dots stripped at sentence end, preserved inside ".NET"
        dev.swirlit.indezy.model.JobOffer offer = new dev.swirlit.indezy.model.JobOffer();
        offer.setCompany("ESN X");
        offer.setTitle(".NET Engineer");
        offer.setDescription("Mission chez Airbus... très vite.");
        assertThat(OfferRelationService.guessEndClient(offer, List.of("Airbus"))).isEqualTo("Airbus");

        // Blank unanswered company ignored
        Map<String, OfferRelationDto> map = new java.util.HashMap<>();
        OfferRelationService.withUnanswered(map, Map.of("   ", 2));
        assertThat(map).isEmpty();
    }

    @Test
    void handlesPrecomputedCompanyKeyNullClientsAndClauseOrderingEdgeCases() {
        dev.swirlit.indezy.model.JobOffer offer = new dev.swirlit.indezy.model.JobOffer();
        offer.setCompany("Airbus");
        org.springframework.test.util.ReflectionTestUtils.setField(offer, "companyKey", null);
        offer.setTitle("Mission Airbus et Thales");
        // Null companyKey falls back to companyKeyOf(company), blank end-client ignored, Thales matches.
        assertThat(OfferRelationService.guessEndClient(offer, List.of("   ", "Airbus", "Thales"))).isEqualTo("Thales");

        // Null client with middleman, blank client name, open-ended clause not overwritten by dated,
        // and longer dated clause not overwritten by shorter dated clause.
        Map<String, OfferRelationDto> relations = OfferRelationService.of(List.of(
            mission(ProjectStatus.WON, null, company("OnlyEsn"), 12, LocalDate.of(2026, 6, 1), 6),
            mission(ProjectStatus.WON, company("   "), company("BlankClientEsn"), 12, LocalDate.of(2026, 6, 1), 6),
            mission(ProjectStatus.WON, company("OpenCo"), company("OpenEsn"), 6, LocalDate.of(2026, 10, 1), null),
            mission(ProjectStatus.WON, company("OpenCo"), company("DatedEsn"), 12, LocalDate.of(2026, 10, 1), 6),
            mission(ProjectStatus.WON, company("DatedCo"), company("LongEsn"), 18, LocalDate.of(2026, 10, 1), 6),
            mission(ProjectStatus.WON, company("DatedCo"), company("ShortEsn"), 3, LocalDate.of(2026, 10, 1), 2)
        ), TODAY);

        assertThat(relations).containsKeys("onlyesn", "blankclientesn");
        assertThat(relations.get("openco").clauseEsn()).isEqualTo("OpenEsn");
        assertThat(relations.get("openco").clauseUntil()).isNull();
        assertThat(relations.get("datedco").clauseEsn()).isEqualTo("LongEsn");
    }
}
