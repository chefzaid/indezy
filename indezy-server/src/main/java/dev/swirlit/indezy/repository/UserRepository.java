package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    /** Claims a TOTP time step atomically so concurrent logins cannot replay the same code: 1 when claimed. */
    @Modifying(flushAutomatically = true)
    @Query("update User u set u.lastTotpStep = :step where u.id = :id and (u.lastTotpStep is null or u.lastTotpStep < :step)")
    int claimTotpStep(@Param("id") Long id, @Param("step") long step);

    /** Claims today's follow-ups push for an account, for one replica only: 1 when this one claimed it. */
    @Modifying(flushAutomatically = true)
    @Query("update User u set u.followUpsPushedOn = :today where u.id = :id and (u.followUpsPushedOn is null or u.followUpsPushedOn < :today)")
    int claimFollowUpsPush(@Param("id") Long id, @Param("today") LocalDate today);

    /** Claims today's nightly autopilot run for an account, for one replica only: 1 when this one claimed it. */
    @Modifying(flushAutomatically = true)
    @org.springframework.transaction.annotation.Transactional
    @Query("update User u set u.autopilotRunOn = :today where u.id = :id and (u.autopilotRunOn is null or u.autopilotRunOn < :today)")
    int claimAutopilotRun(@Param("id") Long id, @Param("today") LocalDate today);

    /** Moves the new offers last told of from {@code previous} to {@code total}, for one replica only: 1 when this one did. */
    @Modifying(flushAutomatically = true)
    @Query("update User u set u.offersPushedTotal = :total where u.id = :id and coalesce(u.offersPushedTotal, 0) = :previous")
    int claimOffersPush(@Param("id") Long id, @Param("previous") long previous, @Param("total") long total);

    /**
     * Find user by email address
     */
    Optional<User> findByEmail(String email);

    List<User> findByEmailIn(Collection<String> emails);

    /** An account by its address whatever its case: the first one, should two older accounts differ only by it. */
    Optional<User> findFirstByEmailIgnoreCaseOrderByIdAsc(String email);

    boolean existsByEmailIgnoreCase(String email);

    Optional<User> findByEmailVerificationHash(String hash);

    /** The member whose inbox watcher address holds {@code token}. */
    Optional<User> findByInboxToken(String token);

    /** The member whose email-to-expense forwarding address holds {@code token}. */
    Optional<User> findByExpenseForwardToken(String token);

    Optional<User> findByPasswordResetHash(String hash);

    /** The accounts that share their rates with the network's benchmark. */
    @EntityGraph(attributePaths = "skillDetails")
    List<User> findByShareRatesTrue();

    /** The accounts whose ESN records count in the scorecards across members: all but those that turned it off. */
    List<User> findByShareEsnRecordsIsNullOrShareEsnRecordsTrue();

    /** The ids of the accounts, not deleted, that share their rates: who counts in the benchmark right now. */
    @Query("select u.id from User u where u.shareRates = true and u.deletedAt is null")
    List<Long> sharingRates();

    /** The ids of the accounts, not deleted, whose ESN records count in the scorecards right now. */
    @Query("select u.id from User u where (u.shareEsnRecords is null or u.shareEsnRecords = true) and u.deletedAt is null")
    List<Long> sharingEsnRecords();

    /** The accounts that turned the daily autopilot run on, with skills preloaded to avoid N+1 lazy queries. */
    @EntityGraph(attributePaths = {"skills", "skillDetails"})
    List<User> findByAutopilotTrue();

    /** The accounts holding one of these emails, compared lower-case. */
    @Query("select u from User u where lower(u.email) in :emails")
    List<User> findByEmailsIgnoringCase(@Param("emails") Collection<String> emails);


    /** Accounts whose email or name matches the LIKE pattern, case aside, newest first. */
    @Query("SELECT u FROM User u WHERE LOWER(u.email) LIKE LOWER(:pattern) ESCAPE '\\' " +
        "OR LOWER(CONCAT(COALESCE(u.firstName, ''), ' ', COALESCE(u.lastName, ''))) LIKE LOWER(:pattern) ESCAPE '\\'")
    Page<User> search(@Param("pattern") String pattern, Pageable pageable);

    /** Accounts matching the LIKE pattern and an optional status bucket (active, disabled, deleted, unverified). */
    @Query("SELECT u FROM User u WHERE (LOWER(u.email) LIKE LOWER(:pattern) ESCAPE '\\' " +
        "OR LOWER(CONCAT(COALESCE(u.firstName, ''), ' ', COALESCE(u.lastName, ''))) LIKE LOWER(:pattern) ESCAPE '\\') " +
        "AND (:status IS NULL OR :status = '' OR :status = 'all' " +
        "OR (:status = 'active' AND u.disabledAt IS NULL AND u.deletedAt IS NULL) " +
        "OR (:status = 'disabled' AND u.disabledAt IS NOT NULL AND u.deletedAt IS NULL) " +
        "OR (:status = 'deleted' AND u.deletedAt IS NOT NULL) " +
        "OR (:status = 'unverified' AND u.emailVerified = FALSE AND u.deletedAt IS NULL))")
    Page<User> searchByStatus(@Param("pattern") String pattern, @Param("status") String status, Pageable pageable);

    long countByCreatedAtAfter(LocalDateTime after);

    long countByDisabledAtIsNotNull();

    /** The account whose public profile has this address name, shown or not. */
    Optional<User> findByPublicProfileSlug(String slug);

    /** Public profile account with skills and skill details eagerly loaded for rendering without lazy follow-ups. */
    @EntityGraph(attributePaths = {"skills", "skillDetails"})
    Optional<User> findWithProfileByPublicProfileSlug(String slug);

    /** The active verified accounts with the weekly digest on that were not sent the digest of {@code week} yet. */
    @Query("SELECT u.id FROM User u WHERE u.weeklyReports = TRUE AND u.deletedAt IS NULL AND u.disabledAt IS NULL " +
        "AND (u.emailVerified IS NULL OR u.emailVerified = TRUE) " +
        "AND (u.weeklyDigestSentOn IS NULL OR u.weeklyDigestSentOn < :week)")
    List<Long> findIdsDueForWeeklyDigest(@Param("week") LocalDate week);

    Optional<User> findByWeeklyDigestToken(String token);

    Optional<User> findByMessageEmailToken(String token);

    /** Unlinks any public profile CV reference pointing to a CV profile that is being deleted. */
    @Modifying(flushAutomatically = true)
    @Query("update User u set u.publicCvProfileId = null where u.publicCvProfileId = :profileId")
    int unlinkPublicCvProfile(@Param("profileId") Long profileId);

    /** The accounts put on hold before the date, and not disabled: due to be deleted for good. */
    @Query("SELECT u.id FROM User u WHERE u.deletedAt IS NOT NULL AND u.deletedAt < :before AND u.disabledAt IS NULL ORDER BY u.id")
    List<Long> heldBefore(@Param("before") LocalDateTime before);
}
