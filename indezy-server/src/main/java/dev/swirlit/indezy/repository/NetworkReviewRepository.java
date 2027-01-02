package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface NetworkReviewRepository extends JpaRepository<NetworkReview, Long> {

    List<NetworkReview> findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc(String companyKey, NetworkReviewStatus status);

    List<NetworkReview> findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(Collection<String> companyKeys, NetworkReviewStatus status);

    List<NetworkReview> findByCompanyKey(String companyKey);

    Optional<NetworkReview> findByAuthorIdAndCompanyKey(Long authorId, String companyKey);

    Optional<NetworkReview> findFirstByAuthorIdAndCompanyKeyIn(Long authorId, Collection<String> companyKeys);

    Optional<NetworkReview> findByAuthorIdAndCompanyKeyAndTrack(Long authorId, String companyKey, NetworkReviewTrack track);

    Optional<NetworkReview> findFirstByAuthorIdAndCompanyKeyInAndTrack(Long authorId, Collection<String> companyKeys, NetworkReviewTrack track);

    List<NetworkReview> findByAuthorId(Long authorId);

    List<NetworkReview> findByStatusOrderByUpdatedAtAscIdAsc(NetworkReviewStatus status, Pageable page);

    List<NetworkReview> findByStatusOrderByUpdatedAtDescIdDesc(NetworkReviewStatus status);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE NetworkReview r SET r.clientId = NULL WHERE r.clientId = :clientId")
    int clearClient(@Param("clientId") Long clientId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE NetworkReview r SET r.clientId = NULL WHERE r.clientId IN :clientIds")
    int clearClients(@Param("clientIds") Collection<Long> clientIds);
}
