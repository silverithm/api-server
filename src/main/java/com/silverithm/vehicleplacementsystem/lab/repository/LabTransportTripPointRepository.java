package com.silverithm.vehicleplacementsystem.lab.repository;

import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTripPoint;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabTransportTripPointRepository extends JpaRepository<LabTransportTripPoint, Long> {

    List<LabTransportTripPoint> findByTripIdOrderByRecordedAtAscIdAsc(Long tripId);
}
