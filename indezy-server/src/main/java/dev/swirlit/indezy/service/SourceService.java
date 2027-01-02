package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.SourceMapper;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class SourceService {

    private static final String SOURCE_NOT_FOUND = "Source not found with id: ";
    private static final String DUPLICATE_NAME = "A source with this name already exists";

    private final SourceRepository sourceRepository;
    private final ProjectRepository projectRepository;
    private final FreelanceRepository freelanceRepository;
    private final SourceMapper sourceMapper;

    @Transactional(readOnly = true)
    public SourceDto findById(Long id) {
        log.debug("Finding source by id: {}", id);
        Source source = sourceRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(SOURCE_NOT_FOUND + id));
        return sourceMapper.toDto(source);
    }

    public SourceDto create(SourceDto sourceDto) {
        log.debug("Creating new source");

        // Validate freelance exists
        Freelance freelance = freelanceRepository.findById(sourceDto.getFreelanceId())
            .orElseThrow(() -> new ResourceNotFoundException("Freelance not found with id: " + sourceDto.getFreelanceId()));
        requireUniqueName(freelance.getId(), sourceDto.getName(), null);

        Source source = sourceMapper.toEntity(sourceDto);
        source.setId(null); // Ensure ID is null for creation
        source.setName(sourceDto.getName().trim());
        source.setFreelance(freelance);

        Source savedSource = sourceRepository.save(source);
        log.debug("Created source with id: {}", savedSource.getId());

        return sourceMapper.toDto(savedSource);
    }

    public SourceDto update(Long id, SourceDto sourceDto) {
        log.debug("Updating source with id: {}", id);

        Source existingSource = sourceRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(SOURCE_NOT_FOUND + id));

        // Saved from a version changed meanwhile (the same record edited in another tab): refused, not overwritten.
        if (sourceDto.getVersion() != null && !sourceDto.getVersion().equals(existingSource.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Source.class, id);
        }

        // Validate freelance exists if changed
        Long ownerId = existingSource.getFreelance().getId();
        if (!ownerId.equals(sourceDto.getFreelanceId())) {
            Freelance freelance = freelanceRepository.findById(sourceDto.getFreelanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Freelance not found with id: " + sourceDto.getFreelanceId()));
            existingSource.setFreelance(freelance);
            ownerId = freelance.getId();
        }
        requireUniqueName(ownerId, sourceDto.getName(), id);

        sourceMapper.updateEntity(sourceDto, existingSource);
        existingSource.setName(sourceDto.getName().trim());

        // Flushed, the answer carries the new version for the next change.
        Source updatedSource = sourceRepository.saveAndFlush(existingSource);
        log.debug("Updated source with id: {}", updatedSource.getId());

        return sourceMapper.toDto(updatedSource);
    }

    public void delete(Long id) {
        delete(id, null);
    }

    public void delete(Long id, Long version) {
        log.debug("Deleting source with id: {}", id);

        Source source = sourceRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(SOURCE_NOT_FOUND + id));
        OptimisticLocks.check(source, version);

        // The source is optional on a project: keep the opportunities, just without their origin.
        projectRepository.clearSource(id);
        sourceRepository.delete(source);
        log.debug("Deleted source with id: {}", id);
    }

    /** Deletes several sources at once after detaching their opportunities. */
    public void deleteAll(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        List<Long> uniqueIds = ids.stream().distinct().toList();
        projectRepository.clearSources(uniqueIds);
        sourceRepository.deleteAllById(uniqueIds);
        log.debug("Bulk deleted {} sources", uniqueIds.size());
    }

    /**
     * Merges {@code sourceId} into {@code targetId}: reassigns every opportunity of {@code sourceId} to
     * {@code targetId}, deletes {@code sourceId}, and returns the updated target source.
     */
    public SourceDto merge(Long sourceId, Long targetId) {
        if (sourceId.equals(targetId)) {
            throw new IllegalArgumentException("Cannot merge a source into itself");
        }
        Source source = sourceRepository.findById(sourceId)
            .orElseThrow(() -> new ResourceNotFoundException(SOURCE_NOT_FOUND + sourceId));
        Source target = sourceRepository.findById(targetId)
            .orElseThrow(() -> new ResourceNotFoundException(SOURCE_NOT_FOUND + targetId));
        if (!source.getFreelance().getId().equals(target.getFreelance().getId())) {
            throw new IllegalArgumentException("Sources must belong to the same workspace");
        }

        projectRepository.reassignSource(sourceId, targetId);
        sourceRepository.deleteById(sourceId);
        sourceRepository.flush();
        Source reloaded = sourceRepository.findById(targetId)
            .orElseThrow(() -> new ResourceNotFoundException(SOURCE_NOT_FOUND + targetId));
        log.debug("Merged source {} into {}", sourceId, targetId);
        return sourceMapper.toDto(reloaded);
    }

    @Transactional(readOnly = true)
    public List<SourceDto> findByFreelanceId(Long freelanceId) {
        log.debug("Finding sources by freelance id: {}", freelanceId);
        return sourceRepository.findByFreelanceId(freelanceId)
            .stream()
            .map(sourceMapper::toDto)
            .toList();
    }

    private void requireUniqueName(Long freelanceId, String name, Long excludeId) {
        if (name == null || name.isBlank()) {
            return;
        }
        sourceRepository.findFirstByFreelanceIdAndNameIgnoreCase(freelanceId, name.trim())
            .filter(existing -> excludeId == null || !existing.getId().equals(excludeId))
            .ifPresent(existing -> {
                throw new InvalidStateException(DUPLICATE_NAME);
            });
    }

}
