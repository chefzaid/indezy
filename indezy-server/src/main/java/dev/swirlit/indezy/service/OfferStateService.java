package dev.swirlit.indezy.service;

import dev.swirlit.indezy.config.RetriedOnConflict;
import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.OfferStateDto;
import dev.swirlit.indezy.dto.OfferStateExportDto;
import dev.swirlit.indezy.dto.OfferStateUpdateRequest;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.JobOfferState;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What a workspace does with offers: save, hide, mark as seen. */
@Service
@Transactional
public class OfferStateService {

    private final JobOfferRepository offers;
    private final JobOfferStateRepository states;
    private final FreelanceRepository freelances;
    private final Clock clock;

    public OfferStateService(JobOfferRepository offers, JobOfferStateRepository states, FreelanceRepository freelances) {
        this(offers, states, freelances, Clock.systemUTC());
    }

    @Autowired
    OfferStateService(JobOfferRepository offers, JobOfferStateRepository states, FreelanceRepository freelances, Clock clock) {
        this.offers = offers;
        this.states = states;
        this.freelances = freelances;
        this.clock = clock;
    }

    /**
     * Saves, hides, marks seen or notes an offer, and its copies on other sites with it: they are one mission. Only the
     * fields the request names change, so a change refused because another one (opening the offer marks it seen) was saved
     * meanwhile is made again on top of it.
     */
    @RetriedOnConflict
    public OfferStateDto update(Long freelanceId, Long offerId, OfferStateUpdateRequest request) {
        List<JobOfferState> group = groupStates(freelanceId, offerId);
        for (JobOfferState state : group) {
            applyUpdate(state, request);
        }
        return OfferStateDto.merged(offerId, states.saveAllAndFlush(group).stream().map(OfferStateService::toDto).toList());
    }

