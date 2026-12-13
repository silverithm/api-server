package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.ApprovalDelegation;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ApprovalDelegationRepository extends JpaRepository<ApprovalDelegation, Long> {

    /** 철회되지 않았고 지금 기간 안인, from 이 to 에게 맡긴 위임 */
    @Query("SELECT d FROM ApprovalDelegation d WHERE d.companyId = :companyId AND d.revokedAt IS NULL "
            + "AND d.fromType = :fromType AND d.fromRefId = :fromRefId "
            + "AND d.toType = :toType AND d.toRefId = :toRefId "
            + "AND d.startAt <= :now AND d.endAt >= :now")
    List<ApprovalDelegation> findActive(@Param("companyId") Long companyId,
                                        @Param("fromType") ApprovalStep.ApproverType fromType,
                                        @Param("fromRefId") Long fromRefId,
                                        @Param("toType") ApprovalStep.ApproverType toType,
                                        @Param("toRefId") Long toRefId,
                                        @Param("now") LocalDateTime now);

    /** from 이 맡긴, 지금 유효한 모든 위임 (결재자에게 보낼 알림의 수신자 찾기) */
    @Query("SELECT d FROM ApprovalDelegation d WHERE d.companyId = :companyId AND d.revokedAt IS NULL "
            + "AND d.fromType = :fromType AND d.fromRefId = :fromRefId "
            + "AND d.startAt <= :now AND d.endAt >= :now")
    List<ApprovalDelegation> findActiveFrom(@Param("companyId") Long companyId,
                                            @Param("fromType") ApprovalStep.ApproverType fromType,
                                            @Param("fromRefId") Long fromRefId,
                                            @Param("now") LocalDateTime now);

    List<ApprovalDelegation> findByCompanyIdOrderByCreatedAtDesc(Long companyId);

    @Query("SELECT d FROM ApprovalDelegation d WHERE d.companyId = :companyId "
            + "AND ((d.fromType = :type AND d.fromRefId = :refId) OR (d.toType = :type AND d.toRefId = :refId)) "
            + "ORDER BY d.createdAt DESC")
    List<ApprovalDelegation> findMine(@Param("companyId") Long companyId,
                                      @Param("type") ApprovalStep.ApproverType type,
                                      @Param("refId") Long refId);

    /** 같은 조합의 안 끝난·안 철회된 위임 (겹침 검사용) */
    @Query("SELECT d FROM ApprovalDelegation d WHERE d.companyId = :companyId AND d.revokedAt IS NULL "
            + "AND d.fromType = :fromType AND d.fromRefId = :fromRefId "
            + "AND d.toType = :toType AND d.toRefId = :toRefId AND d.scope = :scope "
            + "AND d.startAt <= :endAt AND d.endAt >= :startAt")
    List<ApprovalDelegation> findOverlapping(@Param("companyId") Long companyId,
                                             @Param("fromType") ApprovalStep.ApproverType fromType,
                                             @Param("fromRefId") Long fromRefId,
                                             @Param("toType") ApprovalStep.ApproverType toType,
                                             @Param("toRefId") Long toRefId,
                                             @Param("scope") String scope,
                                             @Param("startAt") LocalDateTime startAt,
                                             @Param("endAt") LocalDateTime endAt);

    /** 결재함 열람: 내가 수임자로 있는(철회 안 된) 위임을 맡긴 사람들 */
    @Query("SELECT d FROM ApprovalDelegation d WHERE d.companyId = :companyId AND d.revokedAt IS NULL "
            + "AND d.toType = :toType AND d.toRefId = :toRefId")
    List<ApprovalDelegation> findNotRevokedTo(@Param("companyId") Long companyId,
                                              @Param("toType") ApprovalStep.ApproverType toType,
                                              @Param("toRefId") Long toRefId);
}
