package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkPost;
import dev.swirlit.indezy.model.enums.NetworkPostKind;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetworkPostRepository extends JpaRepository<NetworkPost, Long> {

    /** The posts of these authors, the newest first. */
    Page<NetworkPost> findByAuthorIdInOrderByCreatedAtDescIdDesc(Collection<Long> authorIds, Pageable page);

    /** A member's posts excluding private communities the viewer cannot read, the newest first. */
    @Query(value = "select p from NetworkPost p where p.authorId = :authorId and (p.communityId is null or p.communityId not in :closed) " +
        "order by p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p where p.authorId = :authorId and (p.communityId is null or p.communityId not in :closed)")
    Page<NetworkPost> byAuthorExcludingCommunities(@Param("authorId") Long authorId, @Param("closed") Collection<Long> closed, Pageable page);

    Optional<NetworkPost> findByIdAndAuthorId(Long id, Long authorId);

    long countByAuthorIdAndCreatedAtAfter(Long authorId, LocalDateTime since);

    List<NetworkPost> findByRepostOfIdIn(Collection<Long> originalIds);

    /**
     * The posts of these authors, naming one of these tags or posted in one of these communities, but by the excluded
     * authors, the newest first.
     */
    @Query(value = "select distinct p from NetworkPost p left join p.tags t where (p.authorId in :authors or t in :tags " +
        "or p.communityId in :communities) and p.authorId not in :excluded order by p.createdAt desc, p.id desc",
        countQuery = "select count(distinct p) from NetworkPost p left join p.tags t where (p.authorId in :authors or t in :tags " +
            "or p.communityId in :communities) and p.authorId not in :excluded")
    Page<NetworkPost> feed(@Param("authors") Collection<Long> authors, @Param("tags") Collection<String> tags,
                           @Param("communities") Collection<Long> communities, @Param("excluded") Collection<Long> excluded, Pageable page);

    /** The posts whose text holds what was searched (a LIKE pattern on the folded text) but the excluded authors', the newest first. */
    @Query(value = "select p from NetworkPost p where p.searchText like :pattern escape '\\' and p.authorId not in :excluded " +
        "order by p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p where p.searchText like :pattern escape '\\' and p.authorId not in :excluded")
    Page<NetworkPost> search(@Param("pattern") String pattern, @Param("excluded") Collection<Long> excluded, Pageable page);

    /** The search with its filters: posts of the kinds given, since a time, but the excluded authors', the newest first. */
    @Query(value = "select p from NetworkPost p where p.searchText like :pattern escape '\\' and p.authorId not in :excluded " +
        "and p.kind in :kinds and p.createdAt >= :since order by p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p where p.searchText like :pattern escape '\\' and p.authorId not in :excluded " +
            "and p.kind in :kinds and p.createdAt >= :since")
    Page<NetworkPost> searchFiltered(@Param("pattern") String pattern, @Param("excluded") Collection<Long> excluded,
                                     @Param("kinds") Collection<NetworkPostKind> kinds, @Param("since") LocalDateTime since, Pageable page);

    /** The same, from the authors given only (the members the reader follows). */
    @Query(value = "select p from NetworkPost p where p.searchText like :pattern escape '\\' and p.authorId in :authors " +
        "and p.authorId not in :excluded and p.kind in :kinds and p.createdAt >= :since order by p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p where p.searchText like :pattern escape '\\' and p.authorId in :authors " +
            "and p.authorId not in :excluded and p.kind in :kinds and p.createdAt >= :since")
    Page<NetworkPost> searchFrom(@Param("pattern") String pattern, @Param("authors") Collection<Long> authors,
                                 @Param("excluded") Collection<Long> excluded, @Param("kinds") Collection<NetworkPostKind> kinds,
                                 @Param("since") LocalDateTime since, Pageable page);

    /** The posts of a kind (the missions passed on, say) but those of the excluded authors, the newest first. */
    @Query(value = "select p from NetworkPost p where p.kind = :kind and p.authorId not in :excluded order by p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p where p.kind = :kind and p.authorId not in :excluded")
    Page<NetworkPost> ofKind(@Param("kind") NetworkPostKind kind, @Param("excluded") Collection<Long> excluded, Pageable page);

    /** How many posts of the home feed (as {@link #feed}) by others than the reader came after the given time, excluding closed private communities. */
    @Query("select count(distinct p) from NetworkPost p left join p.tags t where (p.authorId in :authors or t in :tags " +
        "or p.communityId in :communities) and p.authorId not in :excluded and (p.communityId is null or p.communityId not in :closed) " +
        "and p.authorId <> :reader and p.createdAt > :since")
    long feedNewer(@Param("authors") Collection<Long> authors, @Param("tags") Collection<String> tags,
                   @Param("communities") Collection<Long> communities,
                   @Param("excluded") Collection<Long> excluded, @Param("closed") Collection<Long> closed,
                   @Param("reader") Long reader, @Param("since") LocalDateTime since);

    /** The posts since then, with their tags. */
    @Query("select distinct p from NetworkPost p left join fetch p.tags where p.createdAt >= :since")
    List<NetworkPost> recentWithTags(@Param("since") LocalDateTime since);

    /** The tags in use matching a LIKE pattern (an underscore escaped by a backslash), the most used first. */
    @Query("select t from NetworkPost p join p.tags t where t like :pattern escape '\\' group by t order by count(p) desc, t asc")
    List<String> tagsStartingWith(@Param("pattern") String pattern, Pageable page);

    /** The tags in use among posts the reader can read matching a LIKE pattern, the most used first. */
    @Query("select t from NetworkPost p join p.tags t where t like :pattern escape '\\' and p.authorId not in :excluded " +
        "and (p.communityId is null or p.communityId not in :closed) group by t order by count(p) desc, t asc")
    List<String> tagsStartingWithReadable(@Param("pattern") String pattern, @Param("excluded") Collection<Long> excluded,
                                          @Param("closed") Collection<Long> closed, Pageable page);

    /** The posts naming one of these tags since then, with their tags. */
    @Query("select distinct p from NetworkPost p join fetch p.tags t where p.id in " +
        "(select q.id from NetworkPost q join q.tags u where u in :tags and q.createdAt >= :since)")
    List<NetworkPost> taggedSince(@Param("tags") Collection<String> tags, @Param("since") LocalDateTime since);

    List<NetworkPost> findByAuthorIdAndCreatedAtAfter(Long authorId, LocalDateTime since);

    /** The latest posts, the newest first. */
    List<NetworkPost> findAllByOrderByCreatedAtDescIdDesc(Pageable page);

    /** A tag's posts but those of the excluded authors, the most liked (whatever the reaction) first, then the newest. */
    @Query(value = "select p from NetworkPost p join p.tags t where t = :tag and p.authorId not in :excluded " +
        "order by (select count(l) from NetworkLike l where l.postId = p.id) desc, p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p join p.tags t where t = :tag and p.authorId not in :excluded")
    Page<NetworkPost> tagByLikes(@Param("tag") String tag, @Param("excluded") Collection<Long> excluded, Pageable page);

    long countByAuthorIdAndKindAndCreatedAtAfter(Long authorId, NetworkPostKind kind, LocalDateTime since);

    /** Posts saved before the folded text was kept, to fill it in. */
    List<NetworkPost> findTop500BySearchTextIsNull();

    /** A community's posts but those of the excluded authors, the newest first. */
    @Query(value = "select p from NetworkPost p where p.communityId = :communityId and p.authorId not in :excluded " +
        "order by p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p where p.communityId = :communityId and p.authorId not in :excluded")
    Page<NetworkPost> inCommunity(@Param("communityId") Long communityId, @Param("excluded") Collection<Long> excluded, Pageable page);

    /** A community's posts matching a folded text search pattern, excluding blocked/muted authors, newest first. */
    @Query(value = "select p from NetworkPost p where p.communityId = :communityId and p.searchText like :pattern escape '\\' " +
        "and p.authorId not in :excluded order by p.createdAt desc, p.id desc",
        countQuery = "select count(p) from NetworkPost p where p.communityId = :communityId and p.searchText like :pattern escape '\\' " +
            "and p.authorId not in :excluded")
    Page<NetworkPost> inCommunitySearch(@Param("communityId") Long communityId, @Param("pattern") String pattern,
                                        @Param("excluded") Collection<Long> excluded, Pageable page);

    /** A community deleted, its posts stay as plain posts. */
    @Modifying(flushAutomatically = true)
    @Query("update NetworkPost p set p.communityId = null where p.communityId = :communityId")
    int clearCommunity(@Param("communityId") Long communityId);

    /** The latest 500 posts of a kind (the missions passed on) but the excluded authors', the newest first, to filter. */
    List<NetworkPost> findTop500ByKindAndAuthorIdNotInOrderByCreatedAtDescIdDesc(NetworkPostKind kind, Collection<Long> excluded);

    /** The posts of some members since a moment, the newest first, 500 at most: the weekly digest's. */
    List<NetworkPost> findTop500ByAuthorIdInAndCreatedAtAfterOrderByCreatedAtDesc(Collection<Long> authorIds, LocalDateTime since);
}
