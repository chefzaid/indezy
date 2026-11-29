package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OpportunityMapDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.scraping.GeoLocator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Places the workspace's opportunities on a map (see docs/features.md#opportunity-map): the home address and each
 * opportunity still on the board at its place of work or its client's address, located by the national address search
 * as the commute estimate locates them (each address once, then kept).
 */
@Service
@RequiredArgsConstructor
public class OpportunityMapService {

    private final FreelanceRepository freelances;
    private final ProjectRepository projects;
    private final GeoLocator geoLocator;
    private final Transactions transactions;

    /** The map: the board read in a transaction, then each address located outside it (the address search takes seconds). */
    public OpportunityMapDto map(Long freelanceId) {
        Board board = transactions.read(() -> {
            Freelance freelance = freelances.findById(freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Freelance not found: " + freelanceId));
            List<Opportunity> opportunities = new ArrayList<>();
            for (Project project : projects.findByFreelanceId(freelanceId)) {
                if (project.getArchivedAt() == null) {
                    opportunities.add(new Opportunity(project.getId(), project.getRole(),
                        project.getClient() == null ? null : project.getClient().getCompanyName(), project.getStatus(), CommuteService.destination(project)));
                }
            }
            return new Board(CommuteService.address(freelance.getAddress(), freelance.getCity()), opportunities);
        });
        OpportunityMapDto.Point home = board.origin().isBlank() ? null :
            locate(board.origin(), new HashMap<>()).map(place -> new OpportunityMapDto.Point(place.latitude(), place.longitude())).orElse(null);
        Map<String, Optional<GeoLocator.Place>> located = new HashMap<>();
        List<OpportunityMapDto.Pin> pins = new ArrayList<>();
        int unplaced = 0;
        for (Opportunity opportunity : board.opportunities()) {
            Optional<GeoLocator.Place> place = opportunity.destination().isBlank() ? Optional.empty() : locate(opportunity.destination(), located);
            if (place.isEmpty()) {
                unplaced++;
                continue;
            }
            pins.add(new OpportunityMapDto.Pin(opportunity.id(), opportunity.role(), opportunity.clientName(), opportunity.status(),
                opportunity.destination(), place.get().latitude(), place.get().longitude()));
        }
        return new OpportunityMapDto(home, pins, unplaced);
    }

    /** What the map shows, read from the board; addresses are personal data, so no {@code toString} tells them. */
    private record Board(String origin, List<Opportunity> opportunities) {

        @Override
        public String toString() {
            return "Board[" + opportunities.size() + " opportunities]";
        }
    }

    private record Opportunity(Long id, String role, String clientName, dev.swirlit.indezy.model.enums.ProjectStatus status, String destination) {

        @Override
        public String toString() {
            return "Opportunity[" + id + "]";
        }
    }

    /** An address's place, asked once per map; none when the address search is not set up. */
    private Optional<GeoLocator.Place> locate(String address, Map<String, Optional<GeoLocator.Place>> located) {
        if (!geoLocator.canLocate()) {
            return Optional.empty();
        }
        return located.computeIfAbsent(address, geoLocator::locateAddress);
    }
}
