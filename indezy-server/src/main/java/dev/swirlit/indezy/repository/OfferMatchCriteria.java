package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.dto.OfferMatchDto.AvailabilityFit;
import dev.swirlit.indezy.dto.OfferMatchDto.PlaceFit;
import dev.swirlit.indezy.dto.OfferMatchDto.RateFit;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.OfferMention;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.repository.OfferMatch.Profile;
import dev.swirlit.indezy.repository.OfferMatch.Weights;
import dev.swirlit.indezy.util.SkillNames;
import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * JPA Criteria expressions and predicates for SQL-side offer matching, extracted from {@link OfferMatch}.
 */
final class OfferMatchCriteria {

    private OfferMatchCriteria() {
    }

    /** The offer's points as SQL, the same as {@link OfferMatch#score}'s before they are turned into a score. */
    static Expression<Integer> points(Profile profile, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
        Expression<Integer> mentioned = cb.literal(0);
        for (String skill : profile.skills()) {
            mentioned = cb.sum(mentioned, cb.<Integer>selectCase().when(mentions(SkillNames.variants(skill), profile, root, query, cb), 1)
                .otherwise(0));
        }
        int full = profile.skillsForFull();
        // least() names the skills once: each mention is a subquery the database would otherwise run twice.
        Weights weights = profile.weights();
        Expression<Integer> points = cb.prod(cb.function("least", Integer.class, mentioned, cb.literal(full)),
            OfferMatch.SKILL_POINTS / full * weights.skills());
        if (profile.targetRate() != null && weights.rate() > 0) {
            points = cb.sum(points, cb.prod(ratePoints(profile.targetRate(), root, cb), weights.rate()));
        }
        if (profile.origin() != null && weights.place() > 0) {
            points = cb.sum(points, cb.prod(placePoints(profile, root, cb), weights.place()));
        }
        if (profile.availableFrom() != null && weights.start() > 0) {
            points = cb.sum(points, cb.prod(availabilityPoints(profile, root, cb), weights.start()));
        }
        return points;
    }

    /** Whether the offer's score reaches {@link OfferMatch#GOOD_MATCH} once rounded: 100 × points / available ≥ 59.5. */
    static Predicate good(Profile profile, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
        return cb.ge(cb.prod(points(profile, root, query, cb), 200), (2 * OfferMatch.GOOD_MATCH - 1) * profile.available());
    }

    /**
     * Whether the offer names one of a skill's spellings. When every spelling's mentions are recorded, a recorded offer
     * is looked up in {@code offer_mentions}, and one not recorded yet is read as below, on its own text.
     */
    private static Predicate mentions(List<String> variants, Profile profile, Root<JobOffer> root, CommonAbstractCriteria query,
                                      CriteriaBuilder cb) {
        if (!profile.recordedTerms().containsAll(variants)) {
            return mentions(variants, root, query, cb, false);
        }
        Subquery<String> recorded = query.subquery(String.class);
        Root<OfferMention> mention = recorded.from(OfferMention.class);
        recorded.select(mention.get("id").get("term")).where(cb.equal(mention.get("id").get("offerId"), root.get("id")),
            mention.get("id").get("term").in(variants));
        return cb.or(cb.and(cb.isNotNull(root.get("mentionsIndexedAt")), cb.exists(recorded)),
            cb.and(cb.isNull(root.get("mentionsIndexedAt")), mentions(variants, root, query, cb, true)));
    }

