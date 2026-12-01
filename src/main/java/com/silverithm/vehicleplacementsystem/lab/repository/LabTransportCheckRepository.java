package com.silverithm.vehicleplacementsystem.lab.repository;

import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportCheck;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabTransportCheckRepository extends JpaRepository<LabTransportCheck, Long> {

    List<LabTransportCheck> findByCompanyIdAndCheckedAtGreaterThanEqualAndCheckedAtLessThanOrderByCheckedAtAscIdAsc(
            Long companyId, LocalDateTime from, LocalDateTime to);

    Optional<LabTransportCheck> findByIdAndCompanyId(Long id, Long companyId);
}
