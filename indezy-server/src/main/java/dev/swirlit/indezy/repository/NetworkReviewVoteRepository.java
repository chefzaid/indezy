package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkReviewVote;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetworkReviewVoteRepository extends JpaRepository<NetworkReviewVote, Long> {

    Optional<NetworkReviewVote> findByReviewIdAndUserId(Long reviewId, Long userId);

    List<NetworkReviewVote> findByReviewIdIn(Collection<Long> reviewIds);

    List<NetworkReviewVote> findByUserId(Long userId);

    long countByReviewId(Long reviewId);

    void deleteByReviewId(Long reviewId);
}
