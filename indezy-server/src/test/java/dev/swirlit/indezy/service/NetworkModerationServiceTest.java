package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkModerationDtos;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.NetworkComment;
import dev.swirlit.indezy.model.NetworkHeld;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMessage;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkReport;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.AccountEventType;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkReportOutcome;
import dev.swirlit.indezy.model.enums.NetworkReportReason;
import dev.swirlit.indezy.model.enums.NetworkReportTarget;
import dev.swirlit.indezy.repository.NetworkCommentRepository;
import dev.swirlit.indezy.repository.NetworkHeldRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkReportRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NetworkModerationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

    private final NetworkService network = mock(NetworkService.class);
    private final NetworkFollowService follows = mock(NetworkFollowService.class);
    private final NetworkPostService postService = mock(NetworkPostService.class);
    private final NetworkCommentService commentService = mock(NetworkCommentService.class);
    private final NetworkMessageService messageService = mock(NetworkMessageService.class);
    private final NetworkNotificationService notices = mock(NetworkNotificationService.class);
    private final NetworkLimits limits = mock(NetworkLimits.class);
    private final NetworkReportRepository reports = mock(NetworkReportRepository.class);
    private final NetworkHeldRepository held = mock(NetworkHeldRepository.class);
    private final NetworkPostRepository posts = mock(NetworkPostRepository.class);
    private final NetworkCommentRepository comments = mock(NetworkCommentRepository.class);
    private final NetworkMemberRepository members = mock(NetworkMemberRepository.class);
    private final NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AccountEventService events = mock(AccountEventService.class);
    private final NetworkFileService files = mock(NetworkFileService.class);
    private final NetworkReviewService reviewService = mock(NetworkReviewService.class);

    private NetworkModerationService service;

    @BeforeEach
    void setUp() {
        service = new NetworkModerationService(network, follows, postService, commentService, messageService,
            notices, limits, reports, held, posts, comments, members, restrictions, users, events,
            Clock.fixed(NOW, ZoneOffset.UTC), files, reviewService);
        when(reports.findByOutcomeIsNullOrderByCreatedAtAscIdAsc(any(Pageable.class))).thenReturn(List.of());
        when(reports.findByOutcomeIsNotNullOrderByResolvedAtDescIdDesc(any(Pageable.class))).thenReturn(List.of());
        when(held.findAllByOrderByCreatedAtAscIdAsc(any(Pageable.class))).thenReturn(List.of());
        when(reviewService.held(any())).thenReturn(List.of());
    }

    @Test
    void reportingCoversCommentVisibilityDeletedMessageSelfDuplicateAndBlankDetails() {
        NetworkModerationDtos.NewReport req = new NetworkModerationDtos.NewReport(NetworkReportReason.SPAM, "   ");

        // Missing comment -> 404
        when(comments.findById(10L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.reportComment(1L, 10L, req)).isInstanceOf(ResourceNotFoundException.class);

        // Blocked author comment -> invisible -> 404
        NetworkComment comment = new NetworkComment();
        comment.setId(10L);
        comment.setPostId(20L);
        comment.setAuthorId(2L);
        comment.setText("bad");
        NetworkPost post = new NetworkPost();
        post.setId(20L);
        post.setAuthorId(3L);
        post.setText("post");
        when(comments.findById(10L)).thenReturn(Optional.of(comment));
        when(postService.readable(1L, 20L)).thenReturn(post);
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of(2L));
        assertThatThrownBy(() -> service.reportComment(1L, 10L, req)).isInstanceOf(ResourceNotFoundException.class);

        // Visible comment -> saved
        when(restrictions.blockedEitherWay(1L)).thenReturn(List.of());
        service.reportComment(1L, 10L, req);
        verify(reports).save(any(NetworkReport.class));

        // Deleted message rejected; active message saved
        NetworkMessage deletedMsg = new NetworkMessage();
        deletedMsg.setId(30L);
        deletedMsg.setSenderId(2L);
        deletedMsg.setDeletedAt(NOW);
        when(messageService.readable(1L, 30L)).thenReturn(deletedMsg);
        assertThatThrownBy(() -> service.reportMessage(1L, 30L, req)).isInstanceOf(InvalidStateException.class);

        NetworkMessage liveMsg = new NetworkMessage();
        liveMsg.setId(31L);
        liveMsg.setSenderId(2L);
        liveMsg.setText("spam");
        when(messageService.readable(1L, 31L)).thenReturn(liveMsg);
        service.reportMessage(1L, 31L, new NetworkModerationDtos.NewReport(NetworkReportReason.SPAM, null));

        // Self-report rejected
        NetworkReview selfReview = new NetworkReview();
        selfReview.setId(40L);
        selfReview.setAuthorId(1L);
        selfReview.setText("mine");
        when(reviewService.readable(1L, 40L)).thenReturn(selfReview);
        assertThatThrownBy(() -> service.reportReview(1L, 40L, req)).isInstanceOf(InvalidStateException.class);

        // Duplicate open report rejected
        NetworkMember reporter = new NetworkMember();
        reporter.setUserId(1L);
        NetworkMember target = new NetworkMember();
        target.setUserId(2L);
        when(network.requireMember(1L)).thenReturn(reporter);
        when(follows.visible(reporter, "bob")).thenReturn(target);
        when(reports.existsByReporterIdAndTargetTypeAndTargetIdAndOutcomeIsNull(1L, NetworkReportTarget.MEMBER, 2L))
            .thenReturn(true);
        assertThatThrownBy(() -> service.reportMember(1L, "bob", req)).isInstanceOf(InvalidStateException.class);
    }

    @Test
    void queueHandlesEmptyDeletedUsersNullIdsHeldItemsAndFallbackPartyLookup() {
        // Empty queue -> loadParties returns empty map immediately
        NetworkModerationDtos.Queue empty = service.queue();
        assertThat(empty.open()).isEmpty();

        NetworkReport open = new NetworkReport();
        open.setId(1L);
        open.setTargetType(NetworkReportTarget.POST);
        open.setTargetId(100L);
        open.setTargetUserId(2L);
        open.setReporterId(3L);
        open.setReason(NetworkReportReason.SPAM);

        NetworkReport resolved = new NetworkReport();
        resolved.setId(2L);
        resolved.setTargetType(NetworkReportTarget.POST);
        resolved.setTargetId(101L);
        resolved.setTargetUserId(null);
        resolved.setReporterId(null);
        resolved.setResolvedBy(9L);
        resolved.setOutcome(NetworkReportOutcome.DISMISSED);

        NetworkHeld keptItem = new NetworkHeld();
        keptItem.setId(5L);
        keptItem.setAuthorId(4L);
        keptItem.setText("held text");
        keptItem.setReasons("PII,LINK");

        when(reports.findByOutcomeIsNullOrderByCreatedAtAscIdAsc(any(Pageable.class))).thenReturn(List.of(open));
        when(reports.findByOutcomeIsNotNullOrderByResolvedAtDescIdDesc(any(Pageable.class))).thenReturn(List.of(resolved));
        when(held.findAllByOrderByCreatedAtAscIdAsc(any(Pageable.class))).thenReturn(List.of(keptItem));

        User active = new User();
        active.setId(2L);
        active.setFirstName("Alice");
        active.setLastName("Dupont");
        User deleted = new User();
        deleted.setId(3L);
        deleted.setFirstName("Gone");
        deleted.setDeletedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        when(users.findAllById(any())).thenReturn(List.of(active, deleted));

        NetworkMember m2 = new NetworkMember();
        m2.setUserId(2L);
        m2.setHandle("alice");
        when(members.findByUserIdIn(any())).thenReturn(List.of(m2));

        // reviewService.held invokes the party fallback lambda with an uncached accountId (88L)
        User extra = new User();
        extra.setId(88L);
        extra.setFirstName("Camille");
        extra.setLastName(null);
        User extraDeleted = new User();
        extraDeleted.setId(89L);
        extraDeleted.setDeletedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        when(users.findById(88L)).thenReturn(Optional.of(extra));
        when(users.findById(89L)).thenReturn(Optional.of(extraDeleted));
        when(members.findByUserId(anyLong())).thenReturn(Optional.empty());
        when(reviewService.held(any())).thenAnswer(inv -> {
            Function<Long, NetworkModerationDtos.Party> lookup = inv.getArgument(0);
            assertThat(lookup.apply(88L).name()).isEqualTo("Camille");
            assertThat(lookup.apply(89L).name()).isNull();
            return List.of();
        });

        NetworkModerationDtos.Queue q = service.queue();
        assertThat(q.open()).singleElement().satisfies(r -> {
            assertThat(r.target().name()).isEqualTo("Alice Dupont");
            assertThat(r.reporter().name()).isNull();
        });
        assertThat(q.resolved()).hasSize(1);
        assertThat(q.held()).singleElement().satisfies(h -> assertThat(h.reasons()).containsExactly("PII", "LINK"));
    }

    @Test
    void dashboardBucketsOpenAgesAndAggregatesReportedCompanies() {
        LocalDateTime now = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

        NetworkReport openRecent = new NetworkReport();
        openRecent.setTargetType(NetworkReportTarget.REVIEW);
        openRecent.setTargetId(10L);
        openRecent.setReason(NetworkReportReason.MISLEADING);
        openRecent.setCreatedAt(now.minusHours(2));

        NetworkReport openWeek = new NetworkReport();
        openWeek.setTargetType(NetworkReportTarget.REVIEW);
        openWeek.setTargetId(11L);
        openWeek.setReason(NetworkReportReason.CONFIDENTIAL);
        openWeek.setCreatedAt(now.minusDays(3));

        NetworkReport openOld = new NetworkReport();
        openOld.setTargetType(NetworkReportTarget.POST);
        openOld.setTargetId(20L);
        openOld.setReason(NetworkReportReason.SPAM);
        openOld.setCreatedAt(now.minusDays(10));

        NetworkReport closedReview = new NetworkReport();
        closedReview.setTargetType(NetworkReportTarget.REVIEW);
        closedReview.setTargetId(10L);
        closedReview.setReason(NetworkReportReason.SPAM);
        closedReview.setOutcome(NetworkReportOutcome.DISMISSED);
        closedReview.setCreatedAt(now.minusDays(2));

        when(reports.findByCreatedAtAfter(any())).thenReturn(List.of(openRecent, openWeek, openOld, closedReview));
        when(reviewService.companyName(10L)).thenReturn(Optional.of("Acme"));
        when(reviewService.companyName(11L)).thenReturn(Optional.of("Acme"));

        NetworkModerationDtos.Dashboard dash = service.dashboard(30);
        assertThat(dash.total()).isEqualTo(4);
        assertThat(dash.open()).isEqualTo(3);
        assertThat(dash.openUnderADay()).isEqualTo(1);
        assertThat(dash.openUnderAWeek()).isEqualTo(1);
        assertThat(dash.openOlder()).isEqualTo(1);
        assertThat(dash.companies()).singleElement().satisfies(c -> {
            assertThat(c.companyName()).isEqualTo("Acme");
            assertThat(c.open()).isEqualTo(2);
            assertThat(c.total()).isEqualTo(3);
        });
    }

    @Test
    void sanctionedListsBannedAndSuspendedMembersAndLiftSanctionRestoresAccess() {
        NetworkMember banned = new NetworkMember();
        banned.setUserId(10L);
        banned.setHandle("badactor");
        banned.setBannedAt(NOW.minusSeconds(60));
        banned.setActive(false);

        NetworkMember suspended = new NetworkMember();
        suspended.setUserId(11L);
        suspended.setHandle("timeout");
        suspended.setSuspendedUntil(NOW.plusSeconds(3600));

        User u10 = new User();
        u10.setId(10L);
        u10.setFirstName("Jean");
        u10.setLastName("Test");
        when(members.findSanctioned(NOW)).thenReturn(List.of(banned, suspended));
        when(users.findAllById(any())).thenReturn(List.of(u10));
        when(members.findByUserIdIn(any())).thenReturn(List.of(banned, suspended));

        List<NetworkModerationDtos.SanctionedMember> list = service.sanctioned();
        assertThat(list).hasSize(2);
        assertThat(list.get(0).banned()).isTrue();
        assertThat(list.get(0).name()).isEqualTo("Jean Test");
        assertThat(list.get(1).banned()).isFalse();
        assertThat(list.get(1).name()).isNull();

        when(members.findByUserId(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.liftSanction(1L, 99L)).isInstanceOf(ResourceNotFoundException.class);

        when(members.findByUserId(10L)).thenReturn(Optional.of(banned));
        when(members.findSanctioned(NOW)).thenReturn(List.of(suspended));
        List<NetworkModerationDtos.SanctionedMember> after = service.liftSanction(1L, 10L);
        assertThat(after).hasSize(1);
        assertThat(banned.getBannedAt()).isNull();
        assertThat(banned.getSuspendedUntil()).isNull();
        assertThat(banned.isActive()).isTrue();
        verify(events).record(10L, AccountEventType.NETWORK_SANCTIONED, "LIFTED");
    }

    @Test
    void releaseAndDecideCoverHeldFailuresAndAllModerationOutcomes() {
        // releaseReview delegates
        NetworkReviewDtos.Release rel = new NetworkReviewDtos.Release(true, null);
        service.releaseReview(1L, 50L, rel);
        verify(reviewService).release(1L, 50L, rel);

        // release post publish, comment publish, failure -> InvalidStateException, reject
        NetworkHeld heldPost = new NetworkHeld();
        heldPost.setId(1L);
        heldPost.setAuthorId(2L);
        heldPost.setText("hello");
        when(held.findById(1L)).thenReturn(Optional.of(heldPost));
        NetworkDtos.Post published = mock(NetworkDtos.Post.class);
        when(published.id()).thenReturn(77L);
        when(postService.publish(2L, "hello", null)).thenReturn(published);
        service.release(1L, 1L, true);
        verify(files).release(1L, 77L);

        NetworkHeld heldComment = new NetworkHeld();
        heldComment.setId(2L);
        heldComment.setAuthorId(2L);
        heldComment.setPostId(77L);
        heldComment.setText("reply");
        when(held.findById(2L)).thenReturn(Optional.of(heldComment));
        doThrow(new IllegalArgumentException("closed")).when(commentService).publish(2L, 77L, null, "reply");
        assertThatThrownBy(() -> service.release(1L, 2L, true)).isInstanceOf(InvalidStateException.class);

        service.release(1L, 2L, false);
        verify(files).deleteForHeld(2L);
        verify(notices).moderation(2L, NetworkNotificationType.CONTENT_REMOVED);

        // decide: REMOVED on MEMBER rejected
        NetworkReport memberReport = new NetworkReport();
        memberReport.setId(10L);
        memberReport.setTargetType(NetworkReportTarget.MEMBER);
        memberReport.setTargetId(2L);
        memberReport.setTargetUserId(2L);
        memberReport.setReporterId(3L);
        when(reports.findById(10L)).thenReturn(Optional.of(memberReport));
        assertThatThrownBy(() -> service.decide(1L, 10L,
            new NetworkModerationDtos.Decision(NetworkReportOutcome.REMOVED, "   ", null)))
            .isInstanceOf(InvalidStateException.class);

        // decide: REMOVED on MESSAGE removes message + blank note -> null
        NetworkReport msgReport = new NetworkReport();
        msgReport.setId(11L);
        msgReport.setTargetType(NetworkReportTarget.MESSAGE);
        msgReport.setTargetId(99L);
        msgReport.setTargetUserId(2L);
        msgReport.setReporterId(3L);
        when(reports.findById(11L)).thenReturn(Optional.of(msgReport));
        when(reports.findByTargetTypeAndTargetIdAndOutcomeIsNull(NetworkReportTarget.MESSAGE, 99L))
            .thenReturn(List.of(msgReport));
        service.decide(1L, 11L, new NetworkModerationDtos.Decision(NetworkReportOutcome.REMOVED, "   ", null));
        verify(messageService).removeByModerators(99L);
        assertThat(msgReport.getNote()).isNull();

        // decide: SUSPENDED with custom days and trimmed note
        NetworkReport postReport = new NetworkReport();
        postReport.setId(12L);
        postReport.setTargetType(NetworkReportTarget.POST);
        postReport.setTargetId(55L);
        postReport.setTargetUserId(2L);
        postReport.setReporterId(3L);
        NetworkMember targetMember = new NetworkMember();
        targetMember.setUserId(2L);
        when(reports.findById(12L)).thenReturn(Optional.of(postReport));
        when(reports.findByTargetTypeAndTargetIdAndOutcomeIsNull(NetworkReportTarget.POST, 55L))
            .thenReturn(List.of(postReport));
        when(members.findByUserId(2L)).thenReturn(Optional.of(targetMember));
        service.decide(1L, 12L, new NetworkModerationDtos.Decision(NetworkReportOutcome.SUSPENDED, "  cool off  ", 3));
        assertThat(postReport.getNote()).isEqualTo("cool off");
        assertThat(targetMember.getSuspendedUntil()).isNotNull();
    }

    @Test
    void decideCoversWarnedBannedDismissedAndRemovingPostReviewAndComment() {
        NetworkMember target = new NetworkMember();
        target.setUserId(2L);
        target.setActive(true);
        when(members.findByUserId(2L)).thenReturn(Optional.of(target));

        // WARNED
        NetworkReport warnReport = new NetworkReport();
        warnReport.setId(20L);
        warnReport.setTargetType(NetworkReportTarget.POST);
        warnReport.setTargetId(201L);
        warnReport.setTargetUserId(2L);
        warnReport.setReporterId(3L);
        when(reports.findById(20L)).thenReturn(Optional.of(warnReport));
        when(reports.findByTargetTypeAndTargetIdAndOutcomeIsNull(NetworkReportTarget.POST, 201L)).thenReturn(List.of(warnReport));
        service.decide(1L, 20L, new NetworkModerationDtos.Decision(NetworkReportOutcome.WARNED, null, null));
        verify(notices).moderation(2L, NetworkNotificationType.WARNED);

        // BANNED
        NetworkReport banReport = new NetworkReport();
        banReport.setId(21L);
        banReport.setTargetType(NetworkReportTarget.MEMBER);
        banReport.setTargetId(2L);
        banReport.setTargetUserId(2L);
        banReport.setReporterId(3L);
        when(reports.findById(21L)).thenReturn(Optional.of(banReport));
        when(reports.findByTargetTypeAndTargetIdAndOutcomeIsNull(NetworkReportTarget.MEMBER, 2L)).thenReturn(List.of(banReport));
        service.decide(1L, 21L, new NetworkModerationDtos.Decision(NetworkReportOutcome.BANNED, null, null));
        assertThat(target.isActive()).isFalse();
        assertThat(target.getBannedAt()).isNotNull();

        // REMOVED on COMMENT (else arm after MESSAGE)
        NetworkReport commentReport = new NetworkReport();
        commentReport.setId(22L);
        commentReport.setTargetType(NetworkReportTarget.COMMENT);
        commentReport.setTargetId(202L);
        commentReport.setTargetUserId(2L);
        commentReport.setReporterId(3L);
        NetworkComment comment = new NetworkComment();
        comment.setId(202L);
        when(reports.findById(22L)).thenReturn(Optional.of(commentReport));
        when(reports.findByTargetTypeAndTargetIdAndOutcomeIsNull(NetworkReportTarget.COMMENT, 202L)).thenReturn(List.of(commentReport));
        when(comments.findById(202L)).thenReturn(Optional.of(comment));
        service.decide(1L, 22L, new NetworkModerationDtos.Decision(NetworkReportOutcome.REMOVED, null, null));
        verify(commentService).remove(comment);

        // REMOVED on POST and REVIEW
        NetworkReport postReport = new NetworkReport();
        postReport.setId(23L);
        postReport.setTargetType(NetworkReportTarget.POST);
        postReport.setTargetId(203L);
        postReport.setTargetUserId(2L);
        postReport.setReporterId(3L);
        NetworkPost post = new NetworkPost();
        post.setId(203L);
        when(reports.findById(23L)).thenReturn(Optional.of(postReport));
        when(reports.findByTargetTypeAndTargetIdAndOutcomeIsNull(NetworkReportTarget.POST, 203L)).thenReturn(List.of(postReport));
        when(posts.findById(203L)).thenReturn(Optional.of(post));
        service.decide(1L, 23L, new NetworkModerationDtos.Decision(NetworkReportOutcome.REMOVED, null, null));
        verify(postService).remove(post);

        NetworkReport reviewReport = new NetworkReport();
        reviewReport.setId(24L);
        reviewReport.setTargetType(NetworkReportTarget.REVIEW);
        reviewReport.setTargetId(204L);
        reviewReport.setTargetUserId(2L);
        reviewReport.setReporterId(3L);
        when(reports.findById(24L)).thenReturn(Optional.of(reviewReport));
        when(reports.findByTargetTypeAndTargetIdAndOutcomeIsNull(NetworkReportTarget.REVIEW, 204L)).thenReturn(List.of(reviewReport));
        service.decide(1L, 24L, new NetworkModerationDtos.Decision(NetworkReportOutcome.REMOVED, null, null));
        verify(reviewService).remove(204L);
    }
}
