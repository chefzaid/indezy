package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.ai.AutopilotService;
import dev.swirlit.indezy.dto.ForfaitTrackingDtos;
import dev.swirlit.indezy.dto.OfferStateDto;
import dev.swirlit.indezy.dto.OfferStateUpdateRequest;
import dev.swirlit.indezy.dto.OfferSuggestionDismissalDto;
import dev.swirlit.indezy.dto.ProjectReferralDtos;
import dev.swirlit.indezy.dto.UnavailabilityDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.JobOfferState;
import dev.swirlit.indezy.model.NetworkCommunity;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkFollow;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.OfferSuggestionDismissal;
import dev.swirlit.indezy.model.ScheduledContactEmail;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.Webhook;
import dev.swirlit.indezy.model.WebhookDelivery;
import dev.swirlit.indezy.model.enums.MilestoneStatus;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.ReferralDirection;
import dev.swirlit.indezy.model.enums.ReferralStatus;
import dev.swirlit.indezy.model.enums.UnavailabilityKind;
import dev.swirlit.indezy.model.enums.WebhookDeliveryStatus;
import dev.swirlit.indezy.model.enums.WebhookEvent;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.JobOfferRepository;
import dev.swirlit.indezy.repository.JobOfferStateRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.OfferSuggestionDismissalRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.ScheduledContactEmailRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.repository.WebhookDeliveryRepository;
import dev.swirlit.indezy.repository.WebhookRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pass 25 branch-coverage unit tests covering the 6 Pass 25 batched N+1 fixes and top JaCoCo branch gaps
 * ({@link OfferSearchSuggestionService}, {@link OfferStateService#updateBatch}, {@link NetworkMentionNotificationHelper},
 * {@link ProjectArchivingService}, {@link WebhookDeliveryJob}, {@link ContactEmailScheduleService#sendDue},
 * {@link ContactPrivacyService}, and {@link WorkspaceWaveImportSections}).
 */
class Pass25BranchCoverageTest {

    private static final Instant NOW = Instant.parse("2026-11-10T10:00:00Z");

    private static PlatformTransactionManager noopTx() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
    }

    @Test
    void coversOfferSearchSuggestionDismissEvictionAndExportNullKeyBranches() {
        OfferSuggestionDismissalRepository dismissals = mock(OfferSuggestionDismissalRepository.class);
        OfferSearchSuggestionService svc = new OfferSearchSuggestionService(
            mock(OfferSearchService.class), mock(FreelanceRepository.class), mock(ProjectRepository.class),
            mock(JobOfferRepository.class), mock(SavedOfferSearchRepository.class), dismissals,
            Clock.fixed(NOW, ZoneOffset.UTC));

        // Build > MAX_DISMISSALS (50) rows including null, wrd:, blk:, and normal search keys so isNonSearchKey hits all branches
        java.util.List<OfferSuggestionDismissal> existing = new java.util.ArrayList<>();
        OfferSuggestionDismissal nullKey = new OfferSuggestionDismissal();
        nullKey.setSuggestionKey(null);
        nullKey.setFilters("{}");
        existing.add(nullKey);
        OfferSuggestionDismissal wordRow = new OfferSuggestionDismissal();
        wordRow.setSuggestionKey("wrd:banque");
        wordRow.setFilters("{\"word\":\"banque\"}");
        existing.add(wordRow);
        OfferSuggestionDismissal blkRow = new OfferSuggestionDismissal();
        blkRow.setSuggestionKey("blk:hash");
        blkRow.setFilters("{\"publisher\":\"Acme\"}");
        existing.add(blkRow);
        for (int i = 0; i < OfferSearchSuggestionService.MAX_DISMISSALS + 1; i++) {
            OfferSuggestionDismissal searchRow = new OfferSuggestionDismissal();
            searchRow.setSuggestionKey("search-" + i);
            searchRow.setFilters("{\"query\":\"q" + i + "\"}");
            existing.add(searchRow);
        }
        when(dismissals.findByFreelanceIdOrderByDismissedAtAsc(1L)).thenReturn(existing);
        when(dismissals.existsByFreelanceIdAndSuggestionKey(eq(1L), any())).thenReturn(false);

        dev.swirlit.indezy.dto.OfferSearchRequest req = new dev.swirlit.indezy.dto.OfferSearchRequest();
        req.setQ("java");
        svc.dismiss(1L, req);
        verify(dismissals).deleteAll(any());

        // Export with null key, wrd:, blk:, and search key
        when(dismissals.findByFreelanceIdOrderByDismissedAtAsc(2L)).thenReturn(List.of(nullKey, wordRow, blkRow, existing.get(3)));
        List<OfferSuggestionDismissalDto> exported = svc.export(2L);
        assertThat(exported).hasSize(4);
        assertThat(exported.get(0).getKind()).isEqualTo("search");
        assertThat(exported.get(1).getKind()).isEqualTo("word");
        assertThat(exported.get(2).getKind()).isEqualTo("blockPublisher");
        assertThat(exported.get(3).getKind()).isEqualTo("search");
    }

    @Test
    void coversOfferStateServiceUpdateBatchWithCopyGroupsAndMissingIds() {
        JobOfferRepository offers = mock(JobOfferRepository.class);
        JobOfferStateRepository states = mock(JobOfferStateRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        OfferStateService svc = new OfferStateService(offers, states, freelances, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(svc.updateBatch(1L, List.of(), new OfferStateUpdateRequest(true, null, null))).isEmpty();

        JobOffer o1 = new JobOffer();
        o1.setId(10L);
        o1.setCopyGroup(500L);
        JobOffer o2 = new JobOffer();
        o2.setId(11L);
        o2.setCopyGroup(500L);
        Freelance f = new Freelance();
        f.setId(1L);
        JobOfferState s1 = new JobOfferState();
        s1.setOffer(o1);
        s1.setFreelance(f);
        s1.setSeenAt(NOW);

        when(offers.findAllById(List.of(10L, 99L))).thenReturn(List.of(o1));
        when(offers.findByCopyGroupIn(Set.of(500L))).thenReturn(List.of(o1, o2));
        when(states.findByFreelanceIdAndOfferIdIn(eq(1L), anyCollection())).thenReturn(List.of(s1));
        when(freelances.findById(1L)).thenReturn(Optional.of(f));
        when(states.saveAllAndFlush(anyCollection())).thenAnswer(inv -> inv.getArgument(0));

        List<OfferStateDto> result = svc.updateBatch(1L, List.of(10L, 99L), new OfferStateUpdateRequest(true, false, false, "Note"));
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().offerId()).isEqualTo(10L);
        assertThat(result.getFirst().saved()).isTrue();
        assertThat(result.getFirst().seen()).isFalse();
        verify(states).saveAllAndFlush(anyCollection());
    }

    @Test
    void coversNetworkMentionNotificationHelperBatchedNotifyMany() {
        NetworkNotificationService owner = mock(NetworkNotificationService.class);
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkCommunityRepository communities = mock(NetworkCommunityRepository.class);
        NetworkCommunityMemberRepository communityMembers = mock(NetworkCommunityMemberRepository.class);
        NetworkFollowRepository follows = mock(NetworkFollowRepository.class);
        AdminService admins = mock(AdminService.class);

        when(owner.membersRepo()).thenReturn(members);
        when(owner.communitiesRepo()).thenReturn(communities);
        when(owner.communityMembersRepo()).thenReturn(communityMembers);
        when(owner.followRepo()).thenReturn(follows);
        when(owner.adminService()).thenReturn(admins);

        NetworkMember author = new NetworkMember();
        author.setUserId(1L);
        author.setPrivateCard(true);
        NetworkMember ok = new NetworkMember();
        ok.setUserId(2L);
        ok.setHandle("alice");
        NetworkMember outsider = new NetworkMember();
        outsider.setUserId(3L);
        outsider.setHandle("bob");
        NetworkMember nonFollower = new NetworkMember();
        nonFollower.setUserId(4L);
        nonFollower.setHandle("carol");

        NetworkCommunity priv = new NetworkCommunity();
        priv.setId(50L);
        priv.setPrivateCommunity(true);
        NetworkCommunityMember cmOk = new NetworkCommunityMember();
        cmOk.setUserId(2L);
        NetworkCommunityMember cmNonFollower = new NetworkCommunityMember();
        cmNonFollower.setUserId(4L);
        NetworkFollow fOk = new NetworkFollow();
        fOk.setFollowerId(2L);

        when(members.findByHandleInAndActiveTrue(anyCollection())).thenReturn(List.of(ok, outsider, nonFollower));
        when(communities.findById(50L)).thenReturn(Optional.of(priv));
        when(members.findByUserId(1L)).thenReturn(Optional.of(author));
        when(communityMembers.findByCommunityIdAndUserIdIn(eq(50L), anyCollection())).thenReturn(List.of(cmOk, cmNonFollower));
        when(follows.findByFollowerIdInAndFollowedId(anyCollection(), eq(1L))).thenReturn(List.of(fOk));
        when(admins.isAdmin(anyLong())).thenReturn(false);

        NetworkMentionNotificationHelper.mentions(owner, "Ping @alice @bob @carol", 1L, 77L, 50L);
        verify(owner).notifyMany(eq(List.of(2L)), eq(1L), eq(NetworkNotificationType.MENTION), eq(77L), eq(null));
    }

    @Test
    void coversProjectArchivingServiceGroupedBatchArchive() {
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        ProjectArchivingService svc = new ProjectArchivingService(freelances, projects);

        when(freelances.findAutoArchivingWorkspaces()).thenReturn(List.of(
            new Object[] {1L, null},
            new Object[] {2L, dev.swirlit.indezy.constants.UserPreferenceDefaults.INACTIVITY_DAYS},
            new Object[] {3L, 60}
        ));
        LocalDateTime now = LocalDateTime.of(2026, 11, 10, 4, 0);
        when(projects.archiveIdleForWorkspaces(eq(List.of(1L, 2L)), any(), eq(now))).thenReturn(4);
        when(projects.archiveIdleForWorkspaces(eq(List.of(3L)), any(), eq(now))).thenReturn(2);

        assertThat(svc.archiveIdle(now)).isEqualTo(6);
        verify(projects).archiveIdleForWorkspaces(eq(List.of(1L, 2L)), any(), eq(now));
        verify(projects).archiveIdleForWorkspaces(eq(List.of(3L)), any(), eq(now));
    }

    @Test
    void coversWebhookDeliveryJobBatchedClaimAndOwnerActiveFiltering() {
        WebhookDeliveryRepository deliveries = mock(WebhookDeliveryRepository.class);
        WebhookRepository webhooks = mock(WebhookRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        UserRepository users = mock(UserRepository.class);
        WebhookAddresses addresses = mock(WebhookAddresses.class);

        WebhookDeliveryJob job = new WebhookDeliveryJob(deliveries, webhooks, addresses,
            Clock.fixed(NOW, ZoneOffset.UTC), new TransactionTemplate(noopTx()));
        job.setAccountRepositories(freelances, users);

        WebhookDelivery d1 = new WebhookDelivery();
        d1.setId(1L);
        d1.setWebhookId(10L);
        d1.setEvent(WebhookEvent.CALL_BOOKED);
        d1.setPayload("{}");
        d1.setStatus(WebhookDeliveryStatus.PENDING);

        Webhook w1 = new Webhook();
        w1.setId(10L);
        w1.setFreelanceId(100L);
        w1.setActive(true);
        w1.setUrl("https://hooks.example.test/ok");
        w1.setSecret("sec");

        Freelance f1 = new Freelance();
        f1.setId(100L);
        f1.setEmail("owner@example.test");
        User inactiveUser = new User();
        inactiveUser.setEmail("owner@example.test");
        inactiveUser.setDisabledAt(LocalDateTime.of(2026, 11, 1, 10, 0));

        when(deliveries.findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
            eq(WebhookDeliveryStatus.PENDING), eq(NOW), any(Pageable.class))).thenReturn(List.of(d1));
        when(webhooks.findAllById(Set.of(10L))).thenReturn(List.of(w1));
        when(freelances.findAllById(Set.of(100L))).thenReturn(List.of(f1));
        when(users.findByEmailsIgnoringCase(Set.of("owner@example.test"))).thenReturn(List.of(inactiveUser));
        when(deliveries.findById(1L)).thenReturn(Optional.of(d1));

        assertThat(job.deliverDue()).isEqualTo(1);
        assertThat(d1.getStatus()).isEqualTo(WebhookDeliveryStatus.FAILED);
    }

    @Test
    void coversContactEmailScheduleServiceBatchedSendDue() {
        ScheduledContactEmailRepository scheduled = mock(ScheduledContactEmailRepository.class);
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactEmailService emails = mock(ContactEmailService.class);
        UserRepository users = mock(UserRepository.class);

        ContactEmailScheduleService svc = new ContactEmailScheduleService(
            scheduled, contacts, interactions, emails, Clock.fixed(NOW, ZoneOffset.UTC), new TransactionTemplate(noopTx()));
        svc.setUsers(users);

        User activeUser = new User();
        activeUser.setId(10L);
        User disabledUser = new User();
        disabledUser.setId(11L);
        disabledUser.setDisabledAt(LocalDateTime.of(2026, 11, 1, 10, 0));

        Contact activeContact = new Contact();
        activeContact.setId(20L);
        Contact dncContact = new Contact();
        dncContact.setId(21L);
        dncContact.setDoNotContact(true);

        ScheduledContactEmail okEmail = new ScheduledContactEmail();
        okEmail.setId(1L);
        okEmail.setUserId(10L);
        okEmail.setFreelanceId(1L);
        okEmail.setContact(activeContact);
        okEmail.setSubject("Hello");
        okEmail.setBody("Body");

        ScheduledContactEmail inactiveOwnerEmail = new ScheduledContactEmail();
        inactiveOwnerEmail.setId(2L);
        inactiveOwnerEmail.setUserId(11L);
        inactiveOwnerEmail.setFreelanceId(1L);
        inactiveOwnerEmail.setContact(activeContact);

        ScheduledContactEmail dncEmail = new ScheduledContactEmail();
        dncEmail.setId(3L);
        dncEmail.setUserId(10L);
        dncEmail.setFreelanceId(1L);
        dncEmail.setContact(dncContact);

        when(scheduled.findDue(any(), any(), any())).thenReturn(List.of(1L, 2L, 3L));
        when(scheduled.claim(anyLong(), any(), any())).thenReturn(1);
        when(scheduled.findWithContactByIdIn(List.of(1L, 2L, 3L))).thenReturn(List.of(okEmail, inactiveOwnerEmail, dncEmail));
        when(users.findAllById(anyCollection())).thenReturn(List.of(activeUser, disabledUser));
        when(interactions.exchangesOf(anyCollection())).thenReturn(Map.of(20L, List.of(), 21L, List.of()));
        when(scheduled.findById(anyLong())).thenReturn(Optional.of(okEmail));

        svc.sendDue();
        verify(emails).send(eq(10L), eq(1L), eq(20L), any());
        verify(emails, never()).send(eq(11L), anyLong(), anyLong(), any());
        verify(emails, never()).send(eq(10L), eq(1L), eq(21L), any());
    }

    @Test
    void coversContactPrivacyServiceWithNullOptionalReposAndBlankIdentityFields() {
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactRelationRepository relations = mock(ContactRelationRepository.class);
        ContactService contactService = mock(ContactService.class);
        AccountEventService events = mock(AccountEventService.class);

        ContactPrivacyService svc = new ContactPrivacyService(
            contacts, interactions, relations, contactService, events, Clock.fixed(NOW, ZoneOffset.UTC));
        svc.setTransactions(Transactions.inline());

        Freelance ws = new Freelance();
        ws.setId(5L);
        Contact blankContact = new Contact();
        blankContact.setId(9L);
        blankContact.setFreelance(ws);
        blankContact.setFirstName("   ");
        blankContact.setEmail("   ");

        when(contacts.findById(9L)).thenReturn(Optional.of(blankContact));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(9L)).thenReturn(List.of());
        when(relations.findInvolving(List.of(9L))).thenReturn(List.of());

        var exported = svc.personalData(9L, 1L);
        assertThat(exported.exchanges()).isEmpty();

        svc.erase(9L, 1L);
        verify(contactService).delete(9L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void coversWorkspaceWaveImportSectionsValidationAndNullProjectBranches() {
        Validator validator = mock(Validator.class);
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        when(violation.getMessage()).thenReturn("invalid");
        ImportExtendedWriters extended = mock(ImportExtendedWriters.class);

        UnavailabilityService unavail = mock(UnavailabilityService.class);
        when(unavail.list(1L)).thenReturn(List.of());
        when(extended.getUnavailability()).thenReturn(unavail);

        ProjectReferralService referrals = mock(ProjectReferralService.class);
        when(referrals.summary(1L)).thenReturn(new ProjectReferralDtos.Summary(List.of(), BigDecimal.ZERO, BigDecimal.ZERO));
        when(extended.getProjectReferrals()).thenReturn(referrals);

        ForfaitTrackingService forfait = mock(ForfaitTrackingService.class);
        when(forfait.exportMilestones(1L)).thenReturn(List.of());
        when(forfait.exportTimeEntries(1L)).thenReturn(List.of());
        when(extended.getForfaitTracking()).thenReturn(forfait);

        WorkspaceImportFile file = mock(WorkspaceImportFile.class);
        when(file.unavailabilityPeriods()).thenReturn(List.of(
            new UnavailabilityDtos.PeriodView(1L, LocalDate.of(2026, 5, 10), LocalDate.of(2026, 5, 5),
                UnavailabilityKind.VACATION, "Reversed", true, true, 0, 0L),
            new UnavailabilityDtos.PeriodView(2L, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 3),
                UnavailabilityKind.VACATION, "Valid", true, true, 3, 0L)
        ));
        ProjectReferralDtos.Referral refData = new ProjectReferralDtos.Referral(
            "Alice", ReferralDirection.I_RECEIVE, null, null, ReferralStatus.PROMISED, null, null, 0L);
        when(file.projectReferrals()).thenReturn(List.of(
            new ProjectReferralDtos.View(999L, "Role", "Client", refData, 0, BigDecimal.ZERO, null),
            new ProjectReferralDtos.View(10L, "Role", "Client", refData, 0, BigDecimal.ZERO, null),
            new ProjectReferralDtos.View(10L, "Role", "Client", refData, 0, BigDecimal.ZERO, null)
        ));
        when(file.projectMilestones()).thenReturn(List.of(
            new ForfaitTrackingDtos.MilestoneView(1L, 999L, "Missing project", BigDecimal.TEN, BigDecimal.TEN,
                LocalDate.now(), MilestoneStatus.PLANNED, null, 0, 0L),
            new ForfaitTrackingDtos.MilestoneView(2L, 10L, "Invalid milestone", BigDecimal.TEN, BigDecimal.TEN,
                LocalDate.now(), MilestoneStatus.PLANNED, null, 0, 0L)
        ));
        when(file.projectTimeEntries()).thenReturn(List.of(
            new ForfaitTrackingDtos.TimeEntryView(1L, 999L, LocalDate.now(), BigDecimal.ONE, "Missing project"),
            new ForfaitTrackingDtos.TimeEntryView(2L, 10L, LocalDate.now(), BigDecimal.ONE, "Invalid entry")
        ));

        when(validator.validate(any())).thenAnswer(inv -> {
            Object arg = inv.getArgument(0);
            if (arg instanceof ForfaitTrackingDtos.MilestoneWrite || arg instanceof ForfaitTrackingDtos.TimeEntryWrite) {
                return Set.of(violation);
            }
            return Set.of();
        });

        WorkspaceWaveImportSections sections = new WorkspaceWaveImportSections(
            1L, extended, validator, false, Map.of(), Map.of(10L, 10L));
        java.util.List<WorkspaceImportReport.Section> report = new java.util.ArrayList<>();
        sections.run(report, file);
        assertThat(report).isNotEmpty();
        assertThat(report.stream().anyMatch(s -> s.kind() == WorkspaceImportReport.Kind.UNAVAILABILITY_PERIODS && s.invalid() == 1)).isTrue();
        assertThat(report.stream().anyMatch(s -> s.kind() == WorkspaceImportReport.Kind.PROJECT_REFERRALS && s.invalid() == 1 && s.duplicates() == 1)).isTrue();
        assertThat(report.stream().anyMatch(s -> s.kind() == WorkspaceImportReport.Kind.PROJECT_MILESTONES && s.invalid() == 2)).isTrue();
        assertThat(report.stream().anyMatch(s -> s.kind() == WorkspaceImportReport.Kind.PROJECT_TIME_ENTRIES && s.invalid() == 2)).isTrue();
    }

    @Test
    void coversAutopilotRunNightlyEmptyAndBatchedFreelanceLookup() {
        UserRepository users = mock(UserRepository.class);
        FreelanceRepository freelances = mock(FreelanceRepository.class);
        AutopilotService svc = new AutopilotService(
            users, freelances, null, null, null, null, null, null, null, null, null, null, null,
            Clock.fixed(NOW, ZoneOffset.UTC));

        when(users.findByAutopilotTrue()).thenReturn(List.of());
        svc.runNightly();
        verify(freelances, never()).findByEmailIn(anyCollection());

        User u1 = new User();
        u1.setId(1L);
        u1.setEmail("u1@test.dev");
        u1.setAutopilot(true);
        when(users.findByAutopilotTrue()).thenReturn(List.of(u1));
        when(freelances.findByEmailIn(List.of("u1@test.dev"))).thenReturn(List.of());
        when(users.claimAutopilotRun(eq(1L), any())).thenReturn(0);
        svc.runNightly();
        verify(freelances).findByEmailIn(List.of("u1@test.dev"));
    }
}
