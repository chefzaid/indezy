package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.FreelanceDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.FreelanceMapper;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.repository.FreelanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class FreelanceService {

    private final FreelanceRepository freelanceRepository;
    private final FreelanceMapper freelanceMapper;

    @Transactional(readOnly = true)
    public FreelanceDto findById(Long id) {
        log.debug("Finding freelance by id: {}", id);
        Freelance freelance = freelanceRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, id)));
        FreelanceDto dto = freelanceMapper.toDto(freelance);
        freelanceRepository.findBilledDaysTarget(id).ifPresent(dto::setBilledDaysTarget);
        return dto;
    }

    public FreelanceDto update(Long id, FreelanceDto freelanceDto) {
        log.debug("Updating freelance with id: {}", id);
        
        Freelance existingFreelance = freelanceRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, id)));
        OptimisticLocks.check(Freelance.class, id, freelanceDto.getVersion(), existingFreelance.getVersion());

        freelanceMapper.updateEntity(freelanceDto, existingFreelance);
        Freelance updatedFreelance = freelanceRepository.saveAndFlush(existingFreelance);
        
        log.info("Updated freelance with id: {}", updatedFreelance.getId());
        FreelanceDto dto = freelanceMapper.toDto(updatedFreelance);
        freelanceRepository.findBilledDaysTarget(id).ifPresent(dto::setBilledDaysTarget);
        return dto;
    }

}
