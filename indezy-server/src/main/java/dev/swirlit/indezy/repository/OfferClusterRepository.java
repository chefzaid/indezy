package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.OfferCluster;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;

@Repository
public interface OfferClusterRepository extends JpaRepository<OfferCluster, String> {

    @Modifying(flushAutomatically = true)
    @Query("delete from OfferCluster c where c.updatedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
