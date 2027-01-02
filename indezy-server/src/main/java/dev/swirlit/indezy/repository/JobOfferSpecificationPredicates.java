package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.dto.OfferSearchRequest;
import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.JobOfferState;
import dev.swirlit.indezy.model.OfferPublisherBlock;
import dev.swirlit.indezy.model.OfferSiteExclusion;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import dev.swirlit.indezy.util.SkillNames;
import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Criteria predicate, subquery, and sort-order builders extracted from {@link JobOfferSpecifications}.
 */
final class JobOfferSpecificationPredicates {

    private JobOfferSpecificationPredicates() {
    }

    static void pricing(OfferSearchRequest request, Root<JobOffer> root, CriteriaBuilder cb, List<Predicate> predicates) {
        OfferPricingKind kind = request.getPricingKind();
        if (kind == null && request.getView() == OfferSearchRequest.View.FEED) {
            kind = OfferPricingKind.REGIE;
        }
        if (kind == OfferPricingKind.REGIE) {
            predicates.add(cb.or(cb.isNull(root.get("pricingKind")), cb.equal(root.get("pricingKind"), OfferPricingKind.REGIE)));
        } else if (kind == OfferPricingKind.FORFAIT) {
            predicates.add(cb.equal(root.get("pricingKind"), OfferPricingKind.FORFAIT));
        }
        Path<Integer> budgetMin = root.get("budgetMin");
        Path<Integer> budgetMax = root.get("budgetMax");
        Predicate unknownBudget = cb.and(cb.isNull(budgetMin), cb.isNull(budgetMax));
        if (request.getBudgetMin() != null) {
            Expression<Integer> best = cb.coalesce(budgetMax, budgetMin);
            predicates.add(cb.or(unknownBudget, cb.greaterThanOrEqualTo(best, request.getBudgetMin())));
        }
        if (request.getBudgetMax() != null) {
            Expression<Integer> lowest = cb.coalesce(budgetMin, budgetMax);
            predicates.add(cb.or(unknownBudget, cb.lessThanOrEqualTo(lowest, request.getBudgetMax())));
        }
    }

    static void place(OfferSearchRequest request, JobOfferSpecifications.Origin origin, Root<JobOffer> root,
                      CriteriaBuilder cb, List<Predicate> predicates) {
        List<Predicate> areas = new ArrayList<>();
        if (!request.getRegions().isEmpty()) {
            areas.add(root.get("regionCode").in(request.getRegions()));
        }
        if (!request.getDepartments().isEmpty()) {
            areas.add(root.get("departmentCode").in(request.getDepartments()));
        }
        if (!areas.isEmpty()) {
            predicates.add(cb.or(areas.toArray(Predicate[]::new)));
        }
        if (request.getRadiusKm() != null && origin != null) {
            double radius = request.getRadiusKm();
            predicates.add(cb.isNotNull(root.get("latitude")));
            predicates.add(cb.lessThanOrEqualTo(JobOfferSpecifications.squaredDistance(origin, root, cb), radius * radius));
        }
    }

    static void work(OfferSearchRequest request, Root<JobOffer> root, CriteriaBuilder cb, List<Predicate> predicates) {
        if (!request.getWorkModes().isEmpty()) {
            predicates.add(root.get("workMode").in(request.getWorkModes()));
        }
        if (request.getMinRemoteDays() != null && request.getMinRemoteDays() > 0) {
            predicates.add(cb.or(cb.equal(root.get("workMode"), WorkMode.REMOTE),
                cb.greaterThanOrEqualTo(root.get("remoteDaysPerWeek"), request.getMinRemoteDays())));
        }
        Path<Integer> duration = root.get("durationMonths");
        if (request.getDurationMin() != null) {
            predicates.add(cb.or(cb.isNull(duration), cb.greaterThanOrEqualTo(duration, request.getDurationMin())));
        }
        if (request.getDurationMax() != null) {
            predicates.add(cb.or(cb.isNull(duration), cb.lessThanOrEqualTo(duration, request.getDurationMax())));
        }
        if (request.getStartBefore() != null) {
            predicates.add(cb.or(cb.isTrue(root.get("startAsap")), cb.isNull(root.get("startDate")),
                cb.lessThanOrEqualTo(root.get("startDate"), request.getStartBefore())));
        }
    }

