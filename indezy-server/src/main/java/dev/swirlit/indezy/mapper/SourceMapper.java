package dev.swirlit.indezy.mapper;

import dev.swirlit.indezy.dto.SourceDto;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import org.mapstruct.*;

import java.util.List;

@Mapper(componentModel = "spring")
public interface SourceMapper {

    @Mapping(target = "freelanceId", source = "freelance.id")
    @Mapping(target = "totalProjects", expression = "java(activeProjects(source).size())")
    @Mapping(target = "wonProjects", expression = "java(wonProjects(source))")
    @Mapping(target = "conversionRate", expression = "java(conversionRate(source))")
    @Mapping(target = "averageDailyRate", expression = "java(averageDailyRate(source))")
    SourceDto toDto(Source source);

    /** Non-archived opportunities attached to the source. */
    default List<Project> activeProjects(Source source) {
        if (source.getProjects() == null) {
            return List.of();
        }
        return source.getProjects().stream()
            .filter(p -> p.getArchivedAt() == null)
            .toList();
    }

    /** Signed (WON) non-archived opportunities from this source. */
    default int wonProjects(Source source) {
        return (int) activeProjects(source).stream()
            .filter(p -> ProjectStatus.WON.equals(p.getStatus()))
            .count();
    }

    /** Share of non-archived opportunities that turned into signed contracts, in percent. */
    default double conversionRate(Source source) {
        List<Project> active = activeProjects(source);
        if (active.isEmpty()) {
            return 0.0;
        }
        long won = active.stream().filter(p -> ProjectStatus.WON.equals(p.getStatus())).count();
        return Math.round(won * 1000.0 / active.size()) / 10.0;
    }

    /** Average daily rate across non-archived daily-rate opportunities with a positive rate. */
    default double averageDailyRate(Source source) {
        return activeProjects(source).stream()
            .filter(p -> p.getPricingKind() != OfferPricingKind.FORFAIT && p.getDailyRate() != null && p.getDailyRate() > 0)
            .mapToInt(Project::getDailyRate)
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
