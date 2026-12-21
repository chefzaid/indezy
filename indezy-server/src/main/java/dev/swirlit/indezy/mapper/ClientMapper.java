package dev.swirlit.indezy.mapper;

import dev.swirlit.indezy.dto.ClientDto;
import dev.swirlit.indezy.model.Client;
import org.mapstruct.*;

@Mapper(componentModel = "spring")
public interface ClientMapper {

    @Mapping(target = "freelanceId", source = "freelance.id")
    @Mapping(target = "totalProjects", expression = "java(client.getProjects().size() + client.getMiddlemanProjects().size())")
    @Mapping(target = "averageDailyRate", expression = "java(averageDailyRate(client))")
    @Mapping(target = "totalContacts", expression = "java(client.getContacts().size())")
    ClientDto toDto(Client client);

    /** Average daily rate across direct and middleman opportunities with a positive rate. */
    default double averageDailyRate(Client client) {
        return java.util.stream.Stream.concat(client.getProjects().stream(), client.getMiddlemanProjects().stream())
            .filter(p -> p.getDailyRate() != null && p.getDailyRate() > 0)
            .mapToInt(p -> p.getDailyRate())
            .average()
            .orElse(0.0);
    }

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "freelance", ignore = true)
    @Mapping(target = "projects", ignore = true)
    @Mapping(target = "contacts", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    Client toEntity(ClientDto dto);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "freelance", ignore = true)
    @Mapping(target = "projects", ignore = true)
    @Mapping(target = "contacts", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "version", ignore = true)
    void updateEntity(ClientDto dto, @MappingTarget Client client);
}
