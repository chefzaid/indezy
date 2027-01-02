package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkMessageReaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetworkMessageReactionRepository extends JpaRepository<NetworkMessageReaction, Long> {

    List<NetworkMessageReaction> findByMessageIdIn(Collection<Long> messageIds);

    Optional<NetworkMessageReaction> findByMessageIdAndUserId(Long messageId, Long userId);

    /** For the account's data export. */
    List<NetworkMessageReaction> findByUserId(Long userId);

    @Modifying(flushAutomatically = true)
    @Query("delete from NetworkMessageReaction r where r.messageId in :messageIds")
    void deleteByMessageIdIn(@Param("messageIds") Collection<Long> messageIds);
}
