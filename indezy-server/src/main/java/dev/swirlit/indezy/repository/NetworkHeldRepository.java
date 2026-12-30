package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkHeld;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface NetworkHeldRepository extends JpaRepository<NetworkHeld, Long> {

    /** What is held, the oldest first. */
    List<NetworkHeld> findAllByOrderByCreatedAtAscIdAsc(Pageable page);

    List<NetworkHeld> findByAuthorIdAndCreatedAtAfter(Long authorId, LocalDateTime since);

    /** For the account's data export. */
    List<NetworkHeld> findByAuthorIdOrderByCreatedAtAsc(Long authorId);

    /** Held comments awaiting moderation under a post being removed. */
    List<NetworkHeld> findByPostId(Long postId);

    void deleteByPostId(Long postId);

    @Modifying
    @Query("UPDATE NetworkHeld h SET h.communityId = null WHERE h.communityId = :communityId")
    void clearCommunity(@Param("communityId") Long communityId);
}
