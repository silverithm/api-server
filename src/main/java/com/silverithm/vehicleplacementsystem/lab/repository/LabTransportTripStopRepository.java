package com.silverithm.vehicleplacementsystem.lab.repository;

import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTripStop;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabTransportTripStopRepository extends JpaRepository<LabTransportTripStop, Long> {

    List<LabTransportTripStop> findByTripIdOrderByStopAtAscIdAsc(Long tripId);
}