    /**
     * Batched update of several offers (and their copy-group siblings) in one preload and flush:
     * skips offers no longer collected and preserves input order for those found.
     */
    @RetriedOnConflict
    public List<OfferStateDto> updateBatch(Long freelanceId, Collection<Long> offerIds, OfferStateUpdateRequest request) {
        if (offerIds == null || offerIds.isEmpty()) {
            return List.of();
        }
        List<Long> uniqueIds = offerIds.stream().distinct().toList();
        List<JobOffer> found = offers.findAllById(uniqueIds);
        if (found.isEmpty()) {
            return List.of();
        }
        Map<Long, JobOffer> byId = found.stream().collect(Collectors.toMap(JobOffer::getId, Function.identity()));
        Set<Long> groups = found.stream().map(JobOffer::getCopyGroup).filter(Objects::nonNull).collect(Collectors.toSet());
        List<JobOffer> siblings = groups.isEmpty() ? List.of() : offers.findByCopyGroupIn(groups);
        Map<Long, List<JobOffer>> byGroup = new HashMap<>();
        siblings.forEach(s -> {
            if (s.getCopyGroup() != null) {
                byGroup.computeIfAbsent(s.getCopyGroup(), k -> new ArrayList<>()).add(s);
            }
        });
        Set<Long> allOfferIds = new HashSet<>(byId.keySet());
        siblings.forEach(s -> allOfferIds.add(s.getId()));
        Map<Long, JobOfferState> stateByOfferId = states.findByFreelanceIdAndOfferIdIn(freelanceId, allOfferIds).stream()
            .collect(Collectors.toMap(s -> s.getOffer().getId(), Function.identity(), (a, b) -> a));
        Freelance freelance = null;
        List<JobOfferState> toSave = new ArrayList<>();
        Set<Long> touchedOfferIds = new HashSet<>();
        Map<Long, List<JobOfferState>> groupsByRequestedId = new java.util.LinkedHashMap<>();
        for (Long offerId : uniqueIds) {
            JobOffer offer = byId.get(offerId);
            if (offer == null) {
                continue;
            }
            List<JobOffer> cluster = new ArrayList<>();
            cluster.add(offer);
            if (offer.getCopyGroup() != null) {
                for (JobOffer sib : byGroup.getOrDefault(offer.getCopyGroup(), List.of())) {
                    if (!sib.getId().equals(offer.getId())) {
                        cluster.add(sib);
                    }
                }
            }
            List<JobOfferState> clusterStates = new ArrayList<>(cluster.size());
            for (JobOffer member : cluster) {
                JobOfferState state = stateByOfferId.get(member.getId());
                if (state == null) {
                    if (freelance == null) {
                        freelance = freelances.findById(freelanceId)
                            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, freelanceId)));
                    }
                    state = new JobOfferState();
                    state.setOffer(member);
                    state.setFreelance(freelance);
                    stateByOfferId.put(member.getId(), state);
                }
                if (touchedOfferIds.add(member.getId())) {
                    applyUpdate(state, request);
                    toSave.add(state);
                }
                clusterStates.add(state);
            }
            groupsByRequestedId.put(offerId, clusterStates);
        }
        Map<Long, OfferStateDto> savedDtos = states.saveAllAndFlush(toSave).stream()
            .collect(Collectors.toMap(s -> s.getOffer().getId(), OfferStateService::toDto, (a, b) -> a));
        List<OfferStateDto> result = new ArrayList<>(groupsByRequestedId.size());
        groupsByRequestedId.forEach((offerId, clusterStates) -> {
            List<OfferStateDto> dtos = clusterStates.stream()
                .map(s -> savedDtos.getOrDefault(s.getOffer().getId(), toDto(s)))
                .toList();
            result.add(OfferStateDto.merged(offerId, dtos));
        });
        return result;
    }

    private void applyUpdate(JobOfferState state, OfferStateUpdateRequest request) {
        if (request.saved() != null) {
            state.setSaved(request.saved());
        }
        if (request.hidden() != null) {
            state.setHidden(request.hidden());
        }
        if (Boolean.TRUE.equals(request.seen()) && state.getSeenAt() == null) {
            state.setSeenAt(clock.instant());
        } else if (Boolean.FALSE.equals(request.seen())) {
            state.setSeenAt(null);
        }
        if (request.note() != null) {
            state.setNote(request.note());
        }
    }

    /** The workspace's state of the offer, then of each of its copies, created (not yet saved) where it never acted. */
    public List<JobOfferState> groupStates(Long freelanceId, Long offerId) {
        JobOfferState first = stateOf(freelanceId, offerId);
        List<JobOffer> copies = offers.findCopyGroupOf(first.getOffer()).stream()
            .filter(copy -> !copy.getId().equals(offerId))
            .toList();
        List<JobOfferState> group = new ArrayList<>(1 + copies.size());
        group.add(first);
        if (copies.isEmpty()) {
            return group;
        }
        List<Long> copyIds = copies.stream().map(JobOffer::getId).toList();
        Map<Long, JobOfferState> existing = states.findByFreelanceIdAndOfferIdIn(freelanceId, copyIds).stream()
            .collect(Collectors.toMap(state -> state.getOffer().getId(), Function.identity(), (a, b) -> a));
        Freelance freelance = first.getFreelance();
        for (JobOffer copy : copies) {
            JobOfferState copyState = existing.get(copy.getId());
            if (copyState == null) {
                if (freelance == null) {
                    freelance = freelances.findById(freelanceId)
                        .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, freelanceId)));
                }
                copyState = new JobOfferState();
                copyState.setOffer(copy);
                copyState.setFreelance(freelance);
            }
            group.add(copyState);
        }
        return group;
    }

    /** The opportunity the workspace made of the offer's mission, by any of its copies. */
    @Transactional(readOnly = true)
    public Optional<Long> pipelineProject(Long freelanceId, Long offerId) {
        return pipelineProject(groupStates(freelanceId, offerId));
    }

    /**
     * Batched lookup of existing pipeline projects for a set of offers (including copy-group siblings):
     * maps each found offer id to its imported project id (empty when not imported yet); missing offer ids are omitted.
     */
    @Transactional(readOnly = true)
    public Map<Long, Optional<Long>> pipelineProjects(Long freelanceId, Collection<Long> offerIds) {
        if (offerIds == null || offerIds.isEmpty()) {
            return Map.of();
        }
        List<JobOffer> found = offers.findAllById(offerIds);
        if (found.isEmpty()) {
            return Map.of();
        }
        Set<Long> groups = found.stream().map(JobOffer::getCopyGroup).filter(Objects::nonNull).collect(Collectors.toSet());
        List<JobOffer> siblings = groups.isEmpty() ? List.of() : offers.findByCopyGroupIn(groups);
        Set<Long> allOfferIds = new HashSet<>();
        found.forEach(offer -> allOfferIds.add(offer.getId()));
        siblings.forEach(offer -> allOfferIds.add(offer.getId()));
        Map<Long, Long> importedByOffer = new HashMap<>();
        for (JobOfferState state : states.findByFreelanceIdAndOfferIdIn(freelanceId, allOfferIds)) {
            if (state.getImportedProject() != null && state.getOffer() != null) {
                importedByOffer.putIfAbsent(state.getOffer().getId(), state.getImportedProject().getId());
            }
        }
        Map<Long, Long> importedByGroup = new HashMap<>();
        for (JobOffer sibling : siblings) {
            Long projectId = importedByOffer.get(sibling.getId());
            if (projectId != null && sibling.getCopyGroup() != null) {
                importedByGroup.putIfAbsent(sibling.getCopyGroup(), projectId);
            }
        }
        Map<Long, Optional<Long>> result = new HashMap<>();
        for (JobOffer offer : found) {
            Long projectId = importedByOffer.get(offer.getId());
            if (projectId == null && offer.getCopyGroup() != null) {
                projectId = importedByGroup.get(offer.getCopyGroup());
            }
            result.put(offer.getId(), Optional.ofNullable(projectId));
        }
        return result;
    }

    static Optional<Long> pipelineProject(List<JobOfferState> group) {
        return group.stream().map(JobOfferState::getImportedProject).filter(Objects::nonNull).findFirst().map(Project::getId);
    }

    /** Every offer the workspace acted on, for the account data export. */
    @Transactional(readOnly = true)
    public List<OfferStateExportDto> export(Long freelanceId) {
        return states.findByFreelanceId(freelanceId).stream()
            .map(state -> new OfferStateExportDto(state.getOffer().getSite(), state.getOffer().getTitle(),
                state.getOffer().getCompany(), state.getOffer().getUrl(), state.isSaved(), state.isHidden(), state.getSeenAt(),
                state.getImportedProject() == null ? null : state.getImportedProject().getId(), state.getNote(), state.getApplication()))
            .toList();
    }

    /** The workspace's state of an offer, created (and not yet saved) when it never acted on it. */
    public JobOfferState stateOf(Long freelanceId, Long offerId) {
        return states.findByFreelanceIdAndOfferId(freelanceId, offerId).orElseGet(() -> {
            JobOffer offer = offers.findById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.OFFER_NOT_FOUND, offerId)));
            Freelance freelance = freelances.findById(freelanceId)
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, freelanceId)));
            JobOfferState created = new JobOfferState();
            created.setOffer(offer);
            created.setFreelance(freelance);
            return created;
        });
    }

    static OfferStateDto toDto(JobOfferState state) {
        return new OfferStateDto(state.getOffer().getId(), state.isSaved(), state.isHidden(), state.getSeenAt() != null,
            state.getImportedProject() == null ? null : state.getImportedProject().getId(), state.getNote(), state.getApplication());
    }
}
