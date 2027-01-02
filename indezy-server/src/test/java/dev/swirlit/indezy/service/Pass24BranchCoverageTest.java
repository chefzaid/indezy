package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.MissionLogDtos;
import dev.swirlit.indezy.dto.MissionTransitionDtos;
import dev.swirlit.indezy.dto.OfferSuggestionDismissalDto;
import dev.swirlit.indezy.dto.SubcontractingDtos;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.JobOfferState;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMeetupAttendee;
import dev.swirlit.indezy.model.OfferSuggestionDismissal;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.CampaignRecipientStatus;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkIdeaVoteRepository;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkNotificationRepository;
import dev.swirlit.indezy.repository.OfferSuggestionDismissalRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 24 branch-coverage unit tests covering GDPR dismissal export, batched {@link OfferStateService#pipelineProjects},
 * batched {@link NetworkIdeaService#list} & {@link NetworkMeetupService#remindDue}, {@link ContactService} batched
 * sequence stop, and {@link WorkspaceSubcontractingImportHelper} validation/null branches.
 */
class Pass24BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-10-15T10:00:00Z");

    @Test
    void coversOfferSuggestionDismissalExportAllKindsAndMalformedLegacyJson() {
        OfferSuggestionDismissalRepository dismissals = mock(OfferSuggestionDismissalRepository.class);
        OfferSearchSuggestionService svc = new OfferSearchSuggestionService(
            mock(OfferSearchService.class), mock(FreelanceRepository.class), mock(ProjectRepository.class),
            mock(JobOfferRepository.class), mock(SavedOfferSearchRepository.class), dismissals,
            Clock.fixed(NOW, ZoneOffset.UTC));

        OfferSuggestionDismissal word = new OfferSuggestionDismissal();
        word.setSuggestionKey("wrd:banque");
        word.setFilters("{\"word\":\"banque\"}");
        word.setDismissedAt(NOW);

        OfferSuggestionDismissal pub = new OfferSuggestionDismissal();
        pub.setSuggestionKey("blk:abc123");
        pub.setFilters("{broken-legacy-json");
        pub.setDismissedAt(NOW);

        OfferSuggestionDismissal blankWord = new OfferSuggestionDismissal();
        blankWord.setSuggestionKey("wrd:empty");
        blankWord.setFilters("   ");
        blankWord.setDismissedAt(NOW);

        OfferSuggestionDismissal missingField = new OfferSuggestionDismissal();
        missingField.setSuggestionKey("blk:nofield");
        missingField.setFilters("{\"other\":1}");
        missingField.setDismissedAt(NOW);

        OfferSuggestionDismissal badSearch = new OfferSuggestionDismissal();
        badSearch.setSuggestionKey("abc0123456789");
        badSearch.setFilters("{broken-search");
        badSearch.setDismissedAt(NOW);

        OfferSuggestionDismissal blankSearch = new OfferSuggestionDismissal();
        blankSearch.setSuggestionKey("abc999");
        blankSearch.setFilters(null);
        blankSearch.setDismissedAt(NOW);

        when(dismissals.findByFreelanceIdOrderByDismissedAtAsc(1L))
            .thenReturn(List.of(word, pub, blankWord, missingField, badSearch, blankSearch));

        List<OfferSuggestionDismissalDto> exported = svc.export(1L);
        assertThat(exported).hasSize(6);
        assertThat(exported.get(0).getKind()).isEqualTo("word");
        assertThat(exported.get(0).getTarget()).isEqualTo("banque");
        assertThat(exported.get(1).getKind()).isEqualTo("blockPublisher");
        assertThat(exported.get(1).getTarget()).isEqualTo("{broken-legacy-json");
        assertThat(exported.get(2).getTarget()).isNull();
        assertThat(exported.get(3).getTarget()).isEqualTo("{\"other\":1}");
        assertThat(exported.get(4).getKind()).isEqualTo("search");
        assertThat(exported.get(4).getFilters()).isNull();
        assertThat(exported.get(5).getFilters()).isNull();
    }

    @Test
    void coversBatchedOfferPipelineProjectsIncludingCopyGroupSiblings() {
        JobOfferRepository offers = mock(JobOfferRepository.class);
        JobOfferStateRepository states = mock(JobOfferStateRepository.class);
        OfferStateService svc = new OfferStateService(offers, states, mock(FreelanceRepository.class), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(svc.pipelineProjects(1L, List.of())).isEmpty();
        when(offers.findAllById(List.of(99L))).thenReturn(List.of());
        assertThat(svc.pipelineProjects(1L, List.of(99L))).isEmpty();

        JobOffer o1 = new JobOffer();
        o1.setId(1L);
        o1.setCopyGroup(10L);
        JobOffer o2 = new JobOffer();
        o2.setId(2L);
        JobOffer sibling = new JobOffer();
        sibling.setId(3L);
        sibling.setCopyGroup(10L);

        Project importedProject = new Project();
        importedProject.setId(77L);
        JobOfferState siblingState = new JobOfferState();
        siblingState.setOffer(sibling);
        siblingState.setImportedProject(importedProject);

        when(offers.findAllById(List.of(1L, 2L, 999L))).thenReturn(List.of(o1, o2));
        when(offers.findByCopyGroupIn(Set.of(10L))).thenReturn(List.of(o1, sibling));
        when(states.findByFreelanceIdAndOfferIdIn(eq(1L), anyCollection())).thenReturn(List.of(siblingState));

        Map<Long, Optional<Long>> res = svc.pipelineProjects(1L, List.of(1L, 2L, 999L));
        assertThat(res).containsKeys(1L, 2L).doesNotContainKey(999L);
        assertThat(res.get(1L)).contains(77L);
        assertThat(res.get(2L)).isEmpty();
    }

    @Test
    void coversBatchedIdeaMergedTargetsAndDeleteOptimisticLock() {
        NetworkIdeaRepository ideas = mock(NetworkIdeaRepository.class);
        NetworkIdeaVoteRepository votes = mock(NetworkIdeaVoteRepository.class);
        NetworkService network = mock(NetworkService.class);
        AdminService admin = mock(AdminService.class);
        NetworkIdeaService svc = new NetworkIdeaService(
            network, ideas, votes, mock(NetworkMemberRepository.class),
            mock(NetworkNotificationRepository.class), mock(NetworkNotificationService.class), admin,
            Clock.fixed(NOW, ZoneOffset.UTC));

        NetworkIdea target = new NetworkIdea();
        target.setId(10L);
        target.setTitle("Target");
        target.setStatus(NetworkIdeaStatus.PLANNED);
        target.setCreatedAt(LocalDateTime.of(2026, 1, 1, 10, 0));

        NetworkIdea open = new NetworkIdea();
        open.setId(11L);
        open.setAuthorId(5L);
        open.setVersion(2L);
        open.setTitle("Open");
        open.setStatus(NetworkIdeaStatus.OPEN);
        open.setMergedIntoId(10L);
        open.setCreatedAt(LocalDateTime.of(2026, 1, 2, 10, 0));

        when(ideas.findTop2000ByStatusNotOrderByCreatedAtDescIdDesc(NetworkIdeaStatus.MERGED)).thenReturn(List.of(open));
        when(ideas.findAllById(List.of(10L))).thenReturn(List.of(target));
        when(votes.counts()).thenReturn(List.of());
        when(votes.ideasOf(5L)).thenReturn(List.of());
        when(network.activeCards(anyList())).thenReturn(Map.of());

        var page = svc.list(5L, NetworkIdeaService.Order.NEW, null, "", 0);
        assertThat(page.ideas()).hasSize(1);
        assertThat(page.ideas().getFirst().mergedInto().id()).isEqualTo(10L);
        verify(ideas, never()).findById(10L);

        when(ideas.findById(11L)).thenReturn(Optional.of(open));
        when(votes.findByIdeaId(11L)).thenReturn(List.of());
        assertThatThrownBy(() -> svc.delete(5L, 11L, 1L))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void coversBatchedMeetupRemindersWhenClaimedAndWhenLostHaRace() {
        NetworkMeetupRepository meetups = mock(NetworkMeetupRepository.class);
        NetworkMeetupAttendeeRepository attendees = mock(NetworkMeetupAttendeeRepository.class);
        NetworkNotificationService notices = mock(NetworkNotificationService.class);
        NetworkMeetupService svc = new NetworkMeetupService(
            mock(NetworkService.class), meetups, attendees, mock(NetworkMemberRepository.class),
            mock(dev.swirlit.indezy.repository.NetworkRestrictionRepository.class),
            notices, mock(AdminService.class), Clock.fixed(NOW, ZoneOffset.UTC));

        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setId(50L);
        meetup.setCancelled(false);
        NetworkMeetupAttendee a1 = new NetworkMeetupAttendee();
        a1.setId(1L);
        a1.setMeetupId(50L);
        a1.setUserId(101L);
        a1.setReminded(false);
        NetworkMeetupAttendee a2 = new NetworkMeetupAttendee();
        a2.setId(2L);
        a2.setMeetupId(50L);
        a2.setUserId(102L);
        a2.setReminded(null);

        when(meetups.findByStartsAtBetween(any(), any())).thenReturn(List.of(meetup));
        when(attendees.findByMeetupIdInOrderByCreatedAtAsc(List.of(50L))).thenReturn(List.of(a1, a2));
        when(attendees.claimReminders(List.of(1L, 2L))).thenReturn(0);
        assertThat(svc.remindDue()).isZero();
        verify(notices, never()).meetups(anyList(), any(), any());

        when(attendees.claimReminders(List.of(1L, 2L))).thenReturn(2);
        assertThat(svc.remindDue()).isEqualTo(2);
        verify(notices).meetups(List.of(101L, 102L), NetworkNotificationType.MEETUP_REMINDER, 50L);
    }

    @Test
    void coversContactCleanupFallbackBatchedStopForContacts() {
        ContactService svc = new ContactService(
            mock(dev.swirlit.indezy.repository.ContactRepository.class),
            mock(dev.swirlit.indezy.repository.ClientRepository.class),
            mock(FreelanceRepository.class),
            mock(dev.swirlit.indezy.mapper.ContactMapper.class),
            mock(ContactInteractionService.class));
        ProspectionSequenceService sequences = mock(ProspectionSequenceService.class);
        svc.setProspectionSequences(sequences);

        svc.cleanupContactReferences(List.of(1L, 2L));
        verify(sequences).stopForContacts(List.of(1L, 2L), CampaignRecipientStatus.STOPPED_DNC);
    }

    @Test
    @SuppressWarnings("unchecked")
    void coversWorkspaceSubcontractingImportHelperEdgeBranches() {
        ImportExtendedWriters extended = mock(ImportExtendedWriters.class);
        MissionLogService missionLogs = mock(MissionLogService.class);
        SubcontractingService subSvc = mock(SubcontractingService.class);
        MissionTransitionService transitions = mock(MissionTransitionService.class);
        when(extended.getMissionLogs()).thenReturn(missionLogs);
        when(extended.getSubcontracting()).thenReturn(subSvc);
        when(extended.getMissionTransitions()).thenReturn(transitions);
        when(missionLogs.export(1L)).thenReturn(List.of());
        when(subSvc.exportSubcontractors(1L)).thenReturn(List.of());
        when(subSvc.exportEntries(1L)).thenReturn(List.of());
        when(transitions.export(1L)).thenReturn(List.of());

        Validator validator = mock(Validator.class);
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        when(violation.getMessage()).thenReturn("invalid field");
        when(validator.validate(any())).thenReturn(Set.of(violation));

        WorkspaceSubcontractingImportHelper helper = new WorkspaceSubcontractingImportHelper(
            1L, extended, validator, false, Map.of(), Map.of(10L, 100L));

        var logSection = helper.missionLogEntries(List.of(
            new MissionLogDtos.EntryView(1L, null, LocalDate.of(2026, 6, 1), "summary", List.of(), true, 0L, null),
            new MissionLogDtos.EntryView(2L, 10L, LocalDate.of(2026, 6, 8), "bad", List.of(), true, 0L, null)));
        assertThat(logSection.invalid()).isEqualTo(2);

        var subSection = helper.projectSubcontractors(List.of(
            new SubcontractingDtos.SubcontractorView(null, null, null, null, "NoProj", BigDecimal.TEN, null, null, null, null, null, List.of(), 0L),
            new SubcontractingDtos.SubcontractorView(null, 10L, null, null, "BadSub", BigDecimal.TEN, null, null, null, null, null, List.of(), 0L)));
        assertThat(subSection.invalid()).isEqualTo(2);

        var entrySection = helper.subcontractorEntries(List.of(
            new SubcontractingDtos.EntryView(1L, null, "2026-06", BigDecimal.ONE, BigDecimal.TEN, null, null, null),
            new SubcontractingDtos.EntryView(2L, 999L, "2026-06", BigDecimal.ONE, BigDecimal.TEN, null, null, null)));
        assertThat(entrySection.invalid()).isEqualTo(2);

        var transSection = helper.missionTransitionPlans(List.of(
            new MissionTransitionDtos.PlanView(null, "   ", false, null, null, null, null, false, null, null, false, false, false, false, false, 0L)));
        assertThat(transSection.invalid()).isEqualTo(1);
    }
}
