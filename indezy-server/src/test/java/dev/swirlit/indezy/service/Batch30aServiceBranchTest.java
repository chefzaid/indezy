package dev.swirlit.indezy.service;

import dev.swirlit.indezy.admin.AdminService;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.dto.TrainingDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Expense;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.NetworkConversation;
import dev.swirlit.indezy.model.NetworkConversationMember;
import dev.swirlit.indezy.model.NetworkIdea;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.Quote;
import dev.swirlit.indezy.model.SavedOfferSearch;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.model.Training;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ExpenseCategory;
import dev.swirlit.indezy.model.enums.InvoiceCurrency;
import dev.swirlit.indezy.model.enums.SavedSearchEmails;
import dev.swirlit.indezy.repository.ActivityReportRepository;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ExpenseRepository;
import dev.swirlit.indezy.repository.FreelanceRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkFollowRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkIdeaVoteRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SavedOfferSearchRepository;
import dev.swirlit.indezy.repository.SupportAttachmentRepository;
import dev.swirlit.indezy.repository.SupportRequestRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Batch30aServiceBranchTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void coversWebhookPayloadsSourceRecentAttemptsTrainingAndNetworkHelpers() throws Exception {
        // WebhookPayloads: quote with null currency & explicit USD currency
        Quote qNull = new Quote();
        qNull.setId(1L);
        qNull.setCurrency(null);
        qNull.setLines(List.of());
        assertThat(WebhookPayloads.quote(qNull).get("currency")).isEqualTo("EUR");
        Quote qUsd = new Quote();
        qUsd.setId(2L);
        qUsd.setCurrency(InvoiceCurrency.USD);
        qUsd.setLines(List.of());
        assertThat(WebhookPayloads.quote(qUsd).get("currency")).isEqualTo("USD");

        // SourceService.requireUniqueName: null and blank names short-circuit
        SourceService srcSvc = new SourceService(null, null, null, null);
        ReflectionTestUtils.invokeMethod(srcSvc, "requireUniqueName", 1L, null, null);
        ReflectionTestUtils.invokeMethod(srcSvc, "requireUniqueName", 1L, "   ", null);

        // RecentAttempts.Window.expired: empty times deque returns true immediately
        Class<?> winClass = Class.forName("dev.swirlit.indezy.service.RecentAttempts$Window");
        var winCtor = winClass.getDeclaredConstructor();
        winCtor.setAccessible(true);
        Object emptyWin = winCtor.newInstance();
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(emptyWin, "expired", Instant.now(FIXED_CLOCK))).isTrue();

        // TrainingService: certification with certifiedOn != null & expiresOn == null, and vice versa
        Training t = new Training();
        var certNoExpiry = new TrainingDtos.Details(
            "AWS", "Amazon", null, null, null, null, "AWS SAA", LocalDate.of(2025, 1, 1), null,
            null, null, null, null, null, null);
        ReflectionTestUtils.invokeMethod(TrainingService.class, "apply", t, certNoExpiry);
        var expiryNoCertDate = new TrainingDtos.Details(
            "AWS", "Amazon", null, null, null, null, "AWS SAA", null, LocalDate.of(2028, 1, 1),
            null, null, null, null, null, null);
        ReflectionTestUtils.invokeMethod(TrainingService.class, "apply", t, expiryNoCertDate);
        assertThat(t.getCertificationExpiresOn()).isEqualTo(LocalDate.of(2028, 1, 1));

        // NetworkDraftService.filesFor(null) with non-null files service
        NetworkDraftService draftSvc = new NetworkDraftService(null, null, null, null, FIXED_CLOCK);
        ReflectionTestUtils.setField(draftSvc, "files", mock(NetworkFileService.class));
        assertThat((List<?>) ReflectionTestUtils.invokeMethod(draftSvc, "filesFor", (Object) null)).isEmpty();

        // NetworkPipelineService.assignActiveSeason when seasonId is already set
        NetworkPipelineService pipeSvc = new NetworkPipelineService(null, null, null, null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(pipeSvc, "seasonService", mock(SeasonService.class));
        ProjectDto withSeason = new ProjectDto();
        withSeason.setSeasonId(42L);
        ReflectionTestUtils.invokeMethod(pipeSvc, "assignActiveSeason", withSeason, 7L);
        assertThat(withSeason.getSeasonId()).isEqualTo(42L);
    }

    @Test
    void coversNetworkNoticeConversationsMessageModerationNotificationAndIdeas() throws Exception {
        // NetworkNoticeEmailService.describe: member with empty emailed notifications
        UserRepository userRepo = mock(UserRepository.class);
        NetworkMemberRepository memberRepo = mock(NetworkMemberRepository.class);
        User user = new User();
        user.setId(5L);
        user.setLanguagePreference("fr");
        when(userRepo.findByMessageEmailToken("tok")).thenReturn(Optional.of(user));
        NetworkMember quiet = new NetworkMember();
        quiet.setUserId(5L);
        quiet.setNotificationsEmailed("");
        when(memberRepo.findByUserId(5L)).thenReturn(Optional.of(quiet));
        NetworkNoticeEmailService noticeEmailSvc = new NetworkNoticeEmailService(
            null, memberRepo, null, null, null, null, null, userRepo, null, null, null, null, FIXED_CLOCK);
        assertThat(noticeEmailSvc.describe("tok").subscribed()).isFalse();

        // NetworkConversations.seenAt: group == null && otherId == null returns null
        NetworkConversations convs = new NetworkConversations(null, memberRepo, null, null, null, null, FIXED_CLOCK, null);
        Class<?> seenClass = Class.forName("dev.swirlit.indezy.service.NetworkConversations$Seen");
        var seenCtor = seenClass.getDeclaredConstructors()[0];
        seenCtor.setAccessible(true);
        Object seenNoOther = seenCtor.newInstance(new NetworkConversation(), null, null, null);
        assertThat((Object) ReflectionTestUtils.invokeMethod(convs, "seenAt", seenNoOther, new NetworkConversationMember())).isNull();

        // NetworkMessageService.take: deleted message with non-null card throws InvalidStateException
        NetworkMessageRepository msgRepo = mock(NetworkMessageRepository.class);
        NetworkConversationMemberRepository partRepo = mock(NetworkConversationMemberRepository.class);
        NetworkMessage deletedWithCard = new NetworkMessage();
        deletedWithCard.setId(10L);
        deletedWithCard.setConversationId(20L);
        deletedWithCard.setCard(new dev.swirlit.indezy.model.NetworkOpportunityCard());
        deletedWithCard.setDeletedAt(Instant.now(FIXED_CLOCK));
        var convRepo = mock(dev.swirlit.indezy.repository.NetworkConversationRepository.class);
        when(convRepo.findById(20L)).thenReturn(Optional.of(new NetworkConversation()));
        when(msgRepo.findById(10L)).thenReturn(Optional.of(deletedWithCard));
        when(partRepo.findByConversationIdAndUserId(20L, 5L)).thenReturn(Optional.of(new NetworkConversationMember()));
        NetworkMessageService msgSvc = new NetworkMessageService(
            mock(NetworkService.class), convs, mock(NetworkConversationService.class), null, convRepo, partRepo, msgRepo,
            null, null, null, null, null, FIXED_CLOCK);
        assertThatThrownBy(() -> msgSvc.take(5L, 10L)).isInstanceOf(InvalidStateException.class);

        // NetworkModerationService.sanctioned: member missing from users map -> party == null
        NetworkMember banned = new NetworkMember();
        banned.setUserId(99L);
        banned.setHandle("ghost");
        banned.setBannedAt(Instant.now(FIXED_CLOCK));
        when(memberRepo.findSanctioned(any())).thenReturn(List.of(banned));
        when(userRepo.findAllById(any())).thenReturn(List.of());
        NetworkModerationService modSvc = new NetworkModerationService(
            null, null, null, null, null, null, null, null, null, null, null, memberRepo, null, userRepo, null, FIXED_CLOCK, null, null);
        assertThat(modSvc.sanctioned().getFirst().name()).isNull();

        // NetworkNotificationService.lockedAuthorsFor: post with null authorId skipped
        NetworkNotificationService notifSvc = new NetworkNotificationService(
            null, null, null, null, memberRepo, null, null, null, null);
        ReflectionTestUtils.setField(notifSvc, "followRepository", mock(NetworkFollowRepository.class));
        NetworkPost anonPost = new NetworkPost();
        anonPost.setAuthorId(null);
        assertThat((Set<?>) ReflectionTestUtils.invokeMethod(
            NetworkNotificationAssembler.class, "lockedAuthorsFor", notifSvc, 5L, List.of(anonPost))).isEmpty();

        // NetworkIdeaService.list: more ideas than page size sets hasMore = true
        NetworkIdeaRepository ideaRepo = mock(NetworkIdeaRepository.class);
        NetworkIdeaVoteRepository voteRepo = mock(NetworkIdeaVoteRepository.class);
        List<NetworkIdea> manyIdeas = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            NetworkIdea idea = new NetworkIdea();
            idea.setId((long) i + 1);
            idea.setTitle("Idea " + i);
            idea.setCreatedAt(LocalDateTime.of(2026, 6, 1, 10, 0).plusMinutes(i));
            manyIdeas.add(idea);
        }
        when(ideaRepo.findTop2000ByStatusNotOrderByCreatedAtDescIdDesc(any())).thenReturn(manyIdeas);
        when(voteRepo.ideasOf(5L)).thenReturn(List.of());
        NetworkIdeaService ideaSvc = new NetworkIdeaService(
            mock(NetworkService.class), ideaRepo, voteRepo, memberRepo, null, null, mock(AdminService.class), FIXED_CLOCK);
        assertThat(ideaSvc.list(5L, NetworkIdeaService.Order.NEW, null, null, 0).more()).isTrue();
    }

    @Test
    void coversInboundEmailSavedSearchSupportAndYearlyReviewBranches() {
        // InboundEmailService.recordDeliveryProblem: bounce message > 255 chars truncated
        ContactRepository contactRepo = mock(ContactRepository.class);
        Contact c = new Contact();
        when(contactRepo.findByLowerEmailIn(List.of("bob@example.com"))).thenReturn(List.of(c));
        Transactions tx = mock(Transactions.class);
        when(tx.write(any())).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        InboundEmailService inbound = new InboundEmailService(null, null, null, null, null, FIXED_CLOCK, tx);
        ReflectionTestUtils.setField(inbound, "contacts", contactRepo);
        String longMsg = "B".repeat(300);
        var data = JsonMapper.builder().build().readTree(
            "{\"to\":[\"bob@example.com\"],\"bounce\":{\"message\":\"" + longMsg + "\"}}");
        ReflectionTestUtils.invokeMethod(inbound, "recordDeliveryProblem", "email.bounced", data);
        assertThat(c.getEmailBounceReason()).hasSize(255);
        verify(contactRepo).saveAllAndFlush(List.of(c));

        // SavedSearchEmailService.claim: active user with emailVerified == false returns null
        SavedOfferSearchRepository searchRepo = mock(SavedOfferSearchRepository.class);
        SavedOfferSearch search = new SavedOfferSearch();
        search.setId(1L);
        search.setEmailFrequency(SavedSearchEmails.DAILY);
        Freelance ws = new Freelance();
        ws.setId(7L);
        ws.setEmail("unverified@example.com");
        search.setFreelance(ws);
        when(searchRepo.findById(1L)).thenReturn(Optional.of(search));
        UserRepository userRepo = mock(UserRepository.class);
        User unverified = new User();
        unverified.setEmailVerified(false);
        when(userRepo.findByEmail("unverified@example.com")).thenReturn(Optional.of(unverified));
        SavedSearchEmailService savedEmailSvc = new SavedSearchEmailService(searchRepo, null, null, null, null, null, FIXED_CLOCK);
        ReflectionTestUtils.setField(savedEmailSvc, "users", userRepo);
        assertThat((Object) ReflectionTestUtils.invokeMethod(savedEmailSvc, "claim", 1L, Instant.now(FIXED_CLOCK))).isNull();

        // SupportService.received: query filter with null email on support item
        SupportRequestRepository reqRepo = mock(SupportRequestRepository.class);
        SupportAttachmentRepository attRepo = mock(SupportAttachmentRepository.class);
        SupportRequest sr = new SupportRequest();
        sr.setId(1L);
        sr.setKind(SupportRequest.Kind.values()[0]);
        sr.setSubject("Subj");
        sr.setDescription("Desc");
        sr.setUserId(null);
        sr.setVisitorEmail(null);
        when(reqRepo.findForAdministrators(any())).thenReturn(List.of(sr));
        when(userRepo.findAllById(any())).thenReturn(List.of());
        SupportService supportSvc = new SupportService(
            reqRepo, attRepo, null, userRepo, mock(AdminService.class), null, null, FIXED_CLOCK, null);
        assertThat(supportSvc.received(1L, null, "nomatch")).isEmpty();

        // YearlyReviewService: expense in target year with vat == null
        ProjectRepository projRepo = mock(ProjectRepository.class);
        ActivityReportRepository repRepo = mock(ActivityReportRepository.class);
        ClientRepository clientRepo = mock(ClientRepository.class);
        ContactInteractionRepository intRepo = mock(ContactInteractionRepository.class);
        FreelanceRepository frRepo = mock(FreelanceRepository.class);
        ExpenseRepository expRepo = mock(ExpenseRepository.class);
        when(frRepo.findById(7L)).thenReturn(Optional.of(ws));
        when(projRepo.findByFreelanceId(7L)).thenReturn(List.of());
        when(repRepo.findByProjectFreelanceIdOrderByReportYearDescReportMonthDesc(7L)).thenReturn(List.of());
        when(clientRepo.findByFreelanceId(7L)).thenReturn(List.of());
        when(contactRepo.findByFreelanceId(7L)).thenReturn(List.of());
        when(intRepo.findByContactFreelanceIdAndOccurredOnBetween(any(), any(), any())).thenReturn(List.of());
        Expense noVatExp = new Expense();
        noVatExp.setCategory(ExpenseCategory.OTHER);
        noVatExp.setSpentOn(LocalDate.of(2026, 3, 10));
        noVatExp.setAmount(new BigDecimal("100.00"));
        noVatExp.setVat(null);
        when(expRepo.findByFreelanceIdOrderBySpentOnDescIdDesc(7L)).thenReturn(List.of(noVatExp));
        YearlyReviewService yrSvc = new YearlyReviewService(
            projRepo, repRepo, clientRepo, contactRepo, intRepo, frRepo, null, FIXED_CLOCK, tx);
        ReflectionTestUtils.setField(yrSvc, "expenses", expRepo);
        assertThat(yrSvc.review(7L, 2026).financials().expensesHt()).isEqualByComparingTo("100.00");
    }
}
