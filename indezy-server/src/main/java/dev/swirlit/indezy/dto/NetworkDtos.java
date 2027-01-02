package dev.swirlit.indezy.dto;

import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.NetworkPostDetails;
import dev.swirlit.indezy.model.enums.NetworkAvailability;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.model.enums.NetworkNotificationType;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import dev.swirlit.indezy.model.enums.NetworkReaction;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The member network: an account's membership, its member card, and the requests that join, change and leave. */
public final class NetworkDtos {

    /** Lower-case letters, digits and underscores, 3 to 30, starting with a letter. */
    public static final String HANDLE = "^[a-z][a-z0-9_]{2,29}$";

    private NetworkDtos() {
    }

    /**
     * The account's membership: whether it joined, its handle (a suggested one before joining), the card's fields shown,
     * the card as members see it (null before joining), and its suggestion settings.
     */
    public record Membership(boolean joined, String handle, Fields fields, Availability availability, MemberCard card,
                             boolean privateCard, boolean esnSuggestions, boolean contactSuggestions, Long version) {
        @Override
        public String toString() {
            return "Membership[joined=" + joined + ", privateCard=" + privateCard + "]";
        }
    }

    /** How the card tells the availability: from the won missions, or set by hand with the day it names, if any. */
    public record Availability(@NotNull NetworkAvailability mode, LocalDate date) {
    }

    /** What the card shows of the profile, each on or off, and whether the member works remotely. */
    public record Fields(boolean photo, boolean headline, boolean stack, boolean location, boolean availability, boolean languages,
                         boolean remote) {
    }

    /** Joins, or changes the membership: the handle and the card's fields. */
    public record Join(@NotNull @Pattern(regexp = HANDLE) String handle, @NotNull Fields fields, @Valid Availability availability,
                       Long version) {

        public Join(String handle, Fields fields, Availability availability) {
            this(handle, fields, availability, null);
        }

        @Override
        public String toString() {
            return "Join[version=" + version + "]";
        }
    }

    public record HandleAvailability(String handle, boolean available) {
        @Override
        public String toString() {
            return "HandleAvailability[available=" + available + "]";
        }
    }

    /**
     * A post as members read it: its author's card, its text, the #tags it names, when it was posted, whether it is the
     * reader's, how many members like it and whether the reader does, how many comments the reader sees under it and
     * whether its author closed them, whether its author edited it, whether the reader saved it; for a repost, the post it
     * reposts (null when that is gone or out of the reader's reach); how many reposts it has and whether its author turned
     * them off.
     */
    /** The card of a post's first link: the site, the title and the description the page gave. */
    public record LinkPreview(String url, String site, String title, String description) {
    }

    /** How many members reacted to a post this way. */
    public record ReactionCount(NetworkReaction reaction, int count) {
    }

    public record Post(Long id, MemberCard author, String text, List<String> tags, LocalDateTime createdAt, boolean own, int likes,
                       boolean liked, int comments, boolean commentsClosed, boolean edited, boolean bookmarked, Original repostOf,
                       int reposts, boolean repostsOff, NetworkPostKind kind, PostDetails details, Long answerCommentId, Poll poll,
                       Taken taken, List<ReactionCount> reactions, NetworkReaction myReaction, LinkPreview preview,
                       List<NetworkFileDtos.File> files, CommunityRef community, Long version) {

        public Post {
            tags = List.copyOf(tags);
            reactions = List.copyOf(reactions);
            files = files == null ? List.of() : List.copyOf(files);
        }

        // Spring MVC logs bodies through toString at DEBUG: not the text a member wrote.
        @Override
        public String toString() {
            return "Post[id=" + id + "]";
        }
    }

    /**
     * A comment as the reader sees it, with its replies when it is under the post itself: hidden ones only the post's
     * author sees, marked so; the pinned one first.
     */
    public record Comment(Long id, MemberCard author, String text, LocalDateTime createdAt, boolean own, boolean hidden, boolean pinned,
                          int likes, boolean liked, List<Comment> replies, Long version) {

        public Comment {
            replies = List.copyOf(replies);
        }

        @Override
        public String toString() {
            return "Comment[id=" + id + "]";
        }
    }

    /** A new comment, or a reply to the comment named. */
    public record NewComment(@NotBlank @Size(max = 1500) String text, Long parentId) {

        @Override
        public String toString() {
            return "NewComment[length=" + (text == null ? 0 : text.length()) + "]";
        }
    }

