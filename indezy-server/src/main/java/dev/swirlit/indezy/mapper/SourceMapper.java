package dev.swirlit.indezy.mapper;

import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.model.Source;
import org.mapstruct.*;

@Mapper(componentModel = "spring")
public interface SourceMapper {

    @Mapping(target = "freelanceId", source = "freelance.id")
    @Mapping(target = "totalProjects", expression = "java(source.getProjects().size())")
    @Mapping(target = "averageDailyRate", expression = "java(averageDailyRate(source))")
    SourceDto toDto(Source source);

    /** Average daily rate across opportunities with a positive rate. */
    default double averageDailyRate(Source source) {
        return source.getProjects().stream()
            .filter(p -> p.getDailyRate() != null && p.getDailyRate() > 0)
            .mapToInt(p -> p.getDailyRate())
            .average()
            .orElse(0.0);
    }

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "freelance", ignore = true)
    @Mapping(target = "projects", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    Source toEntity(SourceDto dto);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "freelance", ignore = true)
    @Mapping(target = "projects", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    void updateEntity(SourceDto dto, @MappingTarget Source source);
}
