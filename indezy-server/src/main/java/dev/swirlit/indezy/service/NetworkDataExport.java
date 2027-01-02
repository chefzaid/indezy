package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkMeetupAttendance;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import dev.swirlit.indezy.model.enums.NetworkReportOutcome;
import dev.swirlit.indezy.model.enums.NetworkReportReason;
import dev.swirlit.indezy.model.enums.NetworkReportTarget;
import dev.swirlit.indezy.model.enums.NetworkRestrictionKind;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.repository.CompanyWatchRepository;
import dev.swirlit.indezy.repository.NetworkCommunityMemberRepository;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkConversationMemberRepository;
import dev.swirlit.indezy.repository.NetworkConversationRepository;
import dev.swirlit.indezy.repository.NetworkFileRepository;
import dev.swirlit.indezy.repository.NetworkFollowRequestRepository;
import dev.swirlit.indezy.repository.NetworkHeldRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkIdeaVoteRepository;
import dev.swirlit.indezy.repository.NetworkInvitationRepository;
import dev.swirlit.indezy.repository.NetworkMeetupAttendeeRepository;
import dev.swirlit.indezy.repository.NetworkMeetupCommentRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkMessageReactionRepository;
import dev.swirlit.indezy.repository.NetworkMissionTakeRepository;
import dev.swirlit.indezy.repository.NetworkPageViewRepository;
import dev.swirlit.indezy.repository.NetworkPollVoteRepository;
import dev.swirlit.indezy.repository.NetworkPostDismissalRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkPostVersionRepository;
import dev.swirlit.indezy.repository.NetworkReportRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the account did in the member network beyond its posts, comments, likes, follows and messages (see
 * docs/features.md#authentication-and-account-access): the events it organized and answered, the invitations it sent, whom it blocks or mutes,
 * what it reported, the follow requests it sent, its communities, its votes, the missions it took, its reactions to
 * messages, the posts it set aside, held for moderation or edited, and its files; never a token nor another's data.
 */
@Service
@RequiredArgsConstructor
public class NetworkDataExport {

    private final NetworkMemberRepository members;
    private final NetworkMeetupRepository meetups;
    private final NetworkMeetupAttendeeRepository attendees;
    private final NetworkInvitationRepository invitations;
    private final NetworkRestrictionRepository restrictions;
    private final NetworkReportRepository reports;
    private final NetworkFollowRequestRepository followRequests;
    private final NetworkCommunityMemberRepository communities;
    private final NetworkIdeaVoteRepository ideaVotes;
    private final NetworkPollVoteRepository pollVotes;
    private final NetworkMissionTakeRepository missionTakes;
    private final NetworkMessageReactionRepository reactions;
    private final NetworkPostDismissalRepository dismissals;
    private final NetworkHeldRepository held;
    private final NetworkPostRepository posts;
    private final NetworkPostVersionRepository versions;
    private final NetworkFileRepository files;
    private NetworkReviewVoteRepository reviewVotes;
    private CompanyWatchRepository companyWatches;
    private NetworkMeetupCommentRepository meetupComments;
    private NetworkIdeaRepository ideas;
    private NetworkPageViewRepository pageViews;
    private NetworkConversationMemberRepository conversationMembers;
    private NetworkConversationRepository conversations;
    private NetworkCommunityRepository communityRepo;

    @Autowired(required = false)
    void setCommunityRepo(NetworkCommunityRepository communityRepo) {
        this.communityRepo = communityRepo;
    }

    @Autowired(required = false)
    void setPageViews(NetworkPageViewRepository pageViews) {
        this.pageViews = pageViews;
    }

    @Autowired(required = false)
    void setConversationMembers(NetworkConversationMemberRepository conversationMembers) {
        this.conversationMembers = conversationMembers;
    }

    @Autowired(required = false)
    void setConversations(NetworkConversationRepository conversations) {
        this.conversations = conversations;
    }

    @Autowired(required = false)
    void setIdeas(NetworkIdeaRepository ideas) {
        this.ideas = ideas;
    }

    @Autowired(required = false)
    void setReviewVotes(NetworkReviewVoteRepository reviewVotes) {
        this.reviewVotes = reviewVotes;
    }

    @Autowired(required = false)
    void setCompanyWatches(CompanyWatchRepository companyWatches) {
        this.companyWatches = companyWatches;
    }

    @Autowired(required = false)
    void setMeetupComments(NetworkMeetupCommentRepository meetupComments) {
        this.meetupComments = meetupComments;
    }

    public record Event(String title, String description, LocalDateTime startsAt, LocalDateTime endsAt, Boolean online, String place, String link,
                        String tags, Boolean cancelled) {
    }

    public record Answer(Long eventId, NetworkMeetupAttendance status) {
    }

    public record Invitation(Long contactId, LocalDateTime sentAt, LocalDateTime joinedAt) {
    }

    public record Restriction(String handle, NetworkRestrictionKind kind) {
        @Override
        public String toString() {
            return "Restriction[kind=" + kind + "]";
        }
    }

    public record Report(NetworkReportTarget targetType, Long targetId, NetworkReportReason reason, String details, NetworkReportOutcome outcome,
                         LocalDateTime createdAt) {
    }

    public record Community(Long communityId, boolean moderator, boolean pending, boolean removed) {
        public Community(Long communityId, boolean moderator, boolean pending) {
            this(communityId, moderator, pending, false);
        }
    }

    public record PollVote(Long postId, int choice) {
    }

    public record MissionTaken(Long postId, Long projectId, boolean named) {
    }

    public record Reaction(Long messageId, NetworkReaction reaction) {
    }

    public record Held(String text, String reasons, LocalDateTime createdAt) {
    }

    public record Version(Long postId, String text, LocalDateTime createdAt) {
    }

    public record File(String fileName, String contentType, long sizeBytes, Long postId, Long messageId, LocalDateTime createdAt) {
    }

    public record MeetupComment(Long meetupId, String text, LocalDateTime createdAt) {
    }

    public record WatchedCompany(String companyKey, String companyName, String siren, NetworkReviewKind kind, LocalDateTime createdAt) {
        @Override
        public String toString() {
            return "WatchedCompany[companyKey=" + companyKey + ", kind=" + kind + "]";
        }
    }

    public record AuthoredIdea(Long id, String title, String body, String status, LocalDateTime createdAt) {
    }

    public record PageVisit(String memberHandle, LocalDateTime viewedAt, boolean privateVisit) {
        @Override
        public String toString() {
            return "PageVisit[viewedAt=" + viewedAt + ", privateVisit=" + privateVisit + "]";
        }
    }

    public record ConversationMembership(Long conversationId, String groupTitle, boolean muted, boolean archived, LocalDateTime lastReadAt) {
    }

    public record CreatedCommunity(Long id, String slug, String name, boolean privateCommunity, LocalDateTime createdAt) {
    }

    /** All of it, in one block of the export. */
    public record Export(List<Event> eventsOrganized, List<Answer> eventsAnswered, List<MeetupComment> meetupComments,
                         List<Invitation> invitationsSent, List<Restriction> blocksAndMutes, List<Report> reportsMade,
                         List<String> followRequestsSent, List<Community> communities, List<Long> ideasVotedFor,
                         List<PollVote> pollVotes, List<MissionTaken> missionsTaken, List<Reaction> messageReactions,
                         List<Long> postsSetAside, List<Held> heldForModeration, List<Version> earlierPostVersions, List<File> files,
                         List<Long> reviewHelpfulVotes, List<WatchedCompany> watchedCompanies, List<AuthoredIdea> ideasAuthored,
                         List<PageVisit> pagesViewed, List<ConversationMembership> conversationMemberships,
                         List<CreatedCommunity> communitiesCreated) {

        public Export {
            eventsOrganized = List.copyOf(eventsOrganized);
            eventsAnswered = List.copyOf(eventsAnswered);
            meetupComments = meetupComments == null ? List.of() : List.copyOf(meetupComments);
            invitationsSent = List.copyOf(invitationsSent);
            blocksAndMutes = List.copyOf(blocksAndMutes);
            reportsMade = List.copyOf(reportsMade);
            followRequestsSent = List.copyOf(followRequestsSent);
            communities = List.copyOf(communities);
            ideasVotedFor = List.copyOf(ideasVotedFor);
            pollVotes = List.copyOf(pollVotes);
            missionsTaken = List.copyOf(missionsTaken);
            messageReactions = List.copyOf(messageReactions);
            postsSetAside = List.copyOf(postsSetAside);
            heldForModeration = List.copyOf(heldForModeration);
            earlierPostVersions = List.copyOf(earlierPostVersions);
            files = List.copyOf(files);
            reviewHelpfulVotes = reviewHelpfulVotes == null ? List.of() : List.copyOf(reviewHelpfulVotes);
            watchedCompanies = watchedCompanies == null ? List.of() : List.copyOf(watchedCompanies);
            ideasAuthored = ideasAuthored == null ? List.of() : List.copyOf(ideasAuthored);
            pagesViewed = pagesViewed == null ? List.of() : List.copyOf(pagesViewed);
            conversationMemberships = conversationMemberships == null ? List.of() : List.copyOf(conversationMemberships);
            communitiesCreated = communitiesCreated == null ? List.of() : List.copyOf(communitiesCreated);
        }
    }

    @Transactional(readOnly = true)
    public Export export(Long userId) {
        Set<Long> others = new HashSet<>();
        var restricted = restrictions.findByOwnerId(userId);
        restricted.forEach(restriction -> others.add(restriction.getTargetId()));
        var requested = followRequests.findByRequesterIdOrderByCreatedAtDescIdDesc(userId);
        requested.forEach(request -> others.add(request.getMemberId()));
        var viewed = pageViews == null ? List.<dev.swirlit.indezy.model.NetworkPageView>of() :
            pageViews.findByViewerIdOrderByViewedAtDesc(userId);
        viewed.forEach(v -> others.add(v.getMemberId()));
        Map<Long, String> handles = new HashMap<>();
        if (!others.isEmpty()) {
            members.findByUserIdIn(others).forEach(member -> handles.put(member.getUserId(), member.getHandle()));
        }
        List<ConversationMembership> memberships = List.of();
        if (conversationMembers != null) {
            var rows = conversationMembers.findByUserId(userId);
            Map<Long, String> groupTitles = new HashMap<>();
            if (conversations != null && !rows.isEmpty()) {
                List<Long> convIds = rows.stream().map(dev.swirlit.indezy.model.NetworkConversationMember::getConversationId).distinct().toList();
                conversations.findAllById(convIds).forEach(c -> {
                    if (c.getTitle() != null) {
                        groupTitles.put(c.getId(), c.getTitle());
                    }
                });
            }
            memberships = rows.stream()
                .map(m -> new ConversationMembership(m.getConversationId(), groupTitles.get(m.getConversationId()),
                    m.isMuted(), m.isArchived(), m.getLastReadAt()))
                .toList();
        }
        List<Long> ownPosts = posts.findByAuthorIdInOrderByCreatedAtDescIdDesc(List.of(userId), Pageable.unpaged()).stream()
            .map(NetworkPost::getId).toList();
        return new Export(
            meetups.findByOrganizerIdOrderByStartsAtAsc(userId).stream().map(meetup -> new Event(meetup.getTitle(), meetup.getDescription(),
                meetup.getStartsAt(), meetup.getEndsAt(), meetup.getOnline(), meetup.getPlace(), meetup.getLink(), meetup.getTags(),
                meetup.getCancelled())).toList(),
            attendees.findByUserId(userId).stream().map(answer -> new Answer(answer.getMeetupId(), answer.getStatus())).toList(),
            meetupComments == null ? List.of() : meetupComments.findByAuthorIdOrderByCreatedAtAsc(userId).stream()
                .map(c -> new MeetupComment(c.getMeetupId(), c.getText(), c.getCreatedAt())).toList(),
            invitations.findByInviterIdOrderByCreatedAtAsc(userId).stream().map(invitation -> new Invitation(invitation.getContactId(),
                invitation.getCreatedAt(), invitation.getJoinedAt())).toList(),
            restricted.stream().map(restriction -> new Restriction(handles.get(restriction.getTargetId()), restriction.getKind())).toList(),
            reports.findByReporterIdOrderByCreatedAtAsc(userId).stream().map(report -> new Report(report.getTargetType(), report.getTargetId(),
                report.getReason(), report.getDetails(), report.getOutcome(), report.getCreatedAt())).toList(),
            requested.stream().map(request -> handles.get(request.getMemberId())).filter(java.util.Objects::nonNull).toList(),
            communities.findByUserId(userId).stream().map(member -> new Community(member.getCommunityId(), member.isModerator(),
                Boolean.TRUE.equals(member.getPending()), member.isRemoved())).toList(),
            ideaVotes.findByUserId(userId).stream().map(vote -> vote.getIdeaId()).toList(),
            pollVotes.findByUserId(userId).stream().map(vote -> new PollVote(vote.getPostId(), vote.getChoice())).toList(),
            missionTakes.findByUserId(userId).stream().map(take -> new MissionTaken(take.getPostId(), take.getProjectId(), take.isNamed())).toList(),
            reactions.findByUserId(userId).stream().map(reaction -> new Reaction(reaction.getMessageId(), reaction.getReaction())).toList(),
            dismissals.findByUserId(userId).stream().map(dismissal -> dismissal.getPostId()).toList(),
            held.findByAuthorIdOrderByCreatedAtAsc(userId).stream().map(post -> new Held(post.getText(), post.getReasons(), post.getCreatedAt())).toList(),
            ownPosts.isEmpty() ? List.of() : versions.findByPostIdInOrderByCreatedAtAsc(ownPosts).stream()
                .map(version -> new Version(version.getPostId(), version.getText(), version.getCreatedAt())).toList(),
            files.findByOwnerIdOrderByCreatedAtAsc(userId).stream().map(file -> new File(file.getFileName(), file.getContentType(), file.getSizeBytes(),
                file.getPostId(), file.getMessageId(), file.getCreatedAt())).toList(),
            reviewVotes == null ? List.of() : reviewVotes.findByUserId(userId).stream().map(vote -> vote.getReviewId()).toList(),
            companyWatches == null ? List.of() : companyWatches.findByUserIdOrderByCreatedAtDescIdDesc(userId).stream()
                .map(w -> new WatchedCompany(w.getCompanyKey(), w.getCompanyName(), w.getSiren(), w.getKind(), w.getCreatedAt())).toList(),
            ideas == null ? List.of() : ideas.findByAuthorIdOrderByCreatedAtAsc(userId).stream()
                .map(idea -> new AuthoredIdea(idea.getId(), idea.getTitle(), idea.getDescription(),
                    idea.getStatus() == null ? null : idea.getStatus().name(), idea.getCreatedAt())).toList(),
            viewed.stream().map(v -> new PageVisit(handles.get(v.getMemberId()), v.getViewedAt(), Boolean.TRUE.equals(v.getPrivateVisit()))).toList(),
            memberships,
            communityRepo == null ? List.of() : communityRepo.findByCreatorIdOrderByCreatedAtAsc(userId).stream()
                .map(c -> new CreatedCommunity(c.getId(), c.getSlug(), c.getName(), c.isPrivate(), c.getCreatedAt())).toList());
    }
}
