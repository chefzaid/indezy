package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkMessage;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface NetworkMessageRepository extends JpaRepository<NetworkMessage, Long> {

    /**
     * Stands for "no time given" in the queries below. PostgreSQL cannot type a null timestamp parameter in a
     * {@code :time is null or ...} test ("could not determine data type of parameter"), which H2 accepts, so a missing
     * time is sent as this day, older than any message, and the queries never test a parameter for null.
     */
    LocalDateTime BEGINNING = LocalDateTime.of(2000, 1, 1, 0, 0);

    /** A conversation's messages before the given id (all with none), the newest first. */
    @Query("select m from NetworkMessage m where m.conversationId = :conversationId and (:before is null or m.id < :before) " +
        "order by m.id desc")
    List<NetworkMessage> page(@Param("conversationId") Long conversationId, @Param("before") Long before, Pageable page);

    /** The latest message of each of these conversations. */
    @Query("select m from NetworkMessage m where m.id in (select max(n.id) from NetworkMessage n where n.conversationId in :ids " +
        "group by n.conversationId)")
    List<NetworkMessage> latest(@Param("ids") Collection<Long> conversationIds);

    /** As {@link #unread}, for many of the reader's conversations read together: each conversation's id and its count, those with none left out. */
    @Query("select m.conversationId, count(m) from NetworkMessage m, NetworkConversationMember p where p.conversationId = m.conversationId " +
        "and p.userId = :readerId and m.conversationId in :ids and m.senderId <> :readerId and m.createdAt > coalesce(p.lastReadAt, :beginning) " +
        "group by m.conversationId")
    List<Object[]> unreadIn(@Param("ids") Collection<Long> conversationIds, @Param("readerId") Long readerId, @Param("beginning") LocalDateTime beginning);

    /** How many messages others sent in a conversation after the given time (all with none). */
    default long unread(Long conversationId, Long readerId, LocalDateTime since) {
        return unreadAfter(conversationId, readerId, since == null ? BEGINNING : since);
    }

    @Query("select count(m) from NetworkMessage m where m.conversationId = :conversationId and m.senderId <> :readerId " +
        "and m.createdAt > :since")
    long unreadAfter(@Param("conversationId") Long conversationId, @Param("readerId") Long readerId, @Param("since") LocalDateTime since);

    /** The messages of these conversations matching a LIKE pattern on their text, case aside, the latest first. */
    @Query("select m from NetworkMessage m where m.conversationId in :ids and m.deletedAt is null and lower(m.text) like :pattern " +
        "escape '\\' order by m.id desc")
    List<NetworkMessage> search(@Param("ids") Collection<Long> conversationIds, @Param("pattern") String pattern, Pageable page);

    List<NetworkMessage> findByConversationIdOrderByIdAsc(Long conversationId);

    List<NetworkMessage> findByConversationIdOrderByIdAsc(Long conversationId, Pageable pageable);

    /** Clears broken taken-project links on opportunity cards when the imported opportunity is deleted. */
    @Modifying(flushAutomatically = true)
    @Query("update NetworkMessage m set m.card.takenProjectId = null where m.card.takenProjectId = :projectId")
    int clearCardTakenProject(@Param("projectId") Long projectId);

    /** How many messages others sent in a conversation between the two times (from the start with none), the deleted aside. */
    default long between(Long conversationId, Long readerId, LocalDateTime after, LocalDateTime before) {
        return countBetween(conversationId, readerId, after == null ? BEGINNING : after, before);
    }

    @Query("select count(m) from NetworkMessage m where m.conversationId = :conversationId and m.senderId <> :readerId " +
        "and m.deletedAt is null and m.createdAt > :after and m.createdAt <= :before")
    long countBetween(@Param("conversationId") Long conversationId, @Param("readerId") Long readerId, @Param("after") LocalDateTime after,
                      @Param("before") LocalDateTime before);

    /** When the latest of those messages was sent. */
    default LocalDateTime latestBetween(Long conversationId, Long readerId, LocalDateTime after, LocalDateTime before) {
        return latestSentBetween(conversationId, readerId, after == null ? BEGINNING : after, before);
    }

    @Query("select max(m.createdAt) from NetworkMessage m where m.conversationId = :conversationId and m.senderId <> :readerId " +
        "and m.deletedAt is null and m.createdAt > :after and m.createdAt <= :before")
    LocalDateTime latestSentBetween(@Param("conversationId") Long conversationId, @Param("readerId") Long readerId,
                                    @Param("after") LocalDateTime after, @Param("before") LocalDateTime before);

    /** Batched unread count and latest timestamp across a member's unmuted conversations awaiting email notification. */
    @Query("select m.conversationId, count(m), max(m.createdAt) from NetworkMessage m, NetworkConversationMember p " +
        "where p.conversationId = m.conversationId and p.userId = :readerId and m.conversationId in :ids " +
        "and m.senderId <> :readerId and m.deletedAt is null and m.createdAt <= :before " +
        "and m.createdAt > coalesce(case when p.lastReadAt is null then p.emailedUntil " +
        "when p.emailedUntil is null then p.lastReadAt " +
        "when p.lastReadAt >= p.emailedUntil then p.lastReadAt else p.emailedUntil end, :beginning) " +
        "group by m.conversationId")
    List<Object[]> waitingSummary(@Param("ids") Collection<Long> conversationIds, @Param("readerId") Long readerId,
                                  @Param("before") LocalDateTime before, @Param("beginning") LocalDateTime beginning);

    long countBySenderIdAndCreatedAtAfter(Long senderId, LocalDateTime since);

    boolean existsByConversationIdAndSenderId(Long conversationId, Long senderId);

    /** Conversation IDs among {@code ids} where {@code senderId} has already sent at least one message. */
    @Query("select distinct m.conversationId from NetworkMessage m where m.conversationId in :ids and m.senderId = :senderId")
    List<Long> conversationIdsSentBy(@Param("ids") Collection<Long> conversationIds, @Param("senderId") Long senderId);

    List<NetworkMessage> findBySenderIdOrderByCreatedAtAsc(Long senderId);

    @Modifying(flushAutomatically = true)
    @Query("delete from NetworkMessage m where m.conversationId = :conversationId")
    void deleteByConversationId(@Param("conversationId") Long conversationId);
}
