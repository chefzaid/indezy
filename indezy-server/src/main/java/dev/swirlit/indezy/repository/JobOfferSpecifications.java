package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.util.TextFolding;
import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * The offer feed's filters and sort as one JPA specification. A filter on a value an offer does not
 * state keeps the offer for duration, start date and seniority (rarely given), and leaves it out for
 * location, work mode and remote days; offers without a rate are left out only on request.
 */
public final class JobOfferSpecifications {

    /** Where distances are measured from. */
    public record Origin(double latitude, double longitude) {
    }

    /**
     * The workspace's offers whose own note names each search word, read before the search: the offers and their
     * missions' copy groups. Given, the search matches a word in an offer's text or among these, which PostgreSQL reads
     * through the trigram index and the primary key; without them, it asks each offer's notes (an {@code exists} the
     * index cannot narrow, about 400 ms of every keyword search on 40,000 open offers).
     */
    public record NoteMatches(java.util.Map<String, Noted> byTerm) {

        public static final NoteMatches NONE = new NoteMatches(java.util.Map.of());

        public NoteMatches {
            byTerm = java.util.Map.copyOf(byTerm);
        }

        Noted of(String term) {
            return byTerm.getOrDefault(term, Noted.NONE);
        }
    }

    /** The offers a word's notes name, and their missions' copy groups. */
    public record Noted(java.util.Set<Long> offers, java.util.Set<Long> copyGroups) {

        static final Noted NONE = new Noted(java.util.Set.of(), java.util.Set.of());

        public Noted {
            offers = java.util.Set.copyOf(offers);
            copyGroups = java.util.Set.copyOf(copyGroups);
        }
    }

    private static final double KM_PER_DEGREE_LATITUDE = 110.57;
    private static final double KM_PER_DEGREE_LONGITUDE_AT_EQUATOR = 111.32;
    private static final int MAX_TERMS = 8;

    private JobOfferSpecifications() {
    }

    /**
     * The offers a search finds for a workspace with this profile, one per mission: of the copies of a mission on several
     * sites, only the earliest one the search finds is listed (see {@link #earlierCopy}).
     */
    public static Specification<JobOffer> matching(OfferSearchRequest request, Long freelanceId, OfferMatch.Profile profile,
                                                   Instant now) {
        return matching(request, freelanceId, profile, now, null);
    }

