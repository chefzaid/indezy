package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.ExternalCompanySnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExternalCompanySnapshotRepository extends JpaRepository<ExternalCompanySnapshot, Long> {

    Optional<ExternalCompanySnapshot> findByFreelanceIdAndClientIdAndSource(Long freelanceId, Long clientId, String source);

    Optional<ExternalCompanySnapshot> findFirstByFreelanceIdAndClientIdOrderByCapturedAtDescIdDesc(Long freelanceId, Long clientId);

    List<ExternalCompanySnapshot> findByFreelanceIdOrderByCapturedAtDescIdDesc(Long freelanceId);

    void deleteByFreelanceIdAndClientIdAndSource(Long freelanceId, Long clientId, String source);

    void deleteByClientId(Long clientId);

    void deleteByClientIdIn(Collection<Long> clientIds);
}
