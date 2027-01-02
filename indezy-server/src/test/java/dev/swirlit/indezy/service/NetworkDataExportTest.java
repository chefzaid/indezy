package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.CompanyWatch;
import dev.swirlit.indezy.model.NetworkFollowRequest;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkRestriction;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.enums.NetworkRestrictionKind;
import dev.swirlit.indezy.repository.CompanyWatchRepository;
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
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NetworkDataExportTest {

    @Test
    void coversNullOptionalReposPopulatedRestrictionsAndNullExportCollections() {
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

        NetworkDataExport export = new NetworkDataExport(
            members, meetups, attendees, invitations, restrictions, reports, followRequests,
            communities, ideaVotes, pollVotes, missionTakes, reactions, dismissals, held, posts, versions, files);

        // Compact constructor null guards for meetupComments, reviewHelpfulVotes, watchedCompanies, ideasAuthored, pagesViewed, conversationMemberships & communitiesCreated
        var nullExtras = new NetworkDataExport.Export(
            List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            null, null, null, null, null, null);
        assertThat(nullExtras.meetupComments()).isEmpty();
        assertThat(nullExtras.reviewHelpfulVotes()).isEmpty();
        assertThat(nullExtras.watchedCompanies()).isEmpty();
        assertThat(nullExtras.ideasAuthored()).isEmpty();
        assertThat(nullExtras.pagesViewed()).isEmpty();
        assertThat(nullExtras.conversationMemberships()).isEmpty();
        assertThat(nullExtras.communitiesCreated()).isEmpty();

        // Non-empty restrictions & followRequests + null optional reviewVotes/companyWatches repos
        NetworkRestriction r = new NetworkRestriction();
        r.setTargetId(2L);
        r.setKind(NetworkRestrictionKind.MUTE);
        NetworkFollowRequest fr = new NetworkFollowRequest();
        fr.setMemberId(3L);
        NetworkMember m2 = new NetworkMember();
        m2.setUserId(2L);
        m2.setHandle("bob");
        NetworkMember m3 = new NetworkMember();
        m3.setUserId(3L);
        m3.setHandle("claire");

        when(restrictions.findByOwnerId(1L)).thenReturn(List.of(r));
        when(followRequests.findByRequesterIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(fr));
        when(members.findByUserIdIn(Set.of(2L, 3L))).thenReturn(List.of(m2, m3));
        when(posts.findByAuthorIdInOrderByCreatedAtDescIdDesc(eq(List.of(1L)), any()))
            .thenReturn(org.springframework.data.domain.Page.empty());

        NetworkDataExport.Export withoutExtras = export.export(1L);
        assertThat(withoutExtras.blocksAndMutes()).singleElement()
            .satisfies(entry -> assertThat(entry.handle()).isEqualTo("bob"));
        assertThat(withoutExtras.followRequestsSent()).containsExactly("claire");
        assertThat(withoutExtras.reviewHelpfulVotes()).isEmpty();
        assertThat(withoutExtras.watchedCompanies()).isEmpty();

        // Wired optional repos return mapped review votes and watched companies
        NetworkReviewVoteRepository reviewVotes = mock(NetworkReviewVoteRepository.class);
        CompanyWatchRepository companyWatches = mock(CompanyWatchRepository.class);
        NetworkReviewVote vote = new NetworkReviewVote();
        vote.setReviewId(44L);
        CompanyWatch watch = new CompanyWatch();
        watch.setCompanyKey("siren:123456789");
        watch.setCompanyName("Acme");
        watch.setSiren("123456789");
        when(reviewVotes.findByUserId(1L)).thenReturn(List.of(vote));
        when(companyWatches.findByUserIdOrderByCreatedAtDescIdDesc(1L)).thenReturn(List.of(watch));
        export.setReviewVotes(reviewVotes);
        export.setCompanyWatches(companyWatches);

        NetworkDataExport.Export withExtras = export.export(1L);
        assertThat(withExtras.reviewHelpfulVotes()).containsExactly(44L);
        assertThat(withExtras.watchedCompanies()).singleElement()
            .satisfies(w -> assertThat(w.companyName()).isEqualTo("Acme"));
    }
}
