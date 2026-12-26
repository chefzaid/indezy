package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.ContactInteraction;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.InteractionDirection;
import dev.swirlit.indezy.model.enums.ProjectStatus;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.CvProfileRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CvResultsServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);
    private final ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
    private final CvProfileRepository profiles = mock(CvProfileRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final dev.swirlit.indezy.repository.ProjectAttachmentRepository attachments = mock(dev.swirlit.indezy.repository.ProjectAttachmentRepository.class);
    private final dev.swirlit.indezy.repository.CvVersionRepository versions = mock(dev.swirlit.indezy.repository.CvVersionRepository.class);
    private final CvResultsService service = new CvResultsService(interactions, profiles, projects, attachments, versions,
        Clock.fixed(TODAY.atStartOfDay(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault()));

    private static CvProfile profile(long id, String name) {
        CvProfile profile = new CvProfile();
        profile.setId(id);
        profile.setName(name);
        return profile;
    }

    private static Contact contact(long id, Client company) {
        Contact contact = new Contact();
        contact.setId(id);
        contact.setClient(company);
        return contact;
    }

    private static ContactInteraction email(long profileId, Contact contact, LocalDate on, Instant sentAt) {
        ContactInteraction email = new ContactInteraction();
        email.setContact(contact);
        email.setCvProfileId(profileId);
        email.setOccurredOn(on);
        email.setEmailSentAt(sentAt);
        email.setDirection(InteractionDirection.OUTGOING);
        return email;
    }

    @Test
    void ranksTheProfilesSentEnoughByReplyRateAndLeavesOutThoseDeleted() {
        Client esn = new Client();
        esn.setId(9L);
        List<ContactInteraction> sent = new ArrayList<>();
        // Backend: 5 emails to 5 contacts, one answered; Front: 5 to 5, two answered; Data: 1, deleted: 1.
        IntStream.range(0, 5).forEach(index -> sent.add(email(1, contact(10 + index, index == 0 ? esn : null), TODAY.minusDays(10), null)));
        IntStream.range(0, 5).forEach(index -> sent.add(email(2, contact(20 + index, null), TODAY.minusDays(10), Instant.parse("2026-11-18T09:00:00Z"))));
        sent.add(email(3, contact(30, null), TODAY.minusDays(3), null));
        sent.add(email(4, contact(40, null), TODAY.minusDays(3), null));
        when(interactions.findByContactFreelanceIdAndCvProfileIdNotNullAndOccurredOnGreaterThanEqual(1L, TODAY.minusMonths(6))).thenReturn(sent);
        when(profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(profile(1, "Backend"), profile(2, "Front"), profile(3, "Data")));
        ContactInteraction answer = new ContactInteraction();
        answer.setDirection(InteractionDirection.INCOMING);
        answer.setOccurredOn(TODAY.minusDays(5));
        when(interactions.exchangesOf(any())).thenReturn(java.util.Map.of(10L, List.of(answer), 20L, List.of(answer), 21L, List.of(answer)));
        Project won = new Project();
        won.setMiddleman(esn);
        won.setStatus(ProjectStatus.WON);
        won.setCreatedAt(LocalDateTime.of(2026, 11, 20, 10, 0));
        won.setDailyRate(600);
        Project wonToo = new Project();
        wonToo.setClient(esn);
        wonToo.setStatus(ProjectStatus.WON);
        wonToo.setCreatedAt(LocalDateTime.of(2026, 11, 21, 10, 0));
        wonToo.setDailyRate(701);
        Project before = new Project();
        before.setClient(esn);
        before.setCreatedAt(LocalDateTime.of(2026, 11, 1, 10, 0));
        Project undated = new Project();
        when(projects.findByFreelanceId(any())).thenReturn(List.of(won, wonToo, before, undated));

        List<CvResultsService.Result> results = service.results(1L, 6);
        assertThat(results).extracting(CvResultsService.Result::name).containsExactly("Front", "Backend", "Data");
        assertThat(results.get(0)).extracting(CvResultsService.Result::answered, CvResultsService.Result::enough).containsExactly(2, true);
        assertThat(results.get(0).replyRate()).isEqualTo(0.4);
        // The missions won since, at 650.5 a day on average, rounded.
        assertThat(results.get(1)).extracting(CvResultsService.Result::opportunities, CvResultsService.Result::won, CvResultsService.Result::wonRate)
            .containsExactly(2, 2, 651);
        assertThat(results.get(0).wonRate()).isNull();
        assertThat(results.get(2).enough()).isFalse();
        assertThat(new CvResultsService.Result(1L, "x", 0, 0, 0, 0, 0, 0, 0, null, false, null, null).replyRate()).isZero();
    }

    @Test
    void countsTheApplicationsThatKeptAProfilesDossierWithWhatCameOfThem() {
        when(interactions.findByContactFreelanceIdAndCvProfileIdNotNullAndOccurredOnGreaterThanEqual(any(), any())).thenReturn(List.of());
        when(profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(profile(1, "Backend")));
        Project won = new Project();
        won.setId(70L);
        won.setStatus(ProjectStatus.WON);
        won.setDailyRate(720);
        won.setCreatedAt(LocalDateTime.of(2026, 11, 2, 10, 0));
        Project open = new Project();
        open.setId(71L);
        open.setStatus(ProjectStatus.CONTACT);
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(won, open));
        when(attachments.findCvProfileUses(1L, TODAY.minusMonths(6).atStartOfDay())).thenReturn(List.of(new Object[] {1L, 70L},
            new Object[] {1L, 71L}, new Object[] {1L, 70L}, new Object[] {9L, 71L}));

        // Sent by no email, the profile is there for its applications; a deleted profile's are left out.
        assertThat(service.results(1L, 6)).singleElement().satisfies(result -> {
            assertThat(result).extracting(CvResultsService.Result::sent, CvResultsService.Result::applications, CvResultsService.Result::opportunities,
                CvResultsService.Result::won, CvResultsService.Result::wonRate, CvResultsService.Result::enough).containsExactly(0, 2, 2, 1, 720, false);
        });
    }

    @Test
    void saysNothingWithoutAnEmailCarryingAProfile() {
        when(interactions.findByContactFreelanceIdAndCvProfileIdNotNullAndOccurredOnGreaterThanEqual(any(), any())).thenReturn(List.of());
        assertThat(service.results(1L, 12)).isEmpty();
    }

    @Test
    void readsEachContactsExchangesInOneQueryPerThousandContacts() {
        ContactInteractionRepository repository = mock(ContactInteractionRepository.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        ContactInteraction first = email(1, contact(10, null), TODAY, null);
        ContactInteraction second = email(1, contact(10, null), TODAY.minusDays(1), null);
        ContactInteraction other = email(1, contact(11, null), TODAY, null);
        org.mockito.Mockito.doReturn(List.of(first, second, other), List.of()).when(repository).findByContactIdInOrderByOccurredOnDescIdDesc(any());
        List<Long> ids = new ArrayList<>(IntStream.range(0, 1_200).mapToObj(index -> (long) index).toList());
        ids.add(10L);
        java.util.Map<Long, List<ContactInteraction>> exchanges = repository.exchangesOf(ids);
        assertThat(exchanges.get(10L)).containsExactly(first, second);
        assertThat(exchanges.get(11L)).containsExactly(other);
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.times(2)).findByContactIdInOrderByOccurredOnDescIdDesc(any());
    }

    @Test
    void countsAnOpportunitysCvVersionOnItsOwnLineAfterTheProfiles() {
        Client esn = new Client();
        esn.setId(9L);
        when(interactions.findByContactFreelanceIdAndCvProfileIdNotNullAndOccurredOnGreaterThanEqual(any(), any()))
            .thenReturn(List.of(email(1, contact(10, null), TODAY.minusDays(4), null)));
        ContactInteraction tailored = email(1, contact(11, esn), TODAY.minusDays(3), null);
        tailored.setCvProfileId(null);
        tailored.setCvVersionId(5L);
        ContactInteraction unlabelled = email(1, contact(12, null), TODAY.minusDays(3), null);
        unlabelled.setCvProfileId(null);
        unlabelled.setCvVersionId(6L);
        ContactInteraction deleted = email(1, contact(13, null), TODAY.minusDays(3), null);
        deleted.setCvProfileId(null);
        deleted.setCvVersionId(7L);
        when(interactions.findByContactFreelanceIdAndCvVersionIdNotNullAndOccurredOnGreaterThanEqual(1L, TODAY.minusMonths(6)))
            .thenReturn(List.of(tailored, unlabelled, deleted));
        when(profiles.findByFreelanceIdOrderByCreatedAtAscIdAsc(1L)).thenReturn(List.of(profile(1, "Backend")));
        dev.swirlit.indezy.model.CvVersion labelled = new dev.swirlit.indezy.model.CvVersion();
        labelled.setId(5L);
        labelled.setProjectId(70L);
        labelled.setLabel(" For Acme ");
        dev.swirlit.indezy.model.CvVersion plain = new dev.swirlit.indezy.model.CvVersion();
        plain.setId(6L);
        plain.setProjectId(70L);
        when(versions.findByFreelanceIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(labelled, plain));
        ContactInteraction answer = new ContactInteraction();
        answer.setDirection(InteractionDirection.INCOMING);
        answer.setOccurredOn(TODAY.minusDays(1));
        when(interactions.exchangesOf(any())).thenReturn(java.util.Map.of(11L, List.of(answer)));
        Project mission = new Project();
        mission.setId(70L);
        mission.setRole("Java developer");
        mission.setClient(esn);
        mission.setStatus(ProjectStatus.WON);
        mission.setDailyRate(640);
        mission.setCreatedAt(LocalDateTime.of(2026, 11, 26, 10, 0));
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(mission));

        List<CvResultsService.Result> results = service.results(1L, 6);
        // The profile first; then the versions, the answered one first, named by label or by their opportunity's role.
        assertThat(results).extracting(CvResultsService.Result::name).containsExactly("Backend", "For Acme", "Java developer");
        assertThat(results.get(0).versionId()).isNull();
        assertThat(results.get(1)).extracting(CvResultsService.Result::profileId, CvResultsService.Result::versionId, CvResultsService.Result::projectId,
            CvResultsService.Result::sent, CvResultsService.Result::answered, CvResultsService.Result::won, CvResultsService.Result::wonRate)
            .containsExactly(null, 5L, 70L, 1, 1, 1, 640);
        assertThat(results.get(2).answered()).isZero();

        // Blank version label falls back to role; project with null id ignored; constructor with null attachments & versions
        plain.setLabel("   ");
        Project noIdProj = new Project();
        noIdProj.setId(null);
        noIdProj.setRole("Ignored");
        when(projects.findByFreelanceId(1L)).thenReturn(List.of(noIdProj, mission));
        assertThat(service.results(1L, 6)).extracting(CvResultsService.Result::name)
            .containsExactly("Backend", "For Acme", "Java developer");

        CvResultsService minimal = new CvResultsService(interactions, profiles, projects, null, null,
            Clock.fixed(TODAY.atStartOfDay(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault()));
        assertThat(minimal.results(1L, 6)).extracting(CvResultsService.Result::name).containsExactly("Backend");
    }
}