    /** The same, the workspace's notes naming the search words read beforehand ({@code null}: asked of each offer). */
    public static Specification<JobOffer> matching(OfferSearchRequest request, Long freelanceId, OfferMatch.Profile profile,
                                                   Instant now, NoteMatches notes) {
        Search search = new Search(request, freelanceId, profile, now, notes);
        return (root, query, cb) -> {
            List<Predicate> predicates = filters(search, root, query, cb);
            predicates.add(cb.not(earlierCopy(search, root, query, cb)));
            if (!JobOfferSpecificationPredicates.isCountQuery(query)) {
                query.orderBy(JobOfferSpecificationPredicates.order(request, profile, root, query, cb));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /** A copy of the offer, published before it (or at once with a smaller id), that the same search finds. */
    private static Predicate earlierCopy(Search search, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
        Subquery<Long> copy = query.subquery(Long.class);
        Root<JobOffer> other = copy.from(JobOffer.class);
        List<Predicate> conditions = filters(search, other, copy, cb);
        conditions.add(cb.equal(other.get("copyGroup"), root.get("copyGroup")));
        conditions.add(cb.or(cb.lessThan(other.get("publishedAt"), root.get("publishedAt")),
            cb.and(cb.equal(other.get("publishedAt"), root.get("publishedAt")), cb.lessThan(other.get("id"), root.get("id")))));
        copy.select(other.get("id")).where(conditions.toArray(Predicate[]::new));
        return cb.exists(copy);
    }

    /** What a search is asked with: its filters, for which workspace and profile, when, and the notes naming its words. */
    private record Search(OfferSearchRequest request, Long freelanceId, OfferMatch.Profile profile, Instant now, NoteMatches notes) {
    }

    private static List<Predicate> filters(Search search, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
        OfferSearchRequest request = search.request();
        Long freelanceId = search.freelanceId();
        OfferMatch.Profile profile = search.profile();
        Instant now = search.now();
        NoteMatches notes = search.notes();
        Origin origin = profile.origin();
        List<Predicate> predicates = new ArrayList<>();
        predicates.addAll(view(request, freelanceId, root, query, cb, now));
        for (String term : keywords(request.getQ())) {
            String pattern = "%" + escapeLike(term) + "%";
            // On each offer, after the cheaper filters: typed words are mostly common ones, which no index narrows.
            Predicate inText = cb.like(root.get("searchText"), pattern, '\\');
            // The workspace's own notes are searched too: read beforehand when given and the words are the search's only
            // filter, so the text's index narrows it; with other filters, asked of each offer, which PostgreSQL then reads
            // last, on the offers the cheaper filters leave (a common word through the index reads most offers: 300 ms).
            if (freelanceId == null) {
                predicates.add(inText);
            } else if (notes != null && !narrowed(request)) {
                predicates.add(noted(inText, notes.of(term), root, cb));
            } else {
                predicates.add(cb.or(inText, JobOfferSpecificationPredicates.state(freelanceId, root, query, cb,
                    state -> cb.like(state.get("noteKey"), pattern, '\\'))));
            }
        }
        for (String term : keywords(request.getExclude())) {
            predicates.add(cb.notLike(root.get("searchText"), "%" + escapeLike(term) + "%", '\\'));
        }
        rate(request, root, cb, predicates);
        JobOfferSpecificationPredicates.pricing(request, root, cb, predicates);
        JobOfferSpecificationPredicates.place(request, origin, root, cb, predicates);
        JobOfferSpecificationPredicates.work(request, root, cb, predicates);
        if (request.getPublishedWithinDays() != null) {
            predicates.add(cb.greaterThanOrEqualTo(root.get("publishedAt"),
                now.minus(Duration.ofDays(request.getPublishedWithinDays()))));
        }
        if (!request.getSites().isEmpty()) {
            predicates.add(root.get("site").in(request.getSites()));
        }
        if (!request.getSeniorities().isEmpty()) {
            predicates.add(cb.or(cb.isNull(root.get("seniority")), root.get("seniority").in(request.getSeniorities())));
        }
        for (String skill : request.getSkills()) {
            if (skill != null && !skill.isBlank()) {
                predicates.add(JobOfferSpecificationPredicates.hasSkill(skill, root, query, cb));
            }
        }
        if (request.isMatchesProfile() && profile.canMatch()) {
            predicates.add(OfferMatch.good(profile, root, query, cb));
        }
        if (request.isHideSuspicious()) {
            predicates.add(cb.isNull(root.get("suspicion")));
        }
        return predicates;
    }

    /** Whether the search filters on more than its words: the rate, the place, the work, the dates, sites, seniorities or skills. */
    public static boolean narrowed(OfferSearchRequest request) {
        return request.getRateMin() != null || request.getRateMax() != null || request.isRateKnown() ||
            request.getPricingKind() != null || request.getBudgetMin() != null || request.getBudgetMax() != null ||
            !request.getRegions().isEmpty() ||
            !request.getDepartments().isEmpty() || request.getRadiusKm() != null || !request.getWorkModes().isEmpty() ||
            request.getMinRemoteDays() != null && request.getMinRemoteDays() > 0 || request.getDurationMin() != null ||
            request.getDurationMax() != null || request.getStartBefore() != null || request.getPublishedWithinDays() != null || !request.getSites().isEmpty() ||
            !request.getSeniorities().isEmpty() || request.getSkills().stream().anyMatch(skill -> skill != null && !skill.isBlank());
    }

    /** In the offer's text, or among the offers a note names, or a copy of one. */
    private static Predicate noted(Predicate inText, Noted noted, Root<JobOffer> root, CriteriaBuilder cb) {
        List<Predicate> any = new ArrayList<>(List.of(inText));
        if (!noted.offers().isEmpty()) {
            any.add(root.get("id").in(noted.offers()));
        }
        if (!noted.copyGroups().isEmpty()) {
            any.add(root.get("copyGroup").in(noted.copyGroups()));
        }
        return any.size() == 1 ? inText : cb.or(any.toArray(Predicate[]::new));
    }

    /** The folded words of a search, at least two characters each, at most {@value #MAX_TERMS}. */
    public static List<String> searchWords(String q) {
        return keywords(q);
    }

    /** The folded words of a search, at least two characters each, at most {@value #MAX_TERMS}. */
    static List<String> keywords(String q) {
        String folded = TextFolding.words(q);
        if (folded == null || folded.isBlank()) {
            return List.of();
        }
        return Arrays.stream(folded.split(" ")).filter(term -> term.length() >= 2).distinct().limit(MAX_TERMS).toList();
    }

    private static List<Predicate> view(OfferSearchRequest request, Long freelanceId, Root<JobOffer> root,
                                        CommonAbstractCriteria query, CriteriaBuilder cb, Instant now) {
        List<Predicate> predicates = new ArrayList<>();
        if (request.getView() == OfferSearchRequest.View.FEED) {
            predicates.add(cb.or(cb.isNull(root.get("expiresAt")), cb.greaterThan(root.get("expiresAt"), now)));
            if (freelanceId != null) {
                predicates.add(cb.not(JobOfferSpecificationPredicates.state(freelanceId, root, query, cb, state -> cb.isTrue(state.get("hidden")))));
                predicates.add(cb.not(JobOfferSpecificationPredicates.excludedSite(freelanceId, root, query, cb)));
                predicates.add(cb.not(JobOfferSpecificationPredicates.blockedPublisher(freelanceId, root, query, cb)));
            }
        } else if (freelanceId == null) {
            predicates.add(cb.disjunction());
        } else if (request.getView() == OfferSearchRequest.View.APPLIED) {
            predicates.add(JobOfferSpecificationPredicates.state(freelanceId, root, query, cb,
                state -> cb.isNotNull(state.get("application").get("appliedOn"))));
        } else {
            String flag = request.getView() == OfferSearchRequest.View.SAVED ? "saved" : "hidden";
            predicates.add(JobOfferSpecificationPredicates.state(freelanceId, root, query, cb, state -> cb.isTrue(state.get(flag))));
        }
        if (request.isUnseenOnly() && freelanceId != null) {
            predicates.add(cb.not(JobOfferSpecificationPredicates.state(freelanceId, root, query, cb, state -> cb.isNotNull(state.get("seenAt")))));
        }
        return predicates;
    }

    private static void rate(OfferSearchRequest request, Root<JobOffer> root, CriteriaBuilder cb, List<Predicate> predicates) {
        Path<Integer> min = root.get("rateMin");
        Path<Integer> max = root.get("rateMax");
        Predicate unknown = cb.and(cb.isNull(min), cb.isNull(max));
        if (request.isRateKnown()) {
            predicates.add(cb.not(unknown));
        }
        if (request.getRateMin() != null) {
            Expression<Integer> best = cb.coalesce(max, min);
            predicates.add(cb.or(unknown, cb.greaterThanOrEqualTo(best, request.getRateMin())));
        }
        if (request.getRateMax() != null) {
            Expression<Integer> lowest = cb.coalesce(min, max);
            predicates.add(cb.or(unknown, cb.lessThanOrEqualTo(lowest, request.getRateMax())));
        }
    }

    /**
     * The offers whose folded search text meets the condition, as a subquery the database runs once for the whole query:
     * PostgreSQL finds them through the trigram index (see {@code OfferSearchIndex}) and reads only their texts, where
     * the condition written on each offer reads every offer's text. Worth it when every offer is measured, as the match
     * score does; a keyword filtered with others is cheaper read on the offers the others leave.
     */
    static Subquery<Long> textMatching(CommonAbstractCriteria query, CriteriaBuilder cb, Function<Expression<String>, Predicate> condition) {
        Subquery<Long> matching = query.subquery(Long.class);
        Root<JobOffer> offer = matching.from(JobOffer.class);
        matching.select(offer.get("id")).where(condition.apply(offer.get("searchText")));
        return matching;
    }

    /**
     * Squared distance in km² on a plane tangent at the origin: precise to a few percent within a few
     * hundred kilometres, and plain arithmetic that every database runs.
     */
    static Expression<Double> squaredDistance(Origin origin, Root<JobOffer> root, CriteriaBuilder cb) {
        Expression<Double> north = cb.prod(cb.diff(root.<Double>get("latitude"), origin.latitude()), KM_PER_DEGREE_LATITUDE);
        Expression<Double> east = cb.prod(cb.diff(root.<Double>get("longitude"), origin.longitude()), kmPerDegreeLongitude(origin));
        return cb.sum(cb.prod(north, north), cb.prod(east, east));
    }

    /** {@link #squaredDistance} in Java. */
    public static double squaredDistanceKm(Origin origin, double latitude, double longitude) {
        double north = (latitude - origin.latitude()) * KM_PER_DEGREE_LATITUDE;
        double east = (longitude - origin.longitude()) * kmPerDegreeLongitude(origin);
        return north * north + east * east;
    }

    private static double kmPerDegreeLongitude(Origin origin) {
        return KM_PER_DEGREE_LONGITUDE_AT_EQUATOR * Math.cos(Math.toRadians(origin.latitude()));
    }

    public static String escapeLike(String term) {
        return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
