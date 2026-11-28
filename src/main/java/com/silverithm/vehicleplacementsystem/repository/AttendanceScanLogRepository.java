package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.AttendanceScanLog;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AttendanceScanLogRepository extends JpaRepository<AttendanceScanLog, Long> {

    List<AttendanceScanLog> findByCompanyIdAndScannedAtGreaterThanEqualAndScannedAtLessThanOrderByScannedAtDesc(
            Long companyId, LocalDateTime from, LocalDateTime to);
}
