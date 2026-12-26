package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.CompanyWatch;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CompanyWatchRepository extends JpaRepository<CompanyWatch, Long> {

    List<CompanyWatch> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    Optional<CompanyWatch> findByUserIdAndCompanyKey(Long userId, String companyKey);

    List<CompanyWatch> findByCompanyKeyIn(Collection<String> companyKeys);

    boolean existsByUserIdAndCompanyKey(Long userId, String companyKey);

    void deleteByUserIdAndCompanyKey(Long userId, String companyKey);
}
