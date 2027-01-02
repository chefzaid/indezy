package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.enums.LostReason;
import dev.swirlit.indezy.model.enums.RefusedBy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "middleman", "source", "season"})
    List<Project> findByFreelanceId(Long freelanceId);

    /** Loads a workspace's projects with client, middleman, source, and season fetched in one query for CSV exports. */
    @Query("select p from Project p left join fetch p.client left join fetch p.middleman left join fetch p.source left join fetch p.season " +
        "where p.freelance.id = :freelanceId")
    List<Project> findWithDetailsByFreelanceId(@Param("freelanceId") Long freelanceId);

    /** Loads a workspace's projects with steps, client, and middleman fetched in one query for batch company scorecards. */
    @Query("select distinct p from Project p left join fetch p.steps left join fetch p.client left join fetch p.middleman " +
        "where p.freelance.id = :freelanceId")
    List<Project> findByFreelanceIdWithSteps(@Param("freelanceId") Long freelanceId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"freelance", "client", "middleman"})
    List<Project> findByFreelanceIdIn(java.util.Collection<Long> freelanceIds);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"freelance", "client"})
    List<Project> findByFreelanceIdInAndStatus(java.util.Collection<Long> freelanceIds, dev.swirlit.indezy.model.enums.ProjectStatus status);

    /** The tech stacks and daily rates of the opportunities added since {@code since} or won: what searches are suggested from. */
    @Query("select p.techStack, p.dailyRate from Project p where p.freelance.id = :freelanceId " +
        "and (p.createdAt >= :since or p.status = dev.swirlit.indezy.model.enums.ProjectStatus.WON)")
    List<Object[]> findRecentStacksAndRates(@Param("freelanceId") Long freelanceId, @Param("since") LocalDateTime since);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "middleman", "source", "season"})
    List<Project> findByClientId(Long clientId);

    /** A company's opportunities: those it is the client of, and those it is the intermediary (ESN) of. */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "middleman", "source", "season"})
    List<Project> findByClientIdOrMiddlemanId(Long clientId, Long middlemanId);

    /** The opportunities with a company, as their client or their ESN, with steps and relations fetched to avoid N+1 loads. */
    @Query("select distinct p from Project p left join fetch p.steps left join fetch p.client left join fetch p.middleman " +
        "left join fetch p.source left join fetch p.season where p.client.id = :companyId or p.middleman.id = :companyId")
    List<Project> findByCompany(@Param("companyId") Long companyId);

    /** Archives a workspace's pipeline opportunities (contact, interviews, offer) last updated at or before {@code idleSince}. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Project p set p.archivedAt = :now where p.freelance.id = :freelanceId and p.archivedAt is null " +
        "and p.status in (dev.swirlit.indezy.model.enums.ProjectStatus.CONTACT, dev.swirlit.indezy.model.enums.ProjectStatus.INTERVIEW, " +
        "dev.swirlit.indezy.model.enums.ProjectStatus.OFFER) and p.updatedAt <= :idleSince")
    int archiveIdle(@Param("freelanceId") Long freelanceId, @Param("idleSince") LocalDateTime idleSince, @Param("now") LocalDateTime now);

    /** Archives idle pipeline opportunities across multiple workspaces sharing the same inactivity cutoff in one UPDATE. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Project p set p.archivedAt = :now where p.freelance.id in :freelanceIds and p.archivedAt is null " +
        "and p.status in (dev.swirlit.indezy.model.enums.ProjectStatus.CONTACT, dev.swirlit.indezy.model.enums.ProjectStatus.INTERVIEW, " +
        "dev.swirlit.indezy.model.enums.ProjectStatus.OFFER) and p.updatedAt <= :idleSince")
    int archiveIdleForWorkspaces(@Param("freelanceIds") Collection<Long> freelanceIds,
                                 @Param("idleSince") LocalDateTime idleSince,
                                 @Param("now") LocalDateTime now);

    /** Says who refused the refused opportunities that do not, when they were refused for one of {@code reasons}. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Project p set p.refusedBy = :refusedBy where p.status = dev.swirlit.indezy.model.enums.ProjectStatus.LOST " +
        "and p.refusedBy is null and p.lostReason in :reasons")
    int setRefusedByWhereUnsaid(@Param("refusedBy") RefusedBy refusedBy, @Param("reasons") Collection<LostReason> reasons);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "middleman", "source", "season"})
    List<Project> findByFreelanceIdAndSeasonId(Long freelanceId, Long seasonId);

    long countBySeasonId(Long seasonId);

    /** The workspace's opportunities at a status, e.g. its won missions. */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "middleman"})
    List<Project> findByFreelanceIdAndStatus(Long freelanceId, dev.swirlit.indezy.model.enums.ProjectStatus status);

    /** The names of the clients of the workspace's missions signed through an ESN: end clients to spot in offers. */
    @Query("select distinct p.client.companyName from Project p where p.freelance.id = :freelanceId and p.middleman is not null " +
        "and p.client is not null")
    List<String> endClientNames(@Param("freelanceId") Long freelanceId);

    /** Whether the workspace won a mission with the company, as its final client or as its ESN. */
    @Query("select case when count(p) > 0 then true else false end from Project p where p.freelance.id = :freelanceId " +
        "and p.status = dev.swirlit.indezy.model.enums.ProjectStatus.WON and (p.client.id = :clientId or p.middleman.id = :clientId)")
    boolean wonWith(@Param("freelanceId") Long freelanceId, @Param("clientId") Long clientId);

    /**
     * Whether the workspace interviewed with the company (as final client or ESN): reached INTERVIEW, OFFER, or WON,
     * or closed as LOST/WITHDRAWN with at least one logged interview step or contact interaction.
     */
    @Query("select case when count(p) > 0 then true else false end from Project p where p.freelance.id = :freelanceId " +
        "and (p.client.id = :clientId or p.middleman.id = :clientId) " +
        "and (p.status in (dev.swirlit.indezy.model.enums.ProjectStatus.INTERVIEW, " +
        "dev.swirlit.indezy.model.enums.ProjectStatus.OFFER, dev.swirlit.indezy.model.enums.ProjectStatus.WON) " +
        "or (p.status in (dev.swirlit.indezy.model.enums.ProjectStatus.LOST, dev.swirlit.indezy.model.enums.ProjectStatus.WITHDRAWN) " +
        "and (exists (select 1 from InterviewStep s where s.project.id = p.id) " +
        "or exists (select 1 from ContactInteraction ci where ci.project.id = p.id))))")
    boolean interviewedWith(@Param("freelanceId") Long freelanceId, @Param("clientId") Long clientId);

    /** All client and middleman IDs the workspace has interviewed with, for batching review nudges. */
    @Query("select c.id, m.id from Project p left join p.client c left join p.middleman m " +
        "where p.freelance.id = :freelanceId " +
        "and (p.status in (dev.swirlit.indezy.model.enums.ProjectStatus.INTERVIEW, " +
        "dev.swirlit.indezy.model.enums.ProjectStatus.OFFER, dev.swirlit.indezy.model.enums.ProjectStatus.WON) " +
        "or (p.status in (dev.swirlit.indezy.model.enums.ProjectStatus.LOST, dev.swirlit.indezy.model.enums.ProjectStatus.WITHDRAWN) " +
        "and (exists (select 1 from InterviewStep s where s.project.id = p.id) " +
        "or exists (select 1 from ContactInteraction ci where ci.project.id = p.id))))")
    List<Object[]> findInterviewedClientAndMiddlemanIds(@Param("freelanceId") Long freelanceId);

    /** The opportunities of each of the given seasons, as pairs of the season's id and its count; a season without any is absent. */
    @Query("select p.season.id, count(p) from Project p where p.season.id in :seasonIds group by p.season.id")
    List<Object[]> countBySeasonIds(@Param("seasonIds") Collection<Long> seasonIds);

    /** Opportunities of a workspace not yet attached to a season, created within the given window. */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"client", "middleman", "source", "season"})
    @Query("SELECT p FROM Project p WHERE p.freelance.id = :freelanceId AND p.season IS NULL " +
        "AND p.createdAt >= :from AND p.createdAt < :to")
    List<Project> findUnassignedCreatedBetween(@Param("freelanceId") Long freelanceId,
                                               @Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);

    /** Detaches every opportunity from a source before the source is deleted. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Project p SET p.source = NULL WHERE p.source.id = :sourceId")
    int clearSource(@Param("sourceId") Long sourceId);

    /** Detaches every opportunity from several sources before they are deleted in bulk. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Project p SET p.source = NULL WHERE p.source.id IN :sourceIds")
    int clearSources(@Param("sourceIds") Collection<Long> sourceIds);

    /** Reassigns every opportunity from one source to another during a merge. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Project p SET p.source.id = :targetId WHERE p.source.id = :sourceId")
    int reassignSource(@Param("sourceId") Long sourceId, @Param("targetId") Long targetId);

    /** Detaches every opportunity from a season before the season is deleted. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Project p SET p.season = NULL WHERE p.season.id = :seasonId")
    int clearSeason(@Param("seasonId") Long seasonId);

    /** Detaches primary CRA activity validator contacts before those contacts are deleted. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Project p SET p.activityValidator = NULL WHERE p.activityValidator.id IN :contactIds")
    int clearActivityValidator(@Param("contactIds") Collection<Long> contactIds);

    /** Detaches secondary CRA activity validator contacts before those contacts are deleted. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Project p SET p.secondaryActivityValidator = NULL WHERE p.secondaryActivityValidator.id IN :contactIds")
    int clearSecondaryActivityValidator(@Param("contactIds") Collection<Long> contactIds);

    /** Projects where the given contact is assigned as primary or secondary CRA activity validator. */
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"activityValidator", "secondaryActivityValidator"})
    List<Project> findByActivityValidatorIdOrSecondaryActivityValidatorId(Long validatorId, Long secondaryValidatorId);

    /** Owner workspace of the project, used by access checks without loading the entity graph. */
    @Query("SELECT p.freelance.id FROM Project p WHERE p.id = :id")
    Optional<Long> findOwnerFreelanceIdById(@Param("id") Long id);

    /** Each of {@code ids} with its owner workspace, for an access check of many at once. */
    @Query("SELECT p.id, p.freelance.id FROM Project p WHERE p.id IN :ids")
    java.util.List<Object[]> findOwnerFreelanceIds(@Param("ids") java.util.Collection<Long> ids);

    /** Loads projects with their client and middleman in one query to avoid N+1 lazy lookups. */
    @Query("SELECT p FROM Project p LEFT JOIN FETCH p.client LEFT JOIN FETCH p.middleman WHERE p.id IN :ids")
    List<Project> findWithCompaniesByIdIn(@Param("ids") Collection<Long> ids);

    /** Client IDs among {@code clientIds} referenced as primary client on any project. */
    @Query("SELECT DISTINCT p.client.id FROM Project p WHERE p.client.id IN :clientIds")
    List<Long> findClientIdsWithPrimaryProjects(@Param("clientIds") Collection<Long> clientIds);

    /** Client IDs among {@code clientIds} referenced as middleman on any project. */
    @Query("SELECT DISTINCT p.middleman.id FROM Project p WHERE p.middleman.id IN :clientIds")
    List<Long> findClientIdsWithMiddlemanProjects(@Param("clientIds") Collection<Long> clientIds);

    /** The workspace's first opportunity made from the posting at {@code link}, as the link field kept it. */
    @Query("SELECT p.id FROM Project p WHERE p.freelance.id = :freelanceId AND p.link = :link ORDER BY p.id")
    List<Long> findIdsByFreelanceIdAndLink(@Param("freelanceId") Long freelanceId, @Param("link") String link);
}
