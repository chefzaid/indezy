package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.enums.OfferSite;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

@Repository
public interface JobOfferRepository extends JpaRepository<JobOffer, Long>, JpaSpecificationExecutor<JobOffer> {

    /** A page of the offers {@code spec} finds, without counting them: {@code total} is the count a previous page made. */
    default Page<JobOffer> findPage(Specification<JobOffer> spec, Pageable pageable, long total) {
        return new PageImpl<>(findBy(spec, query -> query.slice(pageable)).getContent(), pageable, total);
    }

    List<JobOffer> findBySiteAndExternalIdIn(OfferSite site, Collection<String> externalIds);

    /** Each skill of the offers these publishers published since {@code since}: the offer, its publisher's key, the skill, its title and day. */
    @Query("select o.id, o.companyKey, s, o.title, o.publishedAt from JobOffer o join o.skills s where o.companyKey in :keys and o.publishedAt >= :since")
    List<Object[]> findPublishersSkills(@Param("keys") Collection<String> keys, @Param("since") Instant since);

    /** The offers of a publisher (see {@code JobOffer#companyKeyOf}), the newest first. */
    List<JobOffer> findByCompanyKeyOrderByPublishedAtDesc(String companyKey);

    /** Each open daily-rate offer stating a daily rate, with its mission (copy group), region, rates and first skill. */
    @Query("select o.id, o.copyGroup, o.regionCode, o.rateMin, o.rateMax, s from JobOffer o join o.skills s " +
        "where index(s) = 0 and (o.pricingKind is null or o.pricingKind = dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE) " +
        "and (o.rateMin is not null or o.rateMax is not null) and (o.expiresAt is null or o.expiresAt > :now)")
    List<Object[]> findRatedMainSkills(@Param("now") Instant now);

    /** What tells whether each open offer looks suspicious: publisher, opening, rates, region, stored reasons, no description. */
    @Query("select o.id, o.companyKey, o.openingKey, o.rateMin, o.rateMax, o.regionCode, o.suspicion, " +
        "case when o.description is null then true else false end from JobOffer o where o.expiresAt is null or o.expiresAt > :now")
    List<Object[]> findSuspicionInputs(@Param("now") Instant now);

    /** Each open offer's site and publisher key, for the ones that have a key. */
    @Query("select o.id, o.site, o.publisherKey from JobOffer o where o.publisherKey is not null and (o.expiresAt is null or o.expiresAt > :now)")
    List<Object[]> findOpenPublisherKeys(@Param("now") Instant now);

    /** Every skill of each open offer, as written. */
    @Query("select o.id, s from JobOffer o join o.skills s where o.expiresAt is null or o.expiresAt > :now")
    List<Object[]> findOpenSkills(@Param("now") Instant now);

    /** Recent daily-rate offers with their skills, rates, region, work mode and publish timestamp for Skill ROI analysis. */
    @Query("select o.id, o.rateMin, o.rateMax, o.regionCode, o.workMode, o.publishedAt, s from JobOffer o join o.skills s " +
        "where o.publishedAt >= :since and (o.pricingKind is null or o.pricingKind = dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE)")
    List<Object[]> findRecentRegieOfferSkills(@Param("since") Instant since);

