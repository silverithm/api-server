package com.silverithm.vehicleplacementsystem.lab.repository;

import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportHome;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabTransportHomeRepository extends JpaRepository<LabTransportHome, Long> {

    List<LabTransportHome> findByCompanyId(Long companyId);

    Optional<LabTransportHome> findByCompanyIdAndElderlyId(Long companyId, Long elderlyId);

    long countByCompanyId(Long companyId);

    void deleteByCompanyIdAndElderlyId(Long companyId, Long elderlyId);
}
