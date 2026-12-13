package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest.ApprovalStatus;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType;
import com.silverithm.vehicleplacementsystem.entity.Company;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, Long> {

    /** 감사 로그용 제목만 한 번에 — 본문(form_data)은 읽지 않는다 */
    @Query("SELECT a.id, a.title FROM ApprovalRequest a WHERE a.company.id = :companyId AND a.id IN :ids")
    List<Object[]> findTitlesByIds(@Param("companyId") Long companyId, @Param("ids") java.util.Collection<Long> ids);

    List<ApprovalRequest> findByCompanyOrderByCreatedAtDesc(Company company);

    List<ApprovalRequest> findByCompanyIdOrderByCreatedAtDesc(Long companyId);

    List<ApprovalRequest> findByCompanyIdAndStatusOrderByCreatedAtDesc(Long companyId, ApprovalStatus status);

    List<ApprovalRequest> findByRequesterIdOrderByCreatedAtDesc(String requesterId);

    @Query("SELECT a FROM ApprovalRequest a WHERE a.company.id = :companyId " +
           "AND (:status IS NULL OR a.status = :status) " +
           "AND a.createdAt >= :startDate AND a.createdAt <= :endDate " +
           "ORDER BY a.createdAt DESC")
    List<ApprovalRequest> findByCompanyIdAndFilters(
            @Param("companyId") Long companyId,
            @Param("status") ApprovalStatus status,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate
    );

    @Query("SELECT a FROM ApprovalRequest a WHERE a.company.id = :companyId " +
           "AND (:status IS NULL OR a.status = :status) " +
           "AND a.createdAt >= :startDate AND a.createdAt <= :endDate " +
           "AND (LOWER(a.title) LIKE LOWER(CONCAT('%', :searchQuery, '%')) " +
           "OR LOWER(a.requesterName) LIKE LOWER(CONCAT('%', :searchQuery, '%'))) " +
           "ORDER BY a.createdAt DESC")
    List<ApprovalRequest> findByCompanyIdAndFiltersWithSearch(
            @Param("companyId") Long companyId,
            @Param("status") ApprovalStatus status,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate,
            @Param("searchQuery") String searchQuery
    );

    /**
     * 열람 가능 조건 — 다음 중 하나면 그 문서를 볼 수 있다.
     * <ol>
     *   <li>기관 관리자 (:isAdmin)</li>
     *   <li>기안자 본인</li>
     *   <li>결재선에 이름이 오른 사람</li>
     *   <li>문서 열람 대상으로 개인 지정됐거나, 지정된 직책을 가진 사람</li>
     * </ol>
     * 값이 없는 파라미터는 -1을 넘겨 어디에도 매칭되지 않게 한다(널 비교 회피).
     */
    String VIEWABLE_CONDITION =
            "AND (:isAdmin = TRUE "
            + "OR a.requesterId = :callerLegacyId "
            + "OR EXISTS (SELECT 1 FROM ApprovalStep s WHERE s.approvalRequest = a "
            + "           AND ((s.approverType = :callerStepType AND s.approverRefId = :callerRefId) "
            + "                OR (s.processedByType = :callerStepType AND s.processedByRefId = :callerRefId))) "
            + "OR EXISTS (SELECT 1 FROM ApprovalStep s3, ApprovalDelegation dg WHERE s3.approvalRequest = a "
            + "           AND dg.companyId = a.company.id AND dg.revokedAt IS NULL "
            + "           AND dg.startAt <= :now AND dg.endAt >= :now "
            + "           AND (dg.scope = 'ALL' OR dg.templateId = a.template.id) "
            + "           AND dg.toType = :callerStepType AND dg.toRefId = :callerRefId "
            + "           AND dg.fromType = s3.approverType AND dg.fromRefId = s3.approverRefId) "
            + "OR EXISTS (SELECT 1 FROM ApprovalRequestViewer v WHERE v.approvalRequest = a "
            + "           AND ((v.viewerType = :callerViewerType AND v.refId = :callerRefId) "
            + "                OR (v.viewerType = ApprovalViewerType.POSITION "
            + "                    AND v.refId = :callerPositionId)))) ";

    /**
     * 결재함 목록 — 상태·기간·양식·대분류로 거르고, 검색어는 제목/기안자/양식명/첨부파일명/
     * 본문/결재자명/열람 대상명을 함께 훑는다. 검색어와 선택 필터는 null이면 무시된다.
     */
    @Query("SELECT DISTINCT a FROM ApprovalRequest a LEFT JOIN a.template t "
           + "WHERE a.company.id = :companyId "
           + "AND a.status <> ApprovalStatus.DRAFT "
           + "AND (:status IS NULL OR a.status = :status) "
           + "AND a.createdAt >= :startDate AND a.createdAt <= :endDate "
           + "AND (:templateId IS NULL OR t.id = :templateId) "
           + "AND (:category IS NULL "
           + "     OR (:category = '__NONE__' AND (t.category IS NULL OR t.category = '')) "
           + "     OR t.category = :category) "
           + "AND (:searchQuery IS NULL "
           + "     OR LOWER(a.title) LIKE LOWER(CONCAT('%', :searchQuery, '%')) "
           + "     OR LOWER(a.requesterName) LIKE LOWER(CONCAT('%', :searchQuery, '%')) "
           + "     OR LOWER(t.name) LIKE LOWER(CONCAT('%', :searchQuery, '%')) "
           + "     OR LOWER(a.docNumberDisplay) LIKE LOWER(CONCAT('%', :searchQuery, '%')) "
           + "     OR LOWER(a.externalDocNumber) LIKE LOWER(CONCAT('%', :searchQuery, '%')) "
           + "     OR LOWER(a.attachmentFileName) LIKE LOWER(CONCAT('%', :searchQuery, '%')) "
           + "     OR (a.docText IS NULL AND LOWER(a.formData) LIKE LOWER(CONCAT('%', :searchQuery, '%'))) "
           + "     OR LOWER(a.docText) LIKE LOWER(CONCAT('%', :searchQuery, '%')) "
           + "     OR EXISTS (SELECT 1 FROM ApprovalStep s2 WHERE s2.approvalRequest = a "
           + "                AND LOWER(s2.approverName) LIKE LOWER(CONCAT('%', :searchQuery, '%'))) "
           + "     OR EXISTS (SELECT 1 FROM ApprovalRequestViewer v2 WHERE v2.approvalRequest = a "
           + "                AND LOWER(v2.viewerName) LIKE LOWER(CONCAT('%', :searchQuery, '%')))) "
           + VIEWABLE_CONDITION
           + "ORDER BY a.createdAt DESC")
    List<ApprovalRequest> searchViewableAt(
            @Param("companyId") Long companyId,
            @Param("status") ApprovalStatus status,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate,
            @Param("templateId") Long templateId,
            @Param("category") String category,
            @Param("searchQuery") String searchQuery,
            @Param("isAdmin") boolean isAdmin,
            @Param("callerLegacyId") String callerLegacyId,
            @Param("callerStepType") ApprovalStep.ApproverType callerStepType,
            @Param("callerViewerType") ApprovalViewerType callerViewerType,
            @Param("callerRefId") Long callerRefId,
            @Param("callerPositionId") Long callerPositionId,
            @Param("now") LocalDateTime now
    );

    /** 결재함 목록 — 위임(대결) 기간은 지금 시각 기준 */
    default List<ApprovalRequest> searchViewable(Long companyId, ApprovalStatus status, LocalDateTime startDate,
                                                 LocalDateTime endDate, Long templateId, String category,
                                                 String searchQuery, boolean isAdmin, String callerLegacyId,
                                                 ApprovalStep.ApproverType callerStepType,
                                                 ApprovalViewerType callerViewerType, Long callerRefId,
                                                 Long callerPositionId) {
        return searchViewableAt(companyId, status, startDate, endDate, templateId, category, searchQuery, isAdmin,
                callerLegacyId, callerStepType, callerViewerType, callerRefId, callerPositionId, LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
    }

    /** 결재함 탭 카운트 — 목록과 같은 열람 범위로 상태별 건수를 센다 (기간·검색은 적용하지 않는다) */
    @Query("SELECT a.status, COUNT(DISTINCT a) FROM ApprovalRequest a "
           + "WHERE a.company.id = :companyId "
           + "AND a.status <> ApprovalStatus.DRAFT "
           + VIEWABLE_CONDITION
           + "GROUP BY a.status")
    List<Object[]> countViewableByStatusAt(
            @Param("companyId") Long companyId,
            @Param("isAdmin") boolean isAdmin,
            @Param("callerLegacyId") String callerLegacyId,
            @Param("callerStepType") ApprovalStep.ApproverType callerStepType,
            @Param("callerViewerType") ApprovalViewerType callerViewerType,
            @Param("callerRefId") Long callerRefId,
            @Param("callerPositionId") Long callerPositionId,
            @Param("now") LocalDateTime now
    );

    default List<Object[]> countViewableByStatus(Long companyId, boolean isAdmin, String callerLegacyId,
                                                 ApprovalStep.ApproverType callerStepType,
                                                 ApprovalViewerType callerViewerType, Long callerRefId,
                                                 Long callerPositionId) {
        return countViewableByStatusAt(companyId, isAdmin, callerLegacyId, callerStepType, callerViewerType,
                callerRefId, callerPositionId, LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
    }

    /**
     * 이미 이관된 원본 문서번호들 — 두 번 올려도 중복으로 쌓이지 않게.
     * 수천 건짜리 색인을 줄마다 exists로 물으면 그 수만큼 쿼리가 나가므로 한 번에 걷어온다.
     */
    @Query("SELECT a.externalDocNumber FROM ApprovalRequest a "
           + "WHERE a.company.id = :companyId AND a.externalDocNumber IN :docNumbers")
    List<String> findExistingExternalDocNumbers(
            @Param("companyId") Long companyId,
            @Param("docNumbers") Collection<String> docNumbers);

    /**
     * 문서형 임시저장의 원자적 번호 올리기 — 읽은 번호(rev)와 DB 번호가 같을 때만 +1 한다.
     * 두 요청이 같은 번호를 읽고 동시에 저장해도 하나만 성공하고 나머지는 0행(→ 409)이 된다.
     */
    @Modifying
    @Query("UPDATE ApprovalRequest a SET a.docRev = a.docRev + 1 WHERE a.id = :id AND a.docRev = :rev")
    int bumpDocRev(@Param("id") Long id, @Param("rev") int rev);

    /**
     * 미결재 알림 보내기 직전 한 번에 한 서버만 통과시키는 자리 잡기 — 읽은 횟수와 같을 때만 +1 한다.
     * 1이 돌아온 쪽만 알림을 보낸다(두 서버가 함께 돌아도 한 번만).
     */
    @Modifying
    @Query("UPDATE ApprovalStep s SET s.lastRemindedAt = :now, s.reminderCount = s.reminderCount + 1 "
            + "WHERE s.id = :stepId AND s.reminderCount = :count "
            + "AND s.status = :pending")
    int claimReminderIfPending(@Param("stepId") Long stepId, @Param("count") int count,
                               @Param("now") LocalDateTime now, @Param("pending") ApprovalStep.StepStatus pending);

    /** 아직 대기 중인 단계만 자리를 잡는다 — 그 사이 처리된 단계에는 독촉하지 않는다 */
    @org.springframework.transaction.annotation.Transactional
    default int claimReminder(Long stepId, int count, LocalDateTime now) {
        return claimReminderIfPending(stepId, count, now, ApprovalStep.StepStatus.PENDING);
    }

    /** 공람 받은 사람이 처음 열었을 때 읽은 때를 남긴다 (이미 읽었으면 그대로) */
    @Modifying
    @Query("UPDATE ApprovalRequestViewer v SET v.readAt = :now WHERE v.approvalRequest.id = :requestId "
            + "AND v.viewerType = :viewerType AND v.refId = :refId AND v.circulatedAt IS NOT NULL AND v.readAt IS NULL")
    int markCirculationRead(@Param("requestId") Long requestId,
                            @Param("viewerType") com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType viewerType,
                            @Param("refId") Long refId, @Param("now") LocalDateTime now);

    /** 결재 승인·반려 직전에 행을 잠가 병렬 묶음의 동시 처리를 한 줄로 세운다 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT DISTINCT a FROM ApprovalRequest a LEFT JOIN FETCH a.steps WHERE a.id = :id")   // 단계도 잠금 읽기로 최신을 읽는다
    java.util.Optional<ApprovalRequest> findByIdForUpdate(@Param("id") Long id);

    /** 재기안 사슬을 아래로 따라갈 때 — 이 문서를 원본으로 삼아 고쳐 올린 기안들 */
    List<ApprovalRequest> findByRevisedFromId(Long revisedFromId);

    Long countByCompanyIdAndStatus(Long companyId, ApprovalStatus status);

    // 특정 템플릿을 사용하는 결재 요청이 있는지 확인
    boolean existsByTemplateId(Long templateId);

    // 특정 템플릿을 사용하는 결재 요청 수
    Long countByTemplateId(Long templateId);

    // 특정 템플릿을 사용하는 결재 요청 일괄 삭제
    void deleteByTemplateId(Long templateId);
}
