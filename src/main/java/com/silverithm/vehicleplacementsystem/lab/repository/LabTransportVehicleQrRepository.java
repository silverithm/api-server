package com.silverithm.vehicleplacementsystem.lab.repository;

import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportVehicleQr;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabTransportVehicleQrRepository extends JpaRepository<LabTransportVehicleQr, Long> {

    List<LabTransportVehicleQr> findByCompanyId(Long companyId);

    Optional<LabTransportVehicleQr> findByVehicleIdAndCompanyId(Long vehicleId, Long companyId);

    Optional<LabTransportVehicleQr> findByTokenAndCompanyId(String token, Long companyId);
}
