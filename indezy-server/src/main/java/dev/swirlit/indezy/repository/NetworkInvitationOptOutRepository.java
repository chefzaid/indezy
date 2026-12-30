package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.NetworkInvitationOptOut;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Set;

public interface NetworkInvitationOptOutRepository extends JpaRepository<NetworkInvitationOptOut, Long> {

    boolean existsByEmailHash(String emailHash);

    @Query("select o.emailHash from NetworkInvitationOptOut o where o.emailHash in :hashes")
    Set<String> findEmailHashesByEmailHashIn(@Param("hashes") Collection<String> hashes);
}
