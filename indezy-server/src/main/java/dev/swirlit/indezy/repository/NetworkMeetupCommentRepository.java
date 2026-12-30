package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkMeetupComment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface NetworkMeetupCommentRepository extends JpaRepository<NetworkMeetupComment, Long> {

    List<NetworkMeetupComment> findByMeetupIdOrderByCreatedAtAscIdAsc(Long meetupId);

    List<NetworkMeetupComment> findByAuthorIdOrderByCreatedAtAsc(Long authorId);

    long countByAuthorIdAndCreatedAtAfter(Long authorId, LocalDateTime after);
}
