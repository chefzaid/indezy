package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.Client;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ClientRepository extends JpaRepository<Client, Long> {

    /** The names of the workspace's clients marked final: end clients to spot in offers. */
    @Query("select c.companyName from Client c where c.freelance.id = :freelanceId and c.isFinal = true")
    List<String> finalCompanyNames(@Param("freelanceId") Long freelanceId);

    List<Client> findByFreelanceId(Long freelanceId);

    List<Client> findByFreelanceIdIn(java.util.Collection<Long> freelanceIds);

    Optional<Client> findFirstByFreelanceIdAndCompanyNameIgnoreCase(Long freelanceId, String companyName);

    /** Owner workspace of the client, used by access checks without loading the entity graph. */
    @Query("SELECT c.freelance.id FROM Client c WHERE c.id = :id")
    Optional<Long> findOwnerFreelanceIdById(@Param("id") Long id);

    /** Each of {@code ids} with its owner workspace, for an access check of many at once. */
    @Query("SELECT c.id, c.freelance.id FROM Client c WHERE c.id IN :ids")
    java.util.List<Object[]> findOwnerFreelanceIds(@Param("ids") java.util.Collection<Long> ids);
}
