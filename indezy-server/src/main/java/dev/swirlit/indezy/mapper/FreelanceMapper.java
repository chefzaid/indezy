package dev.swirlit.indezy.mapper;

import dev.swirlit.indezy.dto.FreelanceDto;
import dev.swirlit.indezy.model.Freelance;
import org.mapstruct.*;

@Mapper(componentModel = "spring")
public interface FreelanceMapper {

    @Mapping(target = "fullName", expression = "java(freelance.getFirstName() + \" \" + freelance.getLastName())")
    @Mapping(target = "totalProjects", expression = "java(freelance.getProjects().size())")
    @Mapping(target = "averageDailyRate", expression = "java(freelance.getProjects().stream().filter(p -> p.getDailyRate() != null).mapToInt(p -> p.getDailyRate()).average().orElse(0.0))")
    FreelanceDto toDto(Freelance freelance);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "projects", ignore = true)
    @Mapping(target = "clients", ignore = true)
    @Mapping(target = "contacts", ignore = true)
    @Mapping(target = "sources", ignore = true)
    @Mapping(target = "passwordHash", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    // The workspace is its account's through their email: it changes with the account, never here.
    @Mapping(target = "email", ignore = true)
    @Mapping(target = "cvFilePath", ignore = true)
    void updateEntity(FreelanceDto dto, @MappingTarget Freelance freelance);
}
