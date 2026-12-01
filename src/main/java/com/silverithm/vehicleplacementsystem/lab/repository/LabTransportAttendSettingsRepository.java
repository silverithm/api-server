package com.silverithm.vehicleplacementsystem.lab.repository;

import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportAttendSettings;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabTransportAttendSettingsRepository extends JpaRepository<LabTransportAttendSettings, Long> {

    Optional<LabTransportAttendSettings> findByCompanyId(Long companyId);
}