    /**
     * Whether the offer names one of a skill's spellings: the short ones in its skill list, the others in its text;
     * {@code direct} reads the offer's own text rather than the trigram index, for the few offers not recorded yet.
     */
    private static Predicate mentions(List<String> variants, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb,
                                      boolean direct) {
        List<String> shortOnes = variants.stream().filter(variant -> variant.length() < OfferMatch.MIN_TEXT_SKILL_LENGTH).toList();
        List<String> words = variants.stream().filter(variant -> variant.length() >= OfferMatch.MIN_TEXT_SKILL_LENGTH)
            .map(JobOfferSpecifications::escapeLike).toList();
        List<Predicate> found = new ArrayList<>();
        if (!shortOnes.isEmpty()) {
            Subquery<Long> listed = query.subquery(Long.class);
            Root<JobOffer> offer = listed.from(JobOffer.class);
            Join<JobOffer, String> skills = offer.join("skills");
            listed.select(offer.get("id")).where(cb.equal(offer, root), cb.lower(skills).in(shortOnes));
            found.add(cb.exists(listed));
        }
        if (!words.isEmpty()) {
            // One text match for every spelling: each is a subquery on the trigram index.
            Function<Expression<String>, Predicate> wholeWord = searchText -> {
                Expression<String> text = cb.concat(cb.concat(" ", searchText), " ");
                return cb.or(words.stream().map(word -> cb.and(cb.like(searchText, "%" + word + "%", '\\'),
                    cb.or(cb.like(text, "% " + word + " %", '\\'), cb.like(text, "% " + word + ". %", '\\'))))
                    .toArray(Predicate[]::new));
            };
            // A subquery reads the copies of one mission (see JobOfferSpecifications#earlierCopy): their few texts are
            // read directly. The feed's offers come from the trigram index, which only their texts are read on.
            found.add(direct || query instanceof Subquery<?> ? wholeWord.apply(root.get("searchText")) :
                root.get("id").in(JobOfferSpecifications.textMatching(query, cb, wholeWord)));
        }
        return cb.or(found.toArray(Predicate[]::new));
    }

    private static Expression<Integer> ratePoints(int target, Root<JobOffer> root, CriteriaBuilder cb) {
        Expression<Integer> rate = cb.coalesce(root.<Integer>get("rateMax"), root.<Integer>get("rateMin"));
        return cb.<Integer>selectCase()
            .when(cb.isNull(rate), OfferMatch.RATE.get(RateFit.UNKNOWN))
            .when(cb.ge(rate, target), OfferMatch.RATE.get(RateFit.MEETS))
            .when(cb.ge(cb.prod(rate, 10), target * 9), OfferMatch.RATE.get(RateFit.CLOSE))
            .otherwise(OfferMatch.RATE.get(RateFit.BELOW));
    }

    private static Expression<Integer> placePoints(Profile profile, Root<JobOffer> root, CriteriaBuilder cb) {
        Expression<Double> squared = JobOfferSpecifications.squaredDistance(profile.origin(), root, cb);
        Predicate mostlyRemote = cb.and(cb.equal(root.get("workMode"), WorkMode.HYBRID),
            cb.ge(root.<Integer>get("remoteDaysPerWeek"), OfferMatch.MOSTLY_REMOTE_DAYS));
        return cb.<Integer>selectCase()
            .when(cb.equal(root.get("workMode"), WorkMode.REMOTE), OfferMatch.PLACE.get(PlaceFit.REMOTE))
            .when(cb.or(cb.isNull(root.get("latitude")), cb.isNull(root.get("longitude"))), OfferMatch.PLACE.get(PlaceFit.UNKNOWN))
            .when(cb.le(squared, profile.nearKm() * profile.nearKm()), OfferMatch.PLACE.get(PlaceFit.NEAR))
            .when(cb.le(squared, profile.reachableKm() * profile.reachableKm()), OfferMatch.PLACE.get(PlaceFit.REACHABLE))
            .when(mostlyRemote, OfferMatch.PLACE.get(PlaceFit.MOSTLY_REMOTE))
            .otherwise(OfferMatch.PLACE.get(PlaceFit.FAR));
    }

    private static Expression<Integer> availabilityPoints(Profile profile, Root<JobOffer> root, CriteriaBuilder cb) {
        Expression<LocalDate> start = root.get("startDate");
        // As soon as possible, or on a day already past: today.
        int today = OfferMatch.AVAILABILITY.get(OfferMatch.fitOf(profile.today(), profile.availableFrom()));
        return cb.<Integer>selectCase()
            .when(cb.isTrue(root.get("startAsap")), today)
            .when(cb.isNull(start), OfferMatch.AVAILABILITY.get(AvailabilityFit.UNKNOWN))
            .when(cb.lessThanOrEqualTo(start, profile.today()), today)
            .when(cb.greaterThanOrEqualTo(start, profile.availableFrom()), OfferMatch.AVAILABILITY.get(AvailabilityFit.READY))
            .when(cb.greaterThanOrEqualTo(start, profile.availableFrom().minusDays(OfferMatch.SOON_DAYS)),
                OfferMatch.AVAILABILITY.get(AvailabilityFit.SOON))
            .otherwise(OfferMatch.AVAILABILITY.get(AvailabilityFit.TOO_EARLY));
    }
}
