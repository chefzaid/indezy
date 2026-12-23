package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.OfferCommuteDto;
import dev.swirlit.indezy.dto.OpportunityMapDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferSpecifications;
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
                    opportunities.add(new Opportunity(
                        project.getId(),
                        project.getRole(),
                        project.getClient() == null ? null : project.getClient().getCompanyName(),
                        project.getMiddleman() == null ? null : project.getMiddleman().getCompanyName(),
                        project.getStatus(),
                        project.getWorkMode(),
                        project.getPricingKind() == null ? OfferPricingKind.REGIE : project.getPricingKind(),
                        project.getDailyRate(),
                        project.getFixedBudget(),
                        project.getSeason() == null ? null : project.getSeason().getId(),
                        project.getSeason() == null ? null : project.getSeason().getName(),
                        CommuteService.destination(project)
                    ));
                }
            }
            return new Board(CommuteService.address(freelance.getAddress(), freelance.getCity()), opportunities);
        });
        Optional<GeoLocator.Place> homePlace = board.origin().isBlank() ? Optional.empty() :
            locate(board.origin(), new HashMap<>());
        OpportunityMapDto.Point home = homePlace.map(place -> new OpportunityMapDto.Point(place.latitude(), place.longitude())).orElse(null);
        boolean homeIdf = homePlace.map(CommuteService::ileDeFrance).orElse(false);
        JobOfferSpecifications.Origin origin = homePlace.map(p -> new JobOfferSpecifications.Origin(p.latitude(), p.longitude())).orElse(null);

        Map<String, Optional<GeoLocator.Place>> located = new HashMap<>();
        List<OpportunityMapDto.Pin> pins = new ArrayList<>();
        int unplaced = 0;
        for (Opportunity opportunity : board.opportunities()) {
            Optional<GeoLocator.Place> place = opportunity.destination().isBlank() ? Optional.empty() : locate(opportunity.destination(), located);
            if (place.isEmpty()) {
                unplaced++;
                continue;
            }
            GeoLocator.Place dest = place.get();
            Integer driveMinutes = null;
            Integer transitMinutes = null;
            if (origin != null) {
                double straightKm = Math.sqrt(JobOfferSpecifications.squaredDistanceKm(origin, dest.latitude(), dest.longitude()));
                OfferCommuteDto est = CommuteService.offerCommute(straightKm, dest.departmentCode(), homeIdf);
                driveMinutes = est.carRushMinutes();
                transitMinutes = est.transitRushMinutes();
            }
            pins.add(new OpportunityMapDto.Pin(
                opportunity.id(), opportunity.role(), opportunity.clientName(), opportunity.middlemanName(),
                opportunity.status(), opportunity.workMode(), opportunity.pricingKind(),
                opportunity.dailyRate(), opportunity.fixedBudget(),
                opportunity.seasonId(), opportunity.seasonName(),
                opportunity.destination(), dest.latitude(), dest.longitude(),
                driveMinutes, transitMinutes
            ));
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

    private record Opportunity(
        Long id,
        String role,
        String clientName,
        String middlemanName,
        ProjectStatus status,
        WorkMode workMode,
        OfferPricingKind pricingKind,
        Integer dailyRate,
        Integer fixedBudget,
        Long seasonId,
        String seasonName,
        String destination
    ) {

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