    /** The post a repost reposts, as the reader can read it: its author, text, date, kind and attachment summary; unavailable when gone or out of reach. */
    public record Original(Long id, MemberCard author, String text, LocalDateTime createdAt, boolean available,
                           NetworkPostKind kind, int fileCount, List<String> fileNames) {

        public Original {
            fileNames = fileNames == null ? List.of() : List.copyOf(fileNames);
        }

        public Original(Long id, MemberCard author, String text, LocalDateTime createdAt, boolean available) {
            this(id, author, text, createdAt, available, null, 0, List.of());
        }

        @Override
        public String toString() {
            return "Original[id=" + id + "]";
        }
    }

    /** A repost: an optional comment of up to 3,000 characters. */
    public record NewRepost(@Size(max = 3000) String text) {

        @Override
        public String toString() {
            return "NewRepost[length=" + (text == null ? 0 : text.length()) + "]";
        }
    }

    /** A new post: its text, paragraphs kept. */
    public record NewPost(@NotBlank @Size(max = 3000) String text, NetworkPostKind kind, @Valid PostDetails details, @Valid NewPoll poll,
                          @Size(max = 7) List<NetworkFileDtos.@Valid Ref> files, Long version) {

        public NewPost {
            files = files == null ? null : List.copyOf(files);
        }

        public NewPost(String text) {
            this(text, null, null, null, null, null);
        }

        public NewPost(String text, NetworkPostKind kind, PostDetails details, NewPoll poll, List<NetworkFileDtos.Ref> files) {
            this(text, kind, details, poll, files, null);
        }

        @Override
        public String toString() {
            return "NewPost[length=" + (text == null ? 0 : text.length()) + ", kind=" + kind + "]";
        }
    }

    /** A poll's two to four choices and how many days it stays open. */
    public record NewPoll(@NotNull @Size(min = 2, max = 4) List<@NotBlank @Size(max = 80) String> choices, @NotNull @Min(1) @Max(7) Integer days) {

        public NewPoll {
            choices = choices == null ? null : List.copyOf(choices);
        }
    }

    /**
     * A poll as its reader sees it: each choice with its votes once the reader voted, the poll closed or it is theirs (none
     * before), when it closes, and the reader's own choice.
     */
    public record Poll(List<PollChoice> choices, Instant endsAt, boolean closed, Integer myChoice, Integer total) {

        public Poll {
            choices = List.copyOf(choices);
        }
    }

    public record PollChoice(String text, Integer votes) {
    }

    /** A mission passed on: how many members took it into their pipeline (to its author only), and whether the reader did. */
    public record Taken(Integer count, boolean mine) {
    }

    /** The facts of a mission to pass on or of an availability: the role, the daily rate range, where, when, the client if named. */
    public record PostDetails(@Size(max = NetworkPostDetails.FIELD_MAX) String role, @Min(0) @Max(RATE_MAX) Integer rateMin,
                              @Min(0) @Max(RATE_MAX) Integer rateMax, @Size(max = NetworkPostDetails.FIELD_MAX) String city,
                              @Min(0) @Max(5) Integer remoteDays, LocalDate start, @Size(max = NetworkPostDetails.FIELD_MAX) String client,
                              @Size(max = 10) List<@NotBlank @Size(max = 40) String> stack) {

        public static final int RATE_MAX = 5000;

        public PostDetails {
            stack = stack == null ? List.of() : List.copyOf(stack);
        }
    }

    /** A tag's page: the tag, whether the reader follows it, a page of the posts naming it, and members whose cards show the skill. */
    public record TagPage(String tag, boolean followed, Posts posts, List<MemberCard> members) {

        public TagPage {
            members = List.copyOf(members);
        }
    }

    /** A page of the reader's saved posts, and the tags of all their saved posts, to filter by. */
    public record SavedPosts(Posts page, List<String> tags) {

        public SavedPosts {
            tags = List.copyOf(tags);
        }
    }

    /** A document attached to one of the reader's saved posts, linking back to its post. */
    public record SavedDocument(Long postId, NetworkFileDtos.File file) {
    }

    /** A page of documents attached across all of the reader's saved posts. */
    public record SavedDocuments(List<SavedDocument> documents, int page, boolean more) {

        public SavedDocuments {
            documents = List.copyOf(documents);
        }
    }

    /** An earlier text of an edited post, and when it was replaced. */
    public record PostVersion(String text, LocalDateTime replacedAt) {

        @Override
        public String toString() {
            return "PostVersion[replacedAt=" + replacedAt + "]";
        }
    }

