package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkBookmark;
import dev.swirlit.indezy.model.NetworkPost;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetworkBookmarkRepository extends JpaRepository<NetworkBookmark, Long> {

    Optional<NetworkBookmark> findByUserIdAndPostId(Long userId, Long postId);

    /** The member's saved posts, the latest saved first. */
    List<NetworkBookmark> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    /** Which of these posts the member saved. */
    List<NetworkBookmark> findByUserIdAndPostIdIn(Long userId, Collection<Long> postIds);

    /** DB-paged readable saved posts ordered by most recently bookmarked. */
    @Query(value = "select p from NetworkBookmark b, NetworkPost p, NetworkMember m, User u " +
        "where p.id = b.postId and m.userId = p.authorId and m.active = true " +
        "and u.id = p.authorId and u.deletedAt is null and u.disabledAt is null " +
        "and b.userId = :userId and p.authorId not in :hidden " +
        "and (p.communityId is null or p.communityId not in :closed) " +
        "order by b.createdAt desc, b.id desc",
        countQuery = "select count(p) from NetworkBookmark b, NetworkPost p, NetworkMember m, User u " +
            "where p.id = b.postId and m.userId = p.authorId and m.active = true " +
            "and u.id = p.authorId and u.deletedAt is null and u.disabledAt is null " +
            "and b.userId = :userId and p.authorId not in :hidden " +
            "and (p.communityId is null or p.communityId not in :closed)")
    Page<NetworkPost> findReadableSavedPosts(@Param("userId") Long userId, @Param("hidden") Collection<Long> hidden,
                                             @Param("closed") Collection<Long> closed, Pageable page);

    /** DB-paged readable saved posts carrying a given tag, ordered by most recently bookmarked. */
    @Query(value = "select p from NetworkBookmark b, NetworkPost p join p.tags t, NetworkMember m, User u " +
        "where p.id = b.postId and m.userId = p.authorId and m.active = true " +
        "and u.id = p.authorId and u.deletedAt is null and u.disabledAt is null " +
        "and b.userId = :userId and t = :tag and p.authorId not in :hidden " +
        "and (p.communityId is null or p.communityId not in :closed) " +
        "order by b.createdAt desc, b.id desc",
        countQuery = "select count(p) from NetworkBookmark b, NetworkPost p join p.tags t, NetworkMember m, User u " +
            "where p.id = b.postId and m.userId = p.authorId and m.active = true " +
            "and u.id = p.authorId and u.deletedAt is null and u.disabledAt is null " +
            "and b.userId = :userId and t = :tag and p.authorId not in :hidden " +
            "and (p.communityId is null or p.communityId not in :closed)")
    Page<NetworkPost> findReadableSavedPostsByTag(@Param("userId") Long userId, @Param("tag") String tag,
                                                  @Param("hidden") Collection<Long> hidden,
                                                  @Param("closed") Collection<Long> closed, Pageable page);

    /** Distinct sorted tags across all readable saved posts of the member. */
    @Query("select distinct t from NetworkBookmark b, NetworkPost p join p.tags t, NetworkMember m, User u " +
        "where p.id = b.postId and m.userId = p.authorId and m.active = true " +
        "and u.id = p.authorId and u.deletedAt is null and u.disabledAt is null " +
        "and b.userId = :userId and p.authorId not in :hidden " +
        "and (p.communityId is null or p.communityId not in :closed) " +
        "order by t asc")
    List<String> findReadableSavedTags(@Param("userId") Long userId, @Param("hidden") Collection<Long> hidden,
                                       @Param("closed") Collection<Long> closed);

    @Modifying
    @Query("delete from NetworkBookmark b where b.postId = :postId")
    void deleteByPostId(@Param("postId") Long postId);

    long countByPostId(Long postId);
}
