package com.silverithm.vehicleplacementsystem.lab.repository;

import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTrip;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabTransportTripRepository extends JpaRepository<LabTransportTrip, Long> {

    Optional<LabTransportTrip> findByIdAndCompanyId(Long id, Long companyId);

    List<LabTransportTrip> findByMemberIdAndStatusOrderByStartedAtDesc(Long memberId, String status);

    List<LabTransportTrip> findByCompanyIdAndRunDateOrderByStartedAtAscIdAsc(Long companyId, LocalDate runDate);

    List<LabTransportTrip> findByMemberIdAndRunDateOrderByStartedAtAscIdAsc(Long memberId, LocalDate runDate);
}
