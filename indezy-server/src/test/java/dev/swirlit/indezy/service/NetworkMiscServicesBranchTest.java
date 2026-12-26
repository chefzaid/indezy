package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.ContactRelationDto;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactRelation;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import dev.swirlit.indezy.repository.ProfileEducationRepository;
import dev.swirlit.indezy.repository.ProfileExperienceRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NetworkMiscServicesBranchTest {

    @Test
    void coversNetworkPostKindsAndNetworkPollsEdgeBranches() {
        assertThatThrownBy(() -> NetworkPostKinds.details(NetworkPostKind.AVAILABLE, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("An availability names its start");
        assertThatThrownBy(() -> NetworkPostKinds.details(NetworkPostKind.MISSION, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("A mission names its role");

        NetworkPostDetails details = NetworkPostKinds.details(NetworkPostKind.MISSION,
            new NetworkDtos.PostDetails("Lead Java", 600, 700, "   ", 3, null, "   ", List.of("Java")));
        assertThat(details.getCity()).isNull();
        assertThat(details.getClient()).isNull();

        NetworkPostDetails raw = new NetworkPostDetails();
        raw.setStack("Java, ,Spring");
        assertThat(NetworkPostKinds.toDto(raw).stack()).containsExactly("Java", "Spring");

        NetworkPollVoteRepository votes = mock(NetworkPollVoteRepository.class);
        NetworkPolls polls = new NetworkPolls(votes, Clock.fixed(Instant.parse("2026-10-15T10:00:00Z"), ZoneOffset.UTC));
        NetworkPost pollPost = new NetworkPost();
        pollPost.setId(1L);
        pollPost.setKind(NetworkPostKind.POLL);
        pollPost.setPollChoices(null);
        assertThatThrownBy(() -> polls.open(pollPost, null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(polls.views(List.of(pollPost), 1L)).isEmpty();
        assertThat(NetworkPolls.choices(pollPost)).isEmpty();
    }

    @Test
    void coversContactRelationNullClientAndCareerServiceDateAndBlankGuards() {
        ContactRelationRepository relRepo = mock(ContactRelationRepository.class);
        ContactRepository contactRepo = mock(ContactRepository.class);
        ContactRelationService relService = new ContactRelationService(relRepo, contactRepo);

        Contact first = new Contact();
        first.setId(1L);
        first.setFirstName("Alice");
        first.setLastName("A");
        Contact secondNoClient = new Contact();
        secondNoClient.setId(2L);
        secondNoClient.setFirstName("Bob");
        secondNoClient.setLastName("B");
        secondNoClient.setClient(null);
        ContactRelation rel = new ContactRelation();
        rel.setFirst(first);
        rel.setSecond(secondNoClient);
        rel.setNote("Met at conference");
        when(relRepo.findByFreelanceId(7L)).thenReturn(List.of(rel));

        List<ContactRelationDto> exported = relService.export(7L);
        assertThat(exported).singleElement().satisfies(dto -> {
            assertThat(dto.otherClientId()).isNull();
            assertThat(dto.otherClientName()).isNull();
            assertThat(dto.otherClientIsFinal()).isNull();
        });

        ProfileExperienceRepository expRepo = mock(ProfileExperienceRepository.class);
        ProfileEducationRepository eduRepo = mock(ProfileEducationRepository.class);
        CareerService career = new CareerService(expRepo, eduRepo);
        when(expRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(eduRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // Null startsOn with non-null endsOn & blank description/stack; null startYear with non-null endYear & blank degree
        CareerDtos.Experience exp = career.createExperience(7L, new CareerDtos.ExperienceDetails(
            "Acme", "Dev", null, LocalDate.of(2025, 12, 31), "   ", "   ", true, null));
        assertThat(exp.description()).isNull();
        assertThat(exp.stack()).isNull();

        CareerDtos.Education edu = career.createEducation(7L, new CareerDtos.EducationDetails(
            "Polytech", "   ", null, 2020, null));
        assertThat(edu.degree()).isNull();
    }
}
