package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Freelance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface FreelanceRepository extends JpaRepository<Freelance, Long> {

    Optional<Freelance> findByEmail(String email);

    Optional<Freelance> findByCalendarFeedToken(String calendarFeedToken);

    Optional<Freelance> findByCalendarFeedTokenHash(String calendarFeedTokenHash);

    List<Freelance> findByEmailIn(java.util.Collection<String> emails);

    /** Account and workspace ownership use the same email link as CurrentWorkspaceResolver. */
    @Query("SELECT u.inactivityDays FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<Integer> findInactivityDays(@Param("freelanceId") Long freelanceId);

    @Query("SELECT u.followUpDays FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<Integer> findFollowUpDays(@Param("freelanceId") Long freelanceId);

    /** The workspaces whose account archives idle opportunities, each with that account's inactivity period (maybe null). */
    @Query("SELECT f.id, u.inactivityDays FROM User u, Freelance f WHERE u.email = f.email AND u.autoArchive = true")
    List<Object[]> findAutoArchivingWorkspaces();

    /** The workspaces whose account anonymizes dormant contacts: workspace, account and retention years. */
    @Query("SELECT f.id, u.id, u.contactRetentionYears FROM User u, Freelance f WHERE u.email = f.email AND u.contactRetentionYears > 0")
    List<Object[]> findContactRetentionWorkspaces();

    @Query("SELECT u.kmRate FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<BigDecimal> findKmRate(@Param("freelanceId") Long freelanceId);

    @Query("SELECT u.transitPassMonthly FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<BigDecimal> findTransitPassMonthly(@Param("freelanceId") Long freelanceId);

    @Query("SELECT u.maxDriveMinutes FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<Integer> findMaxDriveMinutes(@Param("freelanceId") Long freelanceId);

    @Query("SELECT u.maxTransitMinutes FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<Integer> findMaxTransitMinutes(@Param("freelanceId") Long freelanceId);

    /** How much the profile's skills, rate, place and start date count in the match score; nulls for as usual. */
    @Query("SELECT u.matchWeightSkills, u.matchWeightRate, u.matchWeightPlace, u.matchWeightStart FROM User u, Freelance f " +
        "WHERE f.id = :freelanceId AND u.email = f.email")
    List<Object[]> findMatchWeights(@Param("freelanceId") Long freelanceId);

    @Query("SELECT u.billedDaysTarget FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<Integer> findBilledDaysTarget(@Param("freelanceId") Long freelanceId);

    @Query("SELECT u.targetDailyRate FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<Integer> findTargetDailyRate(@Param("freelanceId") Long freelanceId);

    /** The city of the workspace owner's profile, where offer distances are measured from. */
    @Query("SELECT u.city FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<String> findProfileCity(@Param("freelanceId") Long freelanceId);

    /** The job title of the workspace owner's profile, which offer searches are suggested from. */
    @Query("SELECT u.position FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    Optional<String> findProfilePosition(@Param("freelanceId") Long freelanceId);

    /** When the workspace is next available, which offers' start dates are matched against. */
    @Query("SELECT f.availabilityDate FROM Freelance f WHERE f.id = :freelanceId")
    Optional<LocalDate> findAvailabilityDate(@Param("freelanceId") Long freelanceId);

    /** The skills of the workspace owner's profile, which offers are matched against. */
    @Query("SELECT s FROM User u JOIN u.skills s, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    List<String> findProfileSkills(@Param("freelanceId") Long freelanceId);

    /** Single-query scalar projection of profile matching preferences (replaces 6 separate scalar lookups). */
    @Query("SELECT u.city, u.targetDailyRate, f.availabilityDate, u.maxDriveMinutes, u.maxTransitMinutes, " +
        "u.matchWeightSkills, u.matchWeightRate, u.matchWeightPlace, u.matchWeightStart " +
        "FROM User u, Freelance f WHERE f.id = :freelanceId AND u.email = f.email")
    List<Object[]> findMatchProfileData(@Param("freelanceId") Long freelanceId);


    /** Claims the workspace's job board sources; 1 for the caller that gives them, 0 when it already has them. */
    @Modifying(flushAutomatically = true)
    @Query("update Freelance f set f.jobBoardSourcesSeeded = true where f.id = :freelanceId " +
        "and (f.jobBoardSourcesSeeded is null or f.jobBoardSourcesSeeded = false)")
    int claimJobBoardSources(@Param("freelanceId") Long freelanceId);

    @Query("select f.id from Freelance f where f.jobBoardSourcesSeeded is null or f.jobBoardSourcesSeeded = false order by f.id")
    List<Long> findIdsWithoutJobBoardSources();

    @Query("SELECT u.id FROM User u, Freelance f WHERE f.id = :freelanceId AND LOWER(u.email) = LOWER(f.email)")
    Optional<Long> findOwnerUserId(@Param("freelanceId") Long freelanceId);

    @Query("SELECT f.id FROM User u, Freelance f WHERE u.id = :userId AND LOWER(u.email) = LOWER(f.email)")
    Optional<Long> findWorkspaceIdByUserId(@Param("userId") Long userId);
}
