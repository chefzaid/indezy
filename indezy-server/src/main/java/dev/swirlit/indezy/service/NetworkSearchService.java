package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.GlobalSearchResultDto.Hit;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.model.NetworkMember;
import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.FeatureFlag;
import dev.swirlit.indezy.model.enums.NetworkIdeaStatus;
import dev.swirlit.indezy.repository.NetworkCommunityRepository;
import dev.swirlit.indezy.repository.NetworkIdeaRepository;
import dev.swirlit.indezy.repository.NetworkMeetupRepository;
import dev.swirlit.indezy.repository.NetworkMemberRepository;
import dev.swirlit.indezy.repository.NetworkPostRepository;
import dev.swirlit.indezy.repository.NetworkRestrictionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The member network in the global search (see docs/features.md#keyboard-shortcuts): the members whose card shows every word
 * typed, by what it shows only, the latest posts holding every word, but those of members blocked either way, away or
 * private to the reader, and the reader's own messages holding every word;
 * nothing while the network is off or the account is not a member.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NetworkSearchService {

    /** How many of the latest posts are searched. */
    static final int POSTS_SEARCHED = 1000;

    private final FeatureFlagService flags;
    private final NetworkService network;
    private final NetworkPostService posts;
    private final NetworkMemberRepository members;
    private final NetworkPostRepository postRepository;
    private final NetworkRestrictionRepository restrictions;
    private final NetworkFollowService follows;
    private final NetworkMessageService messages;
    private NetworkCommunityRepository communityRepository;
    private NetworkMeetupRepository meetupRepository;
    private NetworkIdeaRepository ideaRepository;

    @Autowired(required = false)
    void setExtendedRepositories(NetworkCommunityRepository communityRepo, NetworkMeetupRepository meetupRepo,
                                 NetworkIdeaRepository ideaRepo) {
        this.communityRepository = communityRepo;
        this.meetupRepository = meetupRepo;
        this.ideaRepository = ideaRepo;
    }

    /** What the network holds for these words: members, then posts, at most {@code max} of each; nothing for no account. */
    public Found search(Long userId, List<String> words, int max) {
        if (userId == null || !flags.isEnabled(FeatureFlag.SOCIAL_NETWORK) || members.findByUserId(userId).filter(NetworkMember::isActive).isEmpty()) {
            return Found.NOTHING;
        }
        Set<Long> blocked = Set.copyOf(restrictions.blockedEitherWay(userId));
        // The cards read together, not member by member: a search runs as one types, over every member.
        List<NetworkMember> others = members.findByActiveTrue().stream()
            .filter(member -> !member.getUserId().equals(userId) && !blocked.contains(member.getUserId())).toList();
        Map<Long, NetworkDtos.MemberCard> cards = network.liveCards(others);
        List<Hit> memberHits = others.stream()
            .flatMap(member -> Optional.ofNullable(cards.get(member.getUserId())).map(card -> new Seen(member.getId(), card)).stream())
            .sorted(Comparator.comparing((Seen seen) -> seen.card().lastName(), Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
            .map(seen -> memberHit(words, seen)).filter(Objects::nonNull).limit(max).toList();
        Set<Long> unread = new HashSet<>(blocked);
        unread.addAll(follows.locked(userId));
        Set<Long> closed = posts.closedCommunities(userId);
        List<NetworkPost> matching = postRepository.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(0, POSTS_SEARCHED)).stream()
            .filter(post -> !unread.contains(post.getAuthorId()) &&
                (post.getCommunityId() == null || !closed.contains(post.getCommunityId())) &&
                GlobalSearchService.containsAll(post.getText(), words)).toList();
        Map<Long, Optional<NetworkDtos.MemberCard>> authors = posts.authorCards(matching.stream().map(NetworkPost::getAuthorId).toList());
        List<Hit> postHits = matching.stream()
            .map(post -> authors.getOrDefault(post.getAuthorId(), Optional.empty()).map(author -> postHit(words, post, author)))
            .flatMap(Optional::stream).limit(max).toList();
        List<Hit> messageHits = messages.searchAll(userId, words, max).stream().map(found -> new Hit(found.conversationId(), found.title(),
            found.with() == null ? null : "@" + found.with().handle(), found.excerpt(), null, found.with() == null ? null : found.with().handle()))
            .toList();
        List<Hit> communityHits = searchCommunities(words, closed, max);
        List<Hit> eventHits = searchEvents(words, max);
        List<Hit> ideaHits = searchIdeas(words, max);
        return new Found(memberHits, postHits, messageHits, communityHits, eventHits, ideaHits);
    }

    private List<Hit> searchCommunities(List<String> words, Set<Long> closed, int max) {
        NetworkCommunityRepository repo = this.communityRepository;
        if (repo == null) {
            return List.of();
        }
        return repo.findAllByOrderByNameAsc().stream()
            .filter(community -> !closed.contains(community.getId()))
            .map(community -> {
                Hit base = GlobalSearchService.hit(words, community.getId(), community.getName(),
                    community.getDescription(), community.getName(), community.getSlug(), community.getDescription());
                return base == null ? null : new Hit(base.id(), base.title(), base.subtitle(), base.excerpt(), null, community.getSlug());
            })
            .filter(Objects::nonNull).limit(max).toList();
    }

    private java.time.Clock clock = java.time.Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    private List<Hit> searchEvents(List<String> words, int max) {
        NetworkMeetupRepository repo = this.meetupRepository;
        if (repo == null) {
            return List.of();
        }
        LocalDateTime cutoff = LocalDateTime.now(clock.withZone(dev.swirlit.indezy.scraping.FrenchDates.PARIS)).minusMonths(6);
        return repo.findTop1000ByStartsAtAfterOrderByStartsAtAscIdAsc(cutoff).stream()
            .filter(meetup -> !Boolean.TRUE.equals(meetup.getCancelled()))
            .map(meetup -> GlobalSearchService.hit(words, meetup.getId(), meetup.getTitle(),
                meetup.getPlace() != null ? meetup.getPlace() : (meetup.getStartsAt() == null ? null : meetup.getStartsAt().toLocalDate().toString()),
                meetup.getTitle(), meetup.getPlace(), meetup.getTags(), meetup.getDescription()))
            .filter(Objects::nonNull).limit(max).toList();
    }

    private List<Hit> searchIdeas(List<String> words, int max) {
        NetworkIdeaRepository repo = this.ideaRepository;
        if (repo == null) {
            return List.of();
        }
        return repo.findTop2000ByStatusNotOrderByCreatedAtDescIdDesc(NetworkIdeaStatus.MERGED).stream()
            .map(idea -> GlobalSearchService.hit(words, idea.getId(), idea.getTitle(),
                idea.getStatus() == null ? null : idea.getStatus().name(),
                idea.getTitle(), idea.getDescription(), idea.getStatusNote()))
            .filter(Objects::nonNull).limit(max).toList();
    }

    /** The member when one field of their card holds every word: the name, the handle, the headline, a skill, the city. */
    private static Hit memberHit(List<String> words, Seen seen) {
        NetworkDtos.MemberCard card = seen.card();
        String name = name(card);
        List<String> fields = Stream.concat(Stream.of(name, card.handle(), card.headline(), card.city()), card.stack().stream())
            .filter(Objects::nonNull).toList();
        for (int i = 0; i < fields.size(); i++) {
            if (GlobalSearchService.containsAll(fields.get(i), words)) {
                String excerpt = i < 2 ? null : fields.get(i);
                return new Hit(seen.id(), name, "@" + card.handle(), excerpt, null, card.handle());
            }
        }
        return null;
    }

    private static Hit postHit(List<String> words, NetworkPost post, NetworkDtos.MemberCard author) {
        return new Hit(post.getId(), name(author), "@" + author.handle(), GlobalSearchService.excerpt(post.getText(), words.getFirst()),
            null, author.handle());
    }

    private static String name(NetworkDtos.MemberCard card) {
        return (Objects.toString(card.firstName(), "") + " " + Objects.toString(card.lastName(), "")).strip();
    }

    /** A member's card, with the id of their membership. */
    private record Seen(Long id, NetworkDtos.MemberCard card) {
    }

    /** The members, posts, messages, communities, events and ideas found. */
    public record Found(List<Hit> members, List<Hit> posts, List<Hit> messages,
                        List<Hit> communities, List<Hit> events, List<Hit> ideas) {

        static final Found NOTHING = new Found(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

        public Found {
            members = List.copyOf(members);
            posts = List.copyOf(posts);
            messages = List.copyOf(messages);
            communities = communities == null ? List.of() : List.copyOf(communities);
            events = events == null ? List.of() : List.copyOf(events);
            ideas = ideas == null ? List.of() : List.copyOf(ideas);
        }

        public Found(List<Hit> members, List<Hit> posts, List<Hit> messages) {
            this(members, posts, messages, List.of(), List.of(), List.of());
        }
    }
}