    static Predicate hasSkill(String skill, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
        Subquery<Long> match = query.subquery(Long.class);
        Root<JobOffer> offer = match.from(JobOffer.class);
        Join<JobOffer, String> skills = offer.join("skills");
        Set<String> names = new LinkedHashSet<>();
        names.add(skill.strip().toLowerCase(Locale.ROOT));
        String canonical = SkillNames.canonical(skill);
        if (!canonical.isBlank()) {
            names.add(canonical.toLowerCase(Locale.ROOT));
        }
        for (String variant : SkillNames.variants(skill)) {
            names.add(variant.toLowerCase(Locale.ROOT));
        }
        match.select(offer.get("id")).where(cb.equal(offer, root), cb.lower(skills).in(names));
        return cb.exists(match);
    }

    static Predicate state(Long freelanceId, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb,
                           Function<Root<JobOfferState>, Predicate> condition) {
        return cb.or(stateOf(freelanceId, query, cb, condition, offer -> cb.equal(offer, root)),
            stateOf(freelanceId, query, cb, condition, offer -> cb.equal(offer.get("copyGroup"), root.get("copyGroup"))));
    }

    private static Predicate stateOf(Long freelanceId, CommonAbstractCriteria query, CriteriaBuilder cb,
                                     Function<Root<JobOfferState>, Predicate> condition, Function<Path<JobOffer>, Predicate> offer) {
        Subquery<Long> match = query.subquery(Long.class);
        Root<JobOfferState> state = match.from(JobOfferState.class);
        match.select(state.get("id")).where(offer.apply(state.get("offer")), cb.equal(state.get("freelance").get("id"), freelanceId),
            condition.apply(state));
        return cb.exists(match);
    }

    static Predicate excludedSite(Long freelanceId, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
        Subquery<OfferSite> sites = query.subquery(OfferSite.class);
        Root<OfferSiteExclusion> excluded = sites.from(OfferSiteExclusion.class);
        sites.select(excluded.<OfferSite>get("site")).where(cb.equal(excluded.get("freelance").get("id"), freelanceId));
        return root.get("site").in(sites);
    }

    static Predicate blockedPublisher(Long freelanceId, Root<JobOffer> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
        Subquery<String> keys = query.subquery(String.class);
        Root<OfferPublisherBlock> blocked = keys.from(OfferPublisherBlock.class);
        keys.select(blocked.<String>get("publisherKey")).where(cb.equal(blocked.get("freelance").get("id"), freelanceId));
        Path<String> companyKey = root.get("companyKey");
        return cb.and(cb.isNotNull(companyKey), companyKey.in(keys));
    }

    static List<Order> order(OfferSearchRequest request, OfferMatch.Profile profile, Root<JobOffer> root,
                             CommonAbstractCriteria query, CriteriaBuilder cb) {
        OfferSearchRequest.Sort sort = request.getSort();
        JobOfferSpecifications.Origin origin = profile.origin();
        List<Order> orders = new ArrayList<>();
        if (sort == OfferSearchRequest.Sort.MATCH && profile.canMatch()) {
            orders.add(cb.desc(OfferMatch.points(profile, root, query, cb)));
        } else if (sort == OfferSearchRequest.Sort.RATE) {
            boolean forfait = request.getPricingKind() == OfferPricingKind.FORFAIT;
            Expression<Integer> value = forfait ?
                cb.coalesce(root.get("budgetMax"), root.get("budgetMin")) :
                cb.coalesce(root.get("rateMax"), root.get("rateMin"));
            orders.add(cb.asc(cb.selectCase().when(cb.isNull(value), 1).otherwise(0)));
            orders.add(cb.desc(value));
        } else if (sort == OfferSearchRequest.Sort.DISTANCE && origin != null) {
            orders.add(cb.asc(cb.selectCase().when(cb.isNull(root.get("latitude")), 1).otherwise(0)));
            orders.add(cb.asc(JobOfferSpecifications.squaredDistance(origin, root, cb)));
        }
        orders.add(cb.desc(root.get("publishedAt")));
        orders.add(cb.desc(root.get("id")));
        return orders;
    }

    static boolean isCountQuery(CriteriaQuery<?> query) {
        return Long.class.equals(query.getResultType()) || long.class.equals(query.getResultType());
    }
}