    /** A draft of the member's: its text, kind, structured facts, poll, files, schedule and optimistic-lock version. */
    public record Draft(Long id, String text, Instant scheduledAt, LocalDateTime updatedAt,
                        NetworkPostKind kind, PostDetails details, NewPoll poll, List<NetworkFileDtos.File> files, Long version) {

        public Draft {
            files = files == null ? List.of() : List.copyOf(files);
        }

        public Draft(Long id, String text, Instant scheduledAt, LocalDateTime updatedAt) {
            this(id, text, scheduledAt, updatedAt, NetworkPostKind.POST, null, null, List.of(), null);
        }

        @Override
        public String toString() {
            return "Draft[id=" + id + "]";
        }
    }

    /** A draft to keep: its text, optional kind/details/poll/files, schedule and optional optimistic-lock version. */
    public record DraftRequest(@NotBlank @Size(max = 3000) String text, Instant scheduledAt,
                               NetworkPostKind kind, @Valid PostDetails details, @Valid NewPoll poll,
                               @Size(max = 7) List<NetworkFileDtos.@Valid Ref> files, Long version) {

        public DraftRequest {
            files = files == null ? null : List.copyOf(files);
        }

        public DraftRequest(String text, Instant scheduledAt) {
            this(text, scheduledAt, null, null, null, null, null);
        }

        public DraftRequest(String text, Instant scheduledAt, NetworkPostKind kind, PostDetails details, NewPoll poll,
                            List<NetworkFileDtos.Ref> files) {
            this(text, scheduledAt, kind, details, poll, files, null);
        }

        @Override
        public String toString() {
            return "DraftRequest[length=" + (text == null ? 0 : text.length()) + "]";
        }
    }

    /** A page of posts, the newest first, and whether more follow. */
    public record Posts(List<Post> posts, int page, boolean more) {

        public Posts {
            posts = List.copyOf(posts);
        }
    }

    /**
     * Why a member is suggested: one of the viewer's Indezy contacts, followed by members the viewer follows, sharing
     * skills, or in the same city.
     */
    public enum SuggestionReason { CONTACT, FOLLOWED_BY, SAME_ESN, SAME_STACK, SAME_CITY }

    /**
     * A member to follow and why: how many members the viewer follows follow them (and one's name), the skills shared,
     * or the city, the strongest reason first.
     */
    public record Suggestion(MemberCard card, SuggestionReason reason, int followedBy, String followedByName, List<String> sharedSkills,
                             String esn) {

        public Suggestion {
            sharedSkills = List.copyOf(sharedSkills);
        }
    }

    /**
     * Notifications grouped as they read: one kind about one post (or one kind of follow) with up to three of the members
     * who did it, how many did, when the latest did, and whether the group was read; the community, the idea of the
     * ideas board or the event it is about, if any.
     */
    public record NotificationGroup(NetworkNotificationType type, Long postId, String postExcerpt,
                                    List<MemberCard> actors, int count, LocalDateTime latestAt, boolean read, CommunityRef community, IdeaRef idea,
                                    MeetupRef meetup) {

        public NotificationGroup {
            actors = List.copyOf(actors);
        }

        /** Not about a community. */
        public NotificationGroup(NetworkNotificationType type, Long postId, String postExcerpt, List<MemberCard> actors, int count,
                                 LocalDateTime latestAt, boolean read) {
            this(type, postId, postExcerpt, actors, count, latestAt, read, null, null, null);
        }
    }

