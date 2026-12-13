package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.ApprovalAuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface ApprovalAuditLogRepository extends JpaRepository<ApprovalAuditLog, Long> {

    String FILTER = "FROM ApprovalAuditLog l WHERE l.companyId = :companyId "
            + "AND (:requestId IS NULL OR l.requestId = :requestId) "
            + "AND (:actorId IS NULL OR l.actorRefId = :actorId) "
            + "AND (:action IS NULL OR l.action = :action) "
            + "AND l.createdAt >= :from AND l.createdAt <= :to ";

    @Query("SELECT l " + FILTER + "ORDER BY l.createdAt DESC, l.id DESC")
    Page<ApprovalAuditLog> search(@Param("companyId") Long companyId, @Param("requestId") Long requestId,
                                  @Param("actorId") Long actorId, @Param("action") String action,
                                  @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                  Pageable pageable);

    /** 같은 사람이 같은 문서를 같은 동작으로 since 이후에 이미 남겼는가 (열람 중복 제외용) */
    boolean existsByCompanyIdAndRequestIdAndActorTypeAndActorRefIdAndActionAndCreatedAtAfter(
            Long companyId, Long requestId, String actorType, Long actorRefId, String action, LocalDateTime since);
}
