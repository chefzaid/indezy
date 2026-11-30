package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SourceDto;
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

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class SourceService {

    private static final String SOURCE_NOT_FOUND = "Source not found with id: ";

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
        
        Source source = sourceMapper.toEntity(sourceDto);
        source.setId(null); // Ensure ID is null for creation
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
        if (!existingSource.getFreelance().getId().equals(sourceDto.getFreelanceId())) {
            Freelance freelance = freelanceRepository.findById(sourceDto.getFreelanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Freelance not found with id: " + sourceDto.getFreelanceId()));
            existingSource.setFreelance(freelance);
        }
        
        sourceMapper.updateEntity(sourceDto, existingSource);
        
        // Flushed, the answer carries the new version for the next change.
        
        Source updatedSource = sourceRepository.saveAndFlush(existingSource);
        log.debug("Updated source with id: {}", updatedSource.getId());
        
        return sourceMapper.toDto(updatedSource);
    }

    public void delete(Long id) {
        log.debug("Deleting source with id: {}", id);
        
        Source source = sourceRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(SOURCE_NOT_FOUND + id));

        // The source is optional on a project: keep the opportunities, just without their origin.
        projectRepository.clearSource(id);
        sourceRepository.delete(source);
        log.debug("Deleted source with id: {}", id);
    }

    @Transactional(readOnly = true)
    public List<SourceDto> findByFreelanceId(Long freelanceId) {
        log.debug("Finding sources by freelance id: {}", freelanceId);
        return sourceRepository.findByFreelanceId(freelanceId)
            .stream()
            .map(sourceMapper::toDto)
            .toList();
    }

}
