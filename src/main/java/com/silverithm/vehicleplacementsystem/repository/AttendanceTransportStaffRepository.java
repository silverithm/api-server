package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.AttendanceTransportStaff;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttendanceTransportStaffRepository extends JpaRepository<AttendanceTransportStaff, Long> {

    List<AttendanceTransportStaff> findByCompanyIdOrderByIdAsc(Long companyId);

    boolean existsByCompanyIdAndPersonKey(Long companyId, String personKey);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from AttendanceTransportStaff s where s.companyId = :companyId")
    void deleteAllInCompany(@Param("companyId") Long companyId);
}
