package com.silverithm.vehicleplacementsystem.dto;

import com.silverithm.vehicleplacementsystem.entity.ChatMessageTask;
import com.silverithm.vehicleplacementsystem.entity.WorkTask;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 채팅 글에 붙는 업무 — ChatMessageDTO.task. 담당자·수행도·기한·중요도는 짝 업무(업무진행도)에서 읽어 온다.
 *
 * @param assignees 업무진행도의 담당자 전부(여럿일 수 있다). assigneeId·assigneeName은 그중 채팅이 대표로 기억하는 한 명
 * @param progress 0~100. 짝 업무가 없으면(뺀 업무) 완료 여부로 0 또는 100
 * @param dueDate "yyyy-MM-dd" 또는 null
 * @param importance HIGH | NORMAL | LOW, 짝 업무가 없으면 null
 * @param workTaskId 짝 업무 id — 눌러서 업무진행도로 간다. 없으면 null
 */
public record ChatTaskDto(Long id, List<String> teams, String status, String assigneeId, String assigneeName,
                          String assignedByName, LocalDateTime assignedAt, String completedById,
                          String completedByName, LocalDateTime completedAt,
                          List<WorkTaskDto.Person> assignees, int progress, String dueDate, String importance,
                          Long workTaskId) {

    public static ChatTaskDto from(ChatMessageTask t, WorkTask work) {
        List<WorkTaskDto.Person> assignees;
        int progress;
        if (work != null) {
            assignees = work.getAssignees().stream()
                    .map(a -> new WorkTaskDto.Person(a.getPersonId(), a.getPersonName())).toList();
            progress = work.getProgress() == null ? 0 : work.getProgress();
        } else {
            assignees = t.getAssigneeId() == null ? List.of()
                    : List.of(new WorkTaskDto.Person(t.getAssigneeId(), t.getAssigneeName()));
            progress = t.isDone() ? WorkTask.DONE : 0;
        }
        return new ChatTaskDto(t.getId(), t.teamList(), t.getStatus(), t.getAssigneeId(), t.getAssigneeName(),
                t.getAssignedByName(), t.getAssignedAt(), t.getCompletedById(), t.getCompletedByName(),
                t.getCompletedAt(), assignees, progress,
                work == null || work.getDueDate() == null ? null : work.getDueDate().toString(),
                work == null ? null : work.getImportance(), work == null ? null : work.getId());
    }
}
