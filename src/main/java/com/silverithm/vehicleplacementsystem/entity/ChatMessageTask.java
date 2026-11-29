package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 채팅 글에 붙는 업무(보낸 사람이 골라 올린 것). 글 하나에 하나. 팀은 없을 수도 있다. 상태는 OPEN → ASSIGNED → DONE,
 * 되돌리면 담당자가 있으면 ASSIGNED, 없으면 OPEN. 업무가 아니면(OPEN에서만) DISMISSED.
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
    /** 팀을 불렀지만 업무가 아닌 글("수고 많으셨어요") — 단추가 없고, 글을 고쳐도 다시 살아나지 않는다 */
    public static final String DISMISSED = "DISMISSED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 동시에 누른 버튼을 가린다 — 늦은 쪽은 409 */
    @Version
    private Long version;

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

    /** 채팅이 마지막으로 써 넣은 업무진행도 내용 — 사람이 고친 내용을 덮어쓰지 않으려는 표지 */
    @Column(name = "work_content_auto", length = 260)
    private String workContentAuto;

    /** 완료하기 직전 수행도 — 채팅에서 되돌리면 이 값으로 */
    @Column(name = "progress_before_done")
    private Integer progressBeforeDone;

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

    public void rememberAutoContent(String content) {
        this.workContentAuto = content;
    }

    public void rememberProgressBeforeDone(Integer progress) {
        this.progressBeforeDone = progress != null && progress < 100 ? progress : null;
    }

    public boolean isDismissed() {
        return DISMISSED.equals(status);
    }

    public boolean isOpen() {
        return OPEN.equals(status);
    }

    /** 글을 고쳐 부른 팀이 바뀌었을 때 */
    public void changeTeams(List<String> teams) {
        this.teams = String.join(",", teams);
    }

    /** 업무가 아니다 — 짝 업무는 지워지므로 연결도 끊는다 */
    public void dismiss() {
        this.status = DISMISSED;
        this.workTaskId = null;
    }

    /** '업무 아님'으로 뺀 글을 다시 업무로 — 담당자·완료 기록을 비우고 OPEN으로 */
    public void revive(List<String> teams) {
        this.teams = String.join(",", teams);
        this.status = OPEN;
        this.progressBeforeDone = null;
        this.assigneeId = null;
        this.assigneeName = null;
        this.assignedByName = null;
        this.assignedAt = null;
        this.completedById = null;
        this.completedByName = null;
        this.completedAt = null;
    }

    /** 업무진행도에서 담당자가 바뀐 것을 따라간다 — 끝난 업무는 상태를 건드리지 않는다 */
    public void syncAssignee(String id, String name, String byName, LocalDateTime now) {
        this.assigneeId = id;
        this.assigneeName = name;
        this.assignedByName = byName;
        this.assignedAt = now;
        if (!isDone() && !isDismissed()) {
            this.status = ASSIGNED;
        }
    }

    public void clearAssignee() {
        this.assigneeId = null;
        this.assigneeName = null;
        this.assignedByName = null;
        this.assignedAt = null;
        if (ASSIGNED.equals(status)) {
            this.status = OPEN;
        }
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
        this.progressBeforeDone = null;
        this.completedById = null;
        this.completedByName = null;
        this.completedAt = null;
    }
}
