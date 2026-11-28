package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 팀을 부른 채팅 글에 붙는 업무. 글 하나에 하나. 상태는 OPEN → ASSIGNED → DONE,
 * 되돌리면 담당자가 있으면 ASSIGNED, 없으면 OPEN.
 */
@Entity
@Table(name = "chat_message_task",
        uniqueConstraints = @UniqueConstraint(name = "uk_chat_message_task_message", columnNames = "message_id"))
@Getter
@NoArgsConstructor
public class ChatMessageTask {

    public static final String OPEN = "OPEN";
    public static final String ASSIGNED = "ASSIGNED";
    public static final String DONE = "DONE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "message_id", nullable = false)
    private Long messageId;

    @Column(name = "room_id", nullable = false)
    private Long roomId;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    /** 쉼표로 이은 팀 이름 */
    @Column(nullable = false, length = 200)
    private String teams;

    @Column(nullable = false, length = 10)
    private String status = OPEN;

    @Column(name = "assignee_id", length = 40)
    private String assigneeId;

    @Column(name = "assignee_name", length = 50)
    private String assigneeName;

    @Column(name = "assigned_by_name", length = 50)
    private String assignedByName;

    @Column(name = "assigned_at")
    private LocalDateTime assignedAt;

    @Column(name = "completed_by_id", length = 40)
    private String completedById;

    @Column(name = "completed_by_name", length = 50)
    private String completedByName;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "work_task_id")
    private Long workTaskId;

    public ChatMessageTask(Long messageId, Long roomId, Long companyId, List<String> teams) {
        this.messageId = messageId;
        this.roomId = roomId;
        this.companyId = companyId;
        this.teams = String.join(",", teams);
    }

    public List<String> teamList() {
        return Arrays.stream(teams.split(",")).filter(s -> !s.isBlank()).toList();
    }

    public void linkWorkTask(Long workTaskId) {
        this.workTaskId = workTaskId;
    }

    public boolean isDone() {
        return DONE.equals(status);
    }

    public void assignTo(String id, String name, String byName, LocalDateTime now) {
        this.assigneeId = id;
        this.assigneeName = name;
        this.assignedByName = byName;
        this.assignedAt = now;
        this.status = ASSIGNED;
    }

    public void complete(String byId, String byName, LocalDateTime now) {
        this.status = DONE;
        this.completedById = byId;
        this.completedByName = byName;
        this.completedAt = now;
    }

    public void reopen() {
        this.status = assigneeId != null ? ASSIGNED : OPEN;
        this.completedById = null;
        this.completedByName = null;
        this.completedAt = null;
    }
}
