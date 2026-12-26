package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.AutopilotDraft;
import dev.swirlit.indezy.model.AutopilotPack;
import dev.swirlit.indezy.model.CompanyWatch;
import dev.swirlit.indezy.model.InboxEmail;
import dev.swirlit.indezy.model.NetworkCommunityMember;
import dev.swirlit.indezy.model.NetworkFile;
import dev.swirlit.indezy.model.NetworkFollowRequest;
import dev.swirlit.indezy.model.NetworkHeld;
import dev.swirlit.indezy.model.NetworkIdeaVote;
import dev.swirlit.indezy.model.NetworkInvitation;
import dev.swirlit.indezy.model.NetworkMeetup;
import dev.swirlit.indezy.model.NetworkMeetupAttendee;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkMessageReaction;
import dev.swirlit.indezy.model.NetworkMissionTake;
import dev.swirlit.indezy.model.NetworkPollVote;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDismissal;
import dev.swirlit.indezy.model.NetworkPostVersion;
import dev.swirlit.indezy.model.NetworkReport;
import dev.swirlit.indezy.model.NetworkRestriction;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.OfferVerdict;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.AutopilotPackRepository;
import dev.swirlit.indezy.repository.CompanyWatchRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkFileRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkHeldRepository;
import dev.swirlit.indezy.repository.NetworkIdeaVoteRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageReactionRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import dev.swirlit.indezy.repository.NetworkPostDismissalRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkPostVersionRepository;
import dev.swirlit.indezy.repository.NetworkReportRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Batch27aExportAndInstructionTest {

    @Test
    void networkDataExportMapsEverySectionWithData() {
        NetworkMemberRepository members = mock(NetworkMemberRepository.class);
        NetworkMeetupRepository meetups = mock(NetworkMeetupRepository.class);
        NetworkMeetupAttendeeRepository attendees = mock(NetworkMeetupAttendeeRepository.class);
        NetworkInvitationRepository invitations = mock(NetworkInvitationRepository.class);
        NetworkRestrictionRepository restrictions = mock(NetworkRestrictionRepository.class);
        NetworkReportRepository reports = mock(NetworkReportRepository.class);
        NetworkFollowRequestRepository followRequests = mock(NetworkFollowRequestRepository.class);
        NetworkCommunityMemberRepository communities = mock(NetworkCommunityMemberRepository.class);
        NetworkIdeaVoteRepository ideaVotes = mock(NetworkIdeaVoteRepository.class);
        NetworkPollVoteRepository pollVotes = mock(NetworkPollVoteRepository.class);
        NetworkMissionTakeRepository missionTakes = mock(NetworkMissionTakeRepository.class);
        NetworkMessageReactionRepository reactions = mock(NetworkMessageReactionRepository.class);
        NetworkPostDismissalRepository dismissals = mock(NetworkPostDismissalRepository.class);
        NetworkHeldRepository held = mock(NetworkHeldRepository.class);
        NetworkPostRepository posts = mock(NetworkPostRepository.class);
        NetworkPostVersionRepository versions = mock(NetworkPostVersionRepository.class);
        NetworkFileRepository files = mock(NetworkFileRepository.class);
        NetworkReviewVoteRepository reviewVotes = mock(NetworkReviewVoteRepository.class);
        CompanyWatchRepository companyWatches = mock(CompanyWatchRepository.class);

        NetworkRestriction res = new NetworkRestriction();
        res.setTargetId(2L);
        NetworkFollowRequest fr = new NetworkFollowRequest();
        fr.setMemberId(3L);
        NetworkMember m2 = new NetworkMember();
        m2.setUserId(2L);
        m2.setHandle("bob");
        NetworkMember m3 = new NetworkMember();
        m3.setUserId(3L);
        m3.setHandle("carol");
        NetworkPost post = new NetworkPost();
        post.setId(10L);
        NetworkPostVersion ver = new NetworkPostVersion();
        ver.setPostId(10L);
        ver.setText("v1");
        NetworkFile file = new NetworkFile();
        file.setFileName("a.pdf");
        CompanyWatch watch = new CompanyWatch();
        watch.setCompanyKey("name:acme");
        watch.setCompanyName("Acme");

        when(restrictions.findByOwnerId(1L)).thenReturn(List.of(res));
        when(followRequests.findByRequesterIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(fr));
        when(members.findByUserIdIn(any())).thenReturn(List.of(m2, m3));
        when(posts.findByAuthorIdInOrderByCreatedAtDescIdDesc(eq(List.of(1L)), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(post)));
        when(meetups.findByOrganizerIdOrderByStartsAtAsc(1L)).thenReturn(List.of(new NetworkMeetup()));
        when(attendees.findByUserId(1L)).thenReturn(List.of(new NetworkMeetupAttendee()));
        when(invitations.findByInviterIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(new NetworkInvitation()));
        when(reports.findByReporterIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(new NetworkReport()));
        when(communities.findByUserIdAndRemovedFalse(1L)).thenReturn(List.of(new NetworkCommunityMember()));
        NetworkIdeaVote ideaVote = new NetworkIdeaVote();
        ideaVote.setIdeaId(11L);
        NetworkPostDismissal dismissal = new NetworkPostDismissal();
        dismissal.setPostId(12L);
        NetworkReviewVote reviewVote = new NetworkReviewVote();
        reviewVote.setReviewId(13L);
        when(ideaVotes.findByUserId(1L)).thenReturn(List.of(ideaVote));
        when(pollVotes.findByUserId(1L)).thenReturn(List.of(new NetworkPollVote()));
        when(missionTakes.findByUserId(1L)).thenReturn(List.of(new NetworkMissionTake()));
        when(reactions.findByUserId(1L)).thenReturn(List.of(new NetworkMessageReaction()));
        when(dismissals.findByUserId(1L)).thenReturn(List.of(dismissal));
        when(held.findByAuthorIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(new NetworkHeld()));
        when(versions.findByPostIdInOrderByCreatedAtAsc(List.of(10L))).thenReturn(List.of(ver));
        when(files.findByOwnerIdOrderByCreatedAtAsc(1L)).thenReturn(List.of(file));
        when(reviewVotes.findByUserId(1L)).thenReturn(List.of(reviewVote));
        when(companyWatches.findByUserIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(watch));

        NetworkDataExport exporter = new NetworkDataExport(members, meetups, attendees, invitations, restrictions,
            reports, followRequests, communities, ideaVotes, pollVotes, missionTakes, reactions, dismissals, held,
            posts, versions, files);
        exporter.setReviewVotes(reviewVotes);
        exporter.setCompanyWatches(companyWatches);

        NetworkDataExport.Export out = exporter.export(1L);
        assertThat(out.followRequestsSent()).containsExactly("carol");
        assertThat(List.of(out.eventsOrganized(), out.eventsAnswered(), out.invitationsSent(), out.blocksAndMutes(),
            out.reportsMade(), out.communities(), out.ideasVotedFor(), out.pollVotes(), out.missionsTaken(),
            out.messageReactions(), out.postsSetAside(), out.heldForModeration(), out.earlierPostVersions(),
            out.files(), out.reviewHelpfulVotes(), out.watchedCompanies()))
            .allSatisfy(section -> assertThat(section).hasSize(1));
    }

    @Test
    void aiDataExportMapsEverySectionWithData() {
        OfferVerdictRepository verdicts = mock(OfferVerdictRepository.class);
        AutopilotDraftRepository drafts = mock(AutopilotDraftRepository.class);
        AutopilotPackRepository packs = mock(AutopilotPackRepository.class);
        InboxEmailRepository inbox = mock(InboxEmailRepository.class);

        when(verdicts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(5L), any()))
            .thenReturn(List.of(new OfferVerdict()));
        when(drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(5L), any()))
            .thenReturn(List.of(new AutopilotDraft()));
        when(packs.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(eq(5L), any()))
            .thenReturn(List.of(new AutopilotPack()));
        when(inbox.findByFreelanceIdOrderByCreatedAtAsc(5L)).thenReturn(List.of(new InboxEmail()));

        AiDataExport.Export out = new AiDataExport(verdicts, drafts, packs, inbox).export(5L);
        assertThat(out.offerVerdicts()).hasSize(1);
        assertThat(out.autopilotDrafts()).hasSize(1);
        assertThat(out.autopilotPacks()).hasSize(1);
        assertThat(out.inboxEmails()).hasSize(1);
    }
}
