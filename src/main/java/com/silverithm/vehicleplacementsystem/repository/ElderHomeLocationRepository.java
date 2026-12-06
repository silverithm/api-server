package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.ElderHomeLocation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ElderHomeLocationRepository extends JpaRepository<ElderHomeLocation, Long> {

    List<ElderHomeLocation> findByCompanyId(Long companyId);

    long countByCompanyId(Long companyId);
}
