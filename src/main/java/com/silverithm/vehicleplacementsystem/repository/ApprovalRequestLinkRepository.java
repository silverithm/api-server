package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.ApprovalRequestLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ApprovalRequestLinkRepository extends JpaRepository<ApprovalRequestLink, ApprovalRequestLink.Key> {

    List<ApprovalRequestLink> findByRequestIdOrderByCreatedAtAsc(Long requestId);

    void deleteByRequestId(Long requestId);
}
