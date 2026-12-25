package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.mapper.SourceMapper;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.EmploymentStatus;
import dev.swirlit.indezy.model.enums.SourceType;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SourceServiceTest {

    @Mock
    private SourceRepository sourceRepository;

    @Mock
    private FreelanceRepository freelanceRepository;

    @Mock
    private SourceMapper sourceMapper;

    @Mock
    private ProjectRepository projectRepository;

    @InjectMocks
    private SourceService sourceService;

    private Source testSource;
    private SourceDto testSourceDto;
    private Freelance testFreelance;

    @BeforeEach
    void setUp() {
        testFreelance = new Freelance();
        testFreelance.setId(1L);
        testFreelance.setFirstName("John");
        testFreelance.setLastName("Doe");
        testFreelance.setEmail("john.doe@example.com");
        testFreelance.setStatus(EmploymentStatus.FREELANCE);

        testSource = new Source();
        testSource.setId(1L);
        testSource.setName("LinkedIn");
        testSource.setType(SourceType.JOB_BOARD);
        testSource.setLink("https://linkedin.com");
        testSource.setIsListing(false);
        testSource.setPopularityRating(4);
        testSource.setUsefulnessRating(5);
        testSource.setNotes("Professional networking platform");
        testSource.setFreelance(testFreelance);

        testSourceDto = new SourceDto();
        testSourceDto.setId(1L);
        testSourceDto.setName("LinkedIn");
        testSourceDto.setType(SourceType.JOB_BOARD);
        testSourceDto.setLink("https://linkedin.com");
        testSourceDto.setIsListing(false);
        testSourceDto.setPopularityRating(4);
        testSourceDto.setUsefulnessRating(5);
        testSourceDto.setNotes("Professional networking platform");
        testSourceDto.setFreelanceId(1L);
    }

    @Test
    void findById_WithExistingId_ShouldReturnSource() {
        // Given
        when(sourceRepository.findById(1L)).thenReturn(Optional.of(testSource));
        when(sourceMapper.toDto(testSource)).thenReturn(testSourceDto);

        // When
        SourceDto result = sourceService.findById(1L);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getName()).isEqualTo("LinkedIn");
        verify(sourceRepository).findById(1L);
        verify(sourceMapper).toDto(testSource);
    }

    @Test
    void findById_WithNonExistentId_ShouldThrowException() {
        // Given
        when(sourceRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> sourceService.findById(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Source not found with id: 999");

        verify(sourceRepository).findById(999L);
        verify(sourceMapper, never()).toDto(any());
    }

    @Test
    void create_WithValidData_ShouldCreateAndReturnSource() {
        // Given
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(sourceMapper.toEntity(testSourceDto)).thenReturn(testSource);
        when(sourceRepository.save(testSource)).thenReturn(testSource);
        when(sourceMapper.toDto(testSource)).thenReturn(testSourceDto);

        // When
        SourceDto result = sourceService.create(testSourceDto);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getName()).isEqualTo("LinkedIn");
        verify(freelanceRepository).findById(1L);
        verify(sourceMapper).toEntity(testSourceDto);
        verify(sourceRepository).save(testSource);
        verify(sourceMapper).toDto(testSource);
    }

    @Test
    void create_WithNonExistentFreelance_ShouldThrowException() {
        // Given
        when(freelanceRepository.findById(1L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> sourceService.create(testSourceDto))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Freelance not found with id: 1");

        verify(freelanceRepository).findById(1L);
        verify(sourceRepository, never()).save(any());
    }

    @Test
    void update_WithValidData_ShouldUpdateAndReturnSource() {
        // Given
        when(sourceRepository.findById(1L)).thenReturn(Optional.of(testSource));
        when(sourceRepository.saveAndFlush(testSource)).thenReturn(testSource);
        when(sourceMapper.toDto(testSource)).thenReturn(testSourceDto);

        testSourceDto.setName("Updated LinkedIn");

        // When
        SourceDto result = sourceService.update(1L, testSourceDto);

        // Then
        assertThat(result).isNotNull();
        verify(sourceRepository).findById(1L);
        verify(sourceRepository).saveAndFlush(testSource);
        verify(sourceMapper).toDto(testSource);
    }

    @Test
    void update_WithNonExistentId_ShouldThrowException() {
        // Given
        when(sourceRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> sourceService.update(999L, testSourceDto))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Source not found with id: 999");

        verify(sourceRepository).findById(999L);
        verify(sourceRepository, never()).save(any());
    }

    @Test
    void delete_WithExistingId_ShouldDetachProjectsAndDeleteSource() {
        // Given
        when(sourceRepository.findById(1L)).thenReturn(Optional.of(testSource));
        doNothing().when(sourceRepository).delete(testSource);

        // When
        sourceService.delete(1L);

        // Then
        verify(projectRepository).clearSource(1L);
        verify(sourceRepository).delete(testSource);
    }

    @Test
    void delete_WithNonExistentId_ShouldThrowException() {
        // Given
        when(sourceRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> sourceService.delete(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Source not found with id: 999");

        verify(sourceRepository).findById(999L);
        verify(sourceRepository, never()).delete(any());
    }

    @Test
    void findByFreelanceId_ShouldReturnSourceList() {
        // Given
        List<Source> sources = Arrays.asList(testSource);
        when(sourceRepository.findByFreelanceId(1L)).thenReturn(sources);
        when(sourceMapper.toDto(testSource)).thenReturn(testSourceDto);

        // When
        List<SourceDto> result = sourceService.findByFreelanceId(1L);

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getName()).isEqualTo("LinkedIn");
        verify(sourceRepository).findByFreelanceId(1L);
        verify(sourceMapper).toDto(testSource);
    }

    @Test
    void coversOptimisticLockOwnerChangeDuplicateNameDeleteAllAndMerge() {
        // Optimistic lock mismatch on update
        testSource.setVersion(2L);
        testSourceDto.setVersion(1L);
        when(sourceRepository.findById(1L)).thenReturn(Optional.of(testSource));
        assertThatThrownBy(() -> sourceService.update(1L, testSourceDto))
            .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);

        // Duplicate name on create & update (different ID rejected; same ID allowed)
        testSourceDto.setVersion(2L);
        Source duplicate = new Source();
        duplicate.setId(99L);
        duplicate.setName("LinkedIn");
        when(freelanceRepository.findById(1L)).thenReturn(Optional.of(testFreelance));
        when(sourceRepository.findFirstByFreelanceIdAndNameIgnoreCase(1L, "LinkedIn")).thenReturn(Optional.of(duplicate));
        assertThatThrownBy(() -> sourceService.create(testSourceDto))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        assertThatThrownBy(() -> sourceService.update(1L, testSourceDto))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        // Same ID on update passes uniqueness check; blank name skips uniqueness check
        when(sourceRepository.findFirstByFreelanceIdAndNameIgnoreCase(1L, "LinkedIn")).thenReturn(Optional.of(testSource));
        when(sourceRepository.saveAndFlush(testSource)).thenReturn(testSource);
        when(sourceMapper.toDto(testSource)).thenReturn(testSourceDto);
        assertThat(sourceService.update(1L, testSourceDto)).isSameAs(testSourceDto);

        // Owner change on update (missing freelance 404 + existing new freelance)
        testSourceDto.setFreelanceId(2L);
        when(freelanceRepository.findById(2L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> sourceService.update(1L, testSourceDto))
            .isInstanceOf(ResourceNotFoundException.class);
        Freelance otherFreelance = new Freelance();
        otherFreelance.setId(2L);
        when(freelanceRepository.findById(2L)).thenReturn(Optional.of(otherFreelance));
        when(sourceRepository.findFirstByFreelanceIdAndNameIgnoreCase(2L, "LinkedIn")).thenReturn(Optional.empty());
        assertThat(sourceService.update(1L, testSourceDto)).isSameAs(testSourceDto);

        // deleteAll: null, empty, and deduped IDs
        sourceService.deleteAll(null);
        sourceService.deleteAll(List.of());
        verify(projectRepository, never()).clearSources(any());
        sourceService.deleteAll(List.of(1L, 2L, 1L));
        verify(projectRepository).clearSources(List.of(1L, 2L));
        verify(sourceRepository).deleteAllById(List.of(1L, 2L));

        // merge: self, missing source, missing target, different workspace, and happy path
        assertThatThrownBy(() -> sourceService.merge(1L, 1L)).isInstanceOf(IllegalArgumentException.class);
        when(sourceRepository.findById(10L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> sourceService.merge(10L, 20L)).isInstanceOf(ResourceNotFoundException.class);

        Source src = new Source();
        src.setId(10L);
        src.setFreelance(testFreelance);
        Source foreignTarget = new Source();
        foreignTarget.setId(20L);
        foreignTarget.setFreelance(otherFreelance);
        when(sourceRepository.findById(10L)).thenReturn(Optional.of(src));
        when(sourceRepository.findById(20L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> sourceService.merge(10L, 20L)).isInstanceOf(ResourceNotFoundException.class);

        when(sourceRepository.findById(20L)).thenReturn(Optional.of(foreignTarget));
        assertThatThrownBy(() -> sourceService.merge(10L, 20L)).isInstanceOf(IllegalArgumentException.class);

        Source sameWsTarget = new Source();
        sameWsTarget.setId(21L);
        sameWsTarget.setFreelance(testFreelance);
        when(sourceRepository.findById(21L)).thenReturn(Optional.of(sameWsTarget));
        when(sourceMapper.toDto(sameWsTarget)).thenReturn(testSourceDto);
        assertThat(sourceService.merge(10L, 21L)).isSameAs(testSourceDto);
        verify(projectRepository).reassignSource(10L, 21L);
        verify(sourceRepository).deleteById(10L);
    }

}
