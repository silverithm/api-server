package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.CompanyTeam;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CompanyTeamRepository extends JpaRepository<CompanyTeam, Long> {

    List<CompanyTeam> findByCompanyIdOrderBySortOrderAscIdAsc(Long companyId);

    Optional<CompanyTeam> findByIdAndCompanyId(Long id, Long companyId);

    boolean existsByCompanyIdAndName(Long companyId, String name);
}