    /** The kinds of notification turned off, and those also emailed (none given keeps them as they are). */
    public record NotificationSettings(@NotNull @Size(max = 50) List<@NotNull NetworkNotificationType> off,
                                       @Size(max = 50) List<@NotNull NetworkNotificationType> emailed,
                                       Long version) {

        public NotificationSettings {
            off = off == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(off));
            emailed = emailed == null ? null : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(emailed));
        }

        public NotificationSettings(List<NetworkNotificationType> off, List<NetworkNotificationType> emailed) {
            this(off, emailed, null);
        }
    }

    /**
     * What the account did on the network, for its data export: its comments (with the post they answer), the posts it
     * liked and saved, the members it follows (by handle) and the tags it follows.
     */
    public record Activity(List<ExportedComment> comments, List<Long> likedPosts, List<Long> likedComments, List<Long> savedPosts,
                           List<String> following, List<String> tags) {

        public Activity {
            comments = List.copyOf(comments);
            likedPosts = List.copyOf(likedPosts);
            likedComments = List.copyOf(likedComments);
            savedPosts = List.copyOf(savedPosts);
            following = List.copyOf(following);
            tags = List.copyOf(tags);
        }
    }

    /** A comment the account wrote, for its data export. */
    public record ExportedComment(Long postId, Long replyTo, String text, LocalDateTime createdAt) {

        @Override
        public String toString() {
            return "ExportedComment[postId=" + postId + "]";
        }
    }

    /** How many posts reached the home feed since the reader's latest. */
    public record Newer(long count) {
    }

    /** A tag trending in the last seven days, and how many posts named it. */
    public record TrendingTag(String tag, long posts) {
    }

    /**
     * A page of the member directory, how many members match in all, and, among the members shown, those the viewer
     * follows, has asked to follow, and whose cards are private (to ask rather than follow).
     */
    public record Directory(List<MemberCard> members, int total, int page, int size, List<String> followed, List<String> requested,
                            List<String> privateCards, Map<String, Integer> mutual) {

        public Directory {
            members = List.copyOf(members);
            followed = List.copyOf(followed);
            requested = List.copyOf(requested);
            privateCards = List.copyOf(privateCards);
            mutual = Map.copyOf(mutual);
        }

        /** Without mutual follows, as the directory lists members. */
        public Directory(List<MemberCard> members, int total, int page, int size, List<String> followed, List<String> requested,
                         List<String> privateCards) {
            this(members, total, page, size, followed, requested, privateCards, Map.of());
        }
    }

    /** The members the viewer mutes and blocks, to undo either. */
    public record Restrictions(List<MemberCard> muted, List<MemberCard> blocked) {

        public Restrictions {
            muted = List.copyOf(muted);
            blocked = List.copyOf(blocked);
        }
    }

    /**
     * A member's page as a member sees it: the card, how many members follow them and they follow, the skills they share
     * with the viewer, whether the viewer follows them and they follow the viewer, whether it is the viewer's own, whether
     * the viewer mutes or blocks them, and whether the viewer may write to them (as a message request when neither follows
     * the other).
     */
    public record MemberPage(MemberCard card, int followers, int following, List<String> sharedSkills, boolean followed,
                             boolean followsYou, boolean own, boolean muted, boolean blocked, boolean privateCard, boolean requested,
                             Long pinnedPostId, boolean messageable) {

        public MemberPage {
            sharedSkills = List.copyOf(sharedSkills);
        }
    }

    /** What the member writes about themselves, and whether their page lists their won missions. */
    public record About(@Size(max = 1000) String about, boolean showMissions, Long version) {
        public About(String about, boolean showMissions) {
            this(about, showMissions, null);
        }
    }

    /** A mission the member won, as their page lists it: never its client. */
    public record PastMission(String role, List<String> stack, LocalDate start, LocalDate end) {

        public PastMission {
            stack = List.copyOf(stack);
        }
    }

    /** A member's About section and the missions they chose to list. */
    public record MemberAbout(String about, List<PastMission> missions) {

        public MemberAbout {
            missions = List.copyOf(missions);
        }
    }

    /** An event of the network, as a notification names it: its title and when it starts. */
    public record MeetupRef(Long id, String title, LocalDateTime startsAt) {
    }

    /** An idea of the ideas board, as a notification names it: where it stands. */
    public record IdeaRef(Long id, String title, NetworkIdeaStatus status) {
    }

    /** The community a post was posted in: its address and name. */
    public record CommunityRef(String slug, String name) {
    }

    /** The members the viewer follows who follow the member too: how many, and the first three. */
    public record MutualFollows(int count, List<MemberCard> members) {

        public MutualFollows {
            members = List.copyOf(members);
        }
    }

    /** A post's analytics, for its author: how many times it was shown, to how many members, and how many saved it. */
    public record PostStats(long impressions, long reached, long saves) {
    }

    /** The impressions a page of posts reports: the posts shown, 50 at most. */
    public record Impressions(@NotNull @Size(max = 50) List<Long> ids) {

        public Impressions {
            ids = ids == null ? null : List.copyOf(ids.stream().filter(Objects::nonNull).toList());
        }
    }

    /**
     * The author's activity: the posts of the last 7 days and the members they reached, the followers gained in the last
     * 30 days, and the missions passed on and taken by members in the last 30.
     */
    public record AuthorActivity(long postsThisWeek, long reachedThisWeek, long followersGained, long missionsPassedOn, long missionsTaken) {
    }

    /** A member who opened the reader's page, and the last time they did. */
    public record PageViewer(MemberCard card, LocalDateTime viewedAt) {
    }

    /**
     * Who viewed the reader's page in the last 90 days: how many members, how many views in the last 7 days, a page of
     * those named (the latest first, 50 per page), how many browsed privately, and pagination state.
     */
    public record PageViews(int viewers, int viewsThisWeek, List<PageViewer> named, int anonymous, boolean privateViewing,
                            int page, boolean more, Long version) {

        public PageViews {
            named = List.copyOf(named);
        }

        public PageViews(int viewers, int viewsThisWeek, List<PageViewer> named, int anonymous, boolean privateViewing) {
            this(viewers, viewsThisWeek, named, anonymous, privateViewing, 0, false, null);
        }
    }

    /**
     * What members see of a member: the name always, the rest as the member chose; a hidden field is null or empty. The
     * availability is a status (available, on a mission, open to hear of one) with the day it names, if any; verified when
     * the public registry names the member for their billing SIRET.
     */
    public record MemberCard(String handle, String firstName, String lastName, String avatar, String headline, List<String> stack,
                             String city, boolean remote, NetworkAvailability availability, LocalDate availabilityDate,
                             List<String> languages, boolean verified) {

        public MemberCard {
            stack = List.copyOf(stack);
            languages = List.copyOf(languages);
        }

        // Spring MVC logs bodies through toString at DEBUG: nothing about the person (see docs/security.md).
        @Override
        public String toString() {
            return "MemberCard[verified=" + verified + "]";
        }
    }

    /** A member who reacted to a post, carrying the same fields as {@link MemberCard} plus their chosen reaction. */
    public record Liker(String handle, String firstName, String lastName, String avatar, String headline, List<String> stack,
                        String city, boolean remote, NetworkAvailability availability, LocalDate availabilityDate,
                        List<String> languages, boolean verified, NetworkReaction reaction) {

        public Liker {
            stack = stack == null ? List.of() : List.copyOf(stack);
            languages = languages == null ? List.of() : List.copyOf(languages);
        }

        public static Liker of(MemberCard card, NetworkReaction reaction) {
            return new Liker(card.handle(), card.firstName(), card.lastName(), card.avatar(), card.headline(), card.stack(),
                card.city(), card.remote(), card.availability(), card.availabilityDate(), card.languages(), card.verified(), reaction);
        }

        @Override
        public String toString() {
            return "Liker[reaction=" + reaction + "]";
        }
    }

    /** A post as the weekly digest names it: its author, its first words and how many reacted to it. */
    public record DigestLine(Long postId, String author, String excerpt, long reactions) {

        @Override
        public String toString() {
            return "DigestLine[postId=" + postId + "]";
        }
    }

    /**
     * The member network's week, for the weekly digest: the posts most reacted to among the members followed, the missions
     * passed on that match the member's card, their new followers (up to three named) and how many members viewed their page.
     */
    public record NetworkWeek(String handle, List<DigestLine> followed, List<DigestLine> missions, long newFollowers, List<String> followerNames,
                              long viewers) {

        public static final NetworkWeek NONE = new NetworkWeek(null, List.of(), List.of(), 0, List.of(), 0);

        public NetworkWeek {
            followed = List.copyOf(followed);
            missions = List.copyOf(missions);
            followerNames = List.copyOf(followerNames);
        }

        public boolean isEmpty() {
            return followed.isEmpty() && missions.isEmpty() && newFollowers == 0 && viewers == 0;
        }

        @Override
        public String toString() {
            return "NetworkWeek[followed=" + followed.size() + ", missions=" + missions.size() + ", newFollowers=" + newFollowers + "]";
        }
    }

    public record DigestPost(String tag, String author, String excerpt, long likes) {

        @Override
        public String toString() {
            return "DigestPost[tag=" + tag + ", likes=" + likes + "]";
        }
    }

    /** What a confidential name or personal identifier in a text is. */
    public enum ConfidentialKind {
        CLIENT,
        ESN,
        CONTACT,
        EMPLOYER,
        EMAIL,
        PHONE,
        IDENTIFIER
    }

    /** The text to check before it goes out. */
    public record ConfidentialityCheck(@NotNull @Size(max = NetworkPost.TEXT_MAX) String text) {

        @Override
        public String toString() {
            return "ConfidentialityCheck[length=" + (text == null ? 0 : text.length()) + "]";
        }
    }

    /** A name of the workspace found in the text, as written there, with its kind and, for a client, its city. */
    public record ConfidentialMatch(String found, ConfidentialKind kind, String city) {

        @Override
        public String toString() {
            return "ConfidentialMatch[kind=" + kind + "]";
        }
    }
}
