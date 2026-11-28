package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.Notification;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, Long> {
    
    List<Notification> findByRecipientUserIdOrderByCreatedAtDesc(String recipientUserId);
    
    List<Notification> findByRecipientUserNameOrderByCreatedAtDesc(String recipientUserName);
    
    List<Notification> findByTypeOrderByCreatedAtDesc(Notification.NotificationType type);
    
    List<Notification> findBySentFalse();
    
    @Query("SELECT n FROM Notification n WHERE n.relatedEntityId = :entityId AND n.relatedEntityType = :entityType")
    List<Notification> findByRelatedEntity(@Param("entityId") Long entityId, @Param("entityType") String entityType);
    
    @Query("SELECT n FROM Notification n WHERE n.createdAt BETWEEN :startDate AND :endDate ORDER BY n.createdAt DESC")
    List<Notification> findByCreatedAtBetween(@Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);
    
    Long countByRecipientUserIdAndSentTrue(String recipientUserId);

    Long countByRecipientUserIdAndIsReadFalse(String recipientUserId);

    List<Notification> findByRecipientUserIdAndIsReadFalseOrderByCreatedAtDesc(String recipientUserId);

    /**
     * 앱 알림함 한 쪽 — 새것부터, [beforeId]보다 앞(작은 id)만. 받는 사람 id는 여럿(관리자는 원시 id와 admin_ id 둘)일 수 있다.
     * 예전 /user/{id}는 그 사람 알림을 통째로(많게는 1만 건, 9할이 채팅) 보냈다 — 2026-11-28.
     */
    @Query("SELECT n FROM Notification n WHERE n.recipientUserId IN :recipients " +
            "AND (:beforeId IS NULL OR n.id < :beforeId) ORDER BY n.id DESC")
    List<Notification> findInboxPage(@Param("recipients") Collection<String> recipients,
                                     @Param("beforeId") Long beforeId,
                                     Pageable pageable);

    /** 위와 같되 종류(결재·채팅·휴무…)로 거른다 */
    @Query("SELECT n FROM Notification n WHERE n.recipientUserId IN :recipients AND n.type IN :types " +
            "AND (:beforeId IS NULL OR n.id < :beforeId) ORDER BY n.id DESC")
    List<Notification> findInboxPageOfTypes(@Param("recipients") Collection<String> recipients,
                                            @Param("types") Collection<Notification.NotificationType> types,
                                            @Param("beforeId") Long beforeId,
                                            Pageable pageable);

    /** 알림 종 배지 — 한 쪽만 받으면 앱이 안 읽은 수를 셀 수 없으므로 서버가 센다 */
    @Query("SELECT COUNT(n) FROM Notification n WHERE n.recipientUserId IN :recipients AND n.isRead = false")
    long countUnreadIn(@Param("recipients") Collection<String> recipients);

    /**
     * 채팅방을 읽었을 때 그 방과 관련된 안읽은 알림들을 한 번에 읽음 처리한다
     * (알림 건마다 조회+저장하지 않고 대량 UPDATE 한 번으로 끝낸다).
     */
    // flushAutomatically가 없으면 이 벌크 UPDATE 전에 영속성 컨텍스트가 flush되지 않는데,
    // clearAutomatically가 컨텍스트를 비워 버려 아직 안 쓰인 변경(읽음 위치 등)이 통째로 사라진다.
    // 2026-09-17 '읽었는데 안읽음 숫자가 다시 생김' 사고의 원인이었다.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Notification n SET n.isRead = true, n.readAt = :readAt " +
            "WHERE n.recipientUserId = :recipientUserId " +
            "AND n.relatedEntityId = :relatedEntityId " +
            "AND n.relatedEntityType = :relatedEntityType " +
            "AND n.isRead = false")
    int markReadByRelatedEntity(@Param("recipientUserId") String recipientUserId,
                                 @Param("relatedEntityId") Long relatedEntityId,
                                 @Param("relatedEntityType") String relatedEntityType,
                                 @Param("readAt") LocalDateTime readAt);

    /**
     * 매일 오는 리마인더의 지난 날 것을 한꺼번에 읽음 처리한다 — 리마인더는 그날에만 의미가 있어서
     * 어제 것이 웹 카드로 남아 오늘 것과 쌓이면 안 된다(2026-10-22 원장 "새 알림은 알림 하나로").
     * 사람마다 읽음 상태를 따로 건드리지 않고 종류(relatedEntityType)+시각만으로 대량 UPDATE 한 번에 끝낸다.
     */
    // 위 markReadByRelatedEntity와 같은 이유로 flush 후 컨텍스트를 비운다
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Notification n SET n.isRead = true, n.readAt = :readAt " +
            "WHERE n.relatedEntityType = :relatedEntityType " +
            "AND n.createdAt < :before " +
            "AND n.isRead = false")
    int markReadByRelatedEntityTypeCreatedBefore(@Param("relatedEntityType") String relatedEntityType,
                                                 @Param("before") LocalDateTime before,
                                                 @Param("readAt") LocalDateTime readAt);
}
