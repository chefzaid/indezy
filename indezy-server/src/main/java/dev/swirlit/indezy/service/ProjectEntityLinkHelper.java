package dev.swirlit.indezy.service;

import dev.swirlit.indezy.constants.ErrorMessages;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.SourceRepository;

/**
 * Resolves and binds related entities (freelance, client, middleman, source, season) when creating or updating a {@link Project}.
 */
final class ProjectEntityLinkHelper {

    private ProjectEntityLinkHelper() {
    }

    static Long applyCreateLinks(Project project, ProjectDto projectDto, FreelanceRepository freelanceRepository,
                                 ClientRepository clientRepository, SourceRepository sourceRepository,
                                 SeasonService seasonService) {
        if (projectDto.getFreelanceId() != null) {
            Freelance freelance = freelanceRepository.findById(projectDto.getFreelanceId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.FREELANCE_NOT_FOUND, projectDto.getFreelanceId())));
            project.setFreelance(freelance);
        }

        Client client = clientRepository.findById(projectDto.getClientId())
            .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getClientId())));
        project.setClient(client);

        if (projectDto.getMiddlemanId() != null) {
            Client middleman = clientRepository.findById(projectDto.getMiddlemanId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getMiddlemanId())));
            project.setMiddleman(middleman);
        }

        if (projectDto.getSourceId() != null) {
            Source source = sourceRepository.findById(projectDto.getSourceId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.SOURCE_NOT_FOUND, projectDto.getSourceId())));
            project.setSource(source);
        }

        Long freelanceId = project.getFreelance() != null ? project.getFreelance().getId() : null;
        if (projectDto.getSeasonId() != null) {
            project.setSeason(seasonService.getSeasonOfFreelance(projectDto.getSeasonId(), freelanceId));
        } else if (freelanceId != null && !Boolean.TRUE.equals(projectDto.getNoSeason())) {
            seasonService.findCurrentSeason(freelanceId).ifPresent(project::setSeason);
        }
        return freelanceId;
    }

    static void applyUpdateLinks(Project existingProject, ProjectDto projectDto, ClientRepository clientRepository,
                                 SourceRepository sourceRepository, SeasonService seasonService) {
        if (projectDto.getClientId() != null &&
            (existingProject.getClient() == null || !projectDto.getClientId().equals(existingProject.getClient().getId()))) {
            Client client = clientRepository.findById(projectDto.getClientId())
                .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getClientId())));
            existingProject.setClient(client);
        }

        if (projectDto.getMiddlemanId() != null) {
            if (existingProject.getMiddleman() == null || !projectDto.getMiddlemanId().equals(existingProject.getMiddleman().getId())) {
                Client middleman = clientRepository.findById(projectDto.getMiddlemanId())
                    .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.CLIENT_NOT_FOUND, projectDto.getMiddlemanId())));
                existingProject.setMiddleman(middleman);
            }
        } else {
            existingProject.setMiddleman(null);
        }

        if (projectDto.getSourceId() != null) {
            if (existingProject.getSource() == null || !projectDto.getSourceId().equals(existingProject.getSource().getId())) {
                Source source = sourceRepository.findById(projectDto.getSourceId())
                    .orElseThrow(() -> new ResourceNotFoundException(String.format(ErrorMessages.SOURCE_NOT_FOUND, projectDto.getSourceId())));
                existingProject.setSource(source);
            }
        } else {
            existingProject.setSource(null);
        }

        if (projectDto.getSeasonId() != null) {
            if (existingProject.getSeason() == null || !projectDto.getSeasonId().equals(existingProject.getSeason().getId())) {
                Long ownerId = existingProject.getFreelance() != null ? existingProject.getFreelance().getId() : null;
                existingProject.setSeason(seasonService.getSeasonOfFreelance(projectDto.getSeasonId(), ownerId));
            }
        } else {
            existingProject.setSeason(null);
        }
    }
}
