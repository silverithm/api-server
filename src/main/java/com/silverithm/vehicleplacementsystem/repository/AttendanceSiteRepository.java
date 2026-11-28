package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.AttendanceSite;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AttendanceSiteRepository extends JpaRepository<AttendanceSite, Long> {

    Optional<AttendanceSite> findByCompanyId(Long companyId);

    Optional<AttendanceSite> findByQrToken(String qrToken);
}