    /** The skill each open offer names first. */
    @Query("select o.id, s from JobOffer o join o.skills s where index(s) = 0 and (o.expiresAt is null or o.expiresAt > :now)")
    List<Object[]> findMainSkills(@Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("update JobOffer o set o.suspicion = :suspicion where o.id in :ids")
    int setSuspicion(@Param("suspicion") Integer suspicion, @Param("ids") Collection<Long> ids);

    /** Open offers published since {@code since} with a publisher key, newest first, for cross-ESN duplicate clustering. */
    @Query("select o from JobOffer o where o.publishedAt >= :since and (o.expiresAt is null or o.expiresAt > :now) " +
        "and o.companyKey is not null order by o.publishedAt desc, o.id desc")
    List<JobOffer> findClusterCandidates(@Param("since") Instant since, @Param("now") Instant now);

    List<JobOffer> findByClusterKey(String clusterKey);

    List<JobOffer> findByClusterKeyIn(Collection<String> clusterKeys);

    @Modifying(flushAutomatically = true)
    @Query("update JobOffer o set o.clusterKey = :clusterKey where o.id in :ids")
    int setClusterKey(@Param("clusterKey") String clusterKey, @Param("ids") Collection<Long> ids);

    @Modifying(flushAutomatically = true)
    @Query("update JobOffer o set o.clusterKey = null where o.clusterKey is not null and o.id not in :clusteredIds")
    int clearStaleClusterKeys(@Param("clusteredIds") Collection<Long> clusteredIds);

    @Modifying(flushAutomatically = true)
    @Query("update JobOffer o set o.clusterKey = null where o.clusterKey is not null")
    int clearAllClusterKeys();

    /** The newest offers of {@code site} whose address holds {@code fragment}, case aside: the candidates for a pasted link. */
    List<JobOffer> findTop20BySiteAndUrlContainingIgnoreCaseOrderByIdDesc(OfferSite site, String fragment);

    @Query("select o.externalId from JobOffer o where o.site = :site and o.externalId in :externalIds")
    List<String> findKnownIds(@Param("site") OfferSite site, @Param("externalIds") Collection<String> externalIds);

    /** Offers of other sites sharing one of these keys: the candidates to be copies of an offer of {@code site}. */
    @Query("select o from JobOffer o where o.site <> :site and (o.publisherKey = :publisherKey or o.openingKey = :openingKey)")
    List<JobOffer> findCopyCandidates(@Param("site") OfferSite site, @Param("publisherKey") String publisherKey,
                                      @Param("openingKey") String openingKey);

    List<JobOffer> findByCopyGroupIn(Collection<Long> copyGroups);

    /** Offers stored before copies were told apart, which have no copy keys yet. */
    List<JobOffer> findByPublisherKeyIsNullOrderById(Pageable pageable);

    /** Offers after {@code afterId} with a description and no work mode. */
    @Query("select o from JobOffer o where o.id > :afterId and o.workMode is null and o.description is not null order by o.id")
    List<JobOffer> findWithoutWorkModeAfter(@Param("afterId") Long afterId, Pageable pageable);

    /** Offers after {@code afterId} that name a French (or unknown) place and have no coordinates. */
    @Query("select o from JobOffer o where o.id > :afterId and o.latitude is null and (o.city is not null or o.postalCode is not null) " +
        "and (o.countryCode is null or o.countryCode = 'FR') order by o.id")
    List<JobOffer> findUnlocatedAfter(@Param("afterId") Long afterId, Pageable pageable);

    /** Offers after {@code afterId} whose description may still hold markup (see {@code HtmlText.hasEscapedMarkup}). */
    @Query("select o from JobOffer o where o.id > :afterId and o.description like '%<%>%' order by o.id")
    List<JobOffer> findWithMarkupAfter(@Param("afterId") Long afterId, Pageable pageable);

    /** Offers stored before publishers had a key, from {@code afterId} on (a name without words never gets one). */
    List<JobOffer> findByCompanyIsNotNullAndCompanyKeyIsNullAndIdGreaterThanOrderById(Long afterId, Pageable pageable);

    /** The offer with its copies on other sites. */
    default List<JobOffer> findCopyGroupOf(JobOffer offer) {
        return offer.getCopyGroup() == null ? List.of(offer) : findByCopyGroupIn(List.of(offer.getCopyGroup()));
    }

    /** The skills of the given offers in their order, as {@code [offerId, skill]} rows. */
    @Query("select o.id, s from JobOffer o join o.skills s where o.id in :ids order by o.id, index(s)")
    List<Object[]> findSkillsOf(@Param("ids") Collection<Long> ids);

    /** Offers still open per site, as {@code [site, count]} rows. */
    @Query("select o.site, count(o) from JobOffer o where o.expiresAt is null or o.expiresAt > :now group by o.site")
    List<Object[]> countOpenBySite(@Param("now") Instant now);

    /** Offers still open per site for a pricing kind (REGIE includes legacy null pricingKind). */
    @Query("select o.site, count(o) from JobOffer o where (o.expiresAt is null or o.expiresAt > :now) and " +
        "((:pricingKind = dev.swirlit.indezy.model.enums.OfferPricingKind.REGIE and (o.pricingKind is null or o.pricingKind = :pricingKind)) or " +
        "o.pricingKind = :pricingKind) group by o.site")
    List<Object[]> countOpenBySiteAndPricingKind(@Param("now") Instant now,
                                                 @Param("pricingKind") dev.swirlit.indezy.model.enums.OfferPricingKind pricingKind);

    /**
     * What each site brought, as {@code [site, offers first seen since day, since week, newest publication]} rows; a
     * site without offers has none.
     */
    @Query("select o.site, sum(case when o.firstSeenAt >= :day then 1 else 0 end), " +
        "sum(case when o.firstSeenAt >= :week then 1 else 0 end), max(o.publishedAt) from JobOffer o group by o.site")
    List<Object[]> collectionBySite(@Param("day") Instant day, @Param("week") Instant week);

    /** Open offers per skill, as {@code [skill, count]} rows; spellings that differ only by case count as one skill. */
    @Query("select min(s), count(o) from JobOffer o join o.skills s where o.expiresAt is null or o.expiresAt > :now group by lower(s)")
    List<Object[]> countOpenSkills(@Param("now") Instant now);

    /** Offers too old or expired that no workspace saved, applied to or imported. */
    @Query("select o.id from JobOffer o where (o.publishedAt < :publishedBefore or o.expiresAt < :now) " +
        "and not exists (select s.id from JobOfferState s where s.offer = o and (s.saved = true or s.importedProject is not null " +
        "or s.application.appliedOn is not null))")
    List<Long> findDisposableIds(@Param("publishedBefore") Instant publishedBefore, @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query(value = "delete from job_offer_skills where offer_id in (:ids)", nativeQuery = true)
    int deleteSkillsOf(@Param("ids") Collection<Long> ids);

    @Modifying(flushAutomatically = true)
    @Query("delete from JobOffer o where o.id in :ids")
    int deleteByIdIn(@Param("ids") Collection<Long> ids);
}
