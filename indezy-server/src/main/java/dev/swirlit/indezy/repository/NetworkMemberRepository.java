package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkMember;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetworkMemberRepository extends JpaRepository<NetworkMember, Long> {

    /** Marks these members seen now: they have the app open. */
    @Modifying(flushAutomatically = true)
    @Query("update NetworkMember m set m.lastSeenAt = :now where m.userId in :userIds")
    int markSeen(@Param("userIds") Collection<Long> userIds, @Param("now") Instant now);

    Optional<NetworkMember> findByUserId(Long userId);

    /** The member's active network membership, only while their account is neither deleted nor disabled. */
    @Query("SELECT m FROM NetworkMember m, User u WHERE m.userId = :userId AND u.id = m.userId " +
        "AND m.active = true AND u.deletedAt IS NULL AND u.disabledAt IS NULL")
    Optional<NetworkMember> findActiveMember(@Param("userId") Long userId);

    List<NetworkMember> findByUserIdInAndActiveTrue(java.util.Collection<Long> userIds);

    List<NetworkMember> findByUserIdIn(java.util.Collection<Long> userIds);

    Optional<NetworkMember> findByHandle(String handle);

    List<NetworkMember> findByHandleInAndActiveTrue(Collection<String> handles);

    List<NetworkMember> findByActiveTrue();

    /** The members in the network whose card is private. */
    List<NetworkMember> findByActiveTrueAndPrivateCardTrue();

    /** Network members currently banned or under an active suspension. */
    @Query("SELECT m FROM NetworkMember m WHERE m.bannedAt IS NOT NULL OR (m.suspendedUntil IS NOT NULL AND m.suspendedUntil > :now) " +
        "ORDER BY COALESCE(m.bannedAt, m.suspendedUntil) DESC")
    List<NetworkMember> findSanctioned(@Param("now") Instant now);
}
