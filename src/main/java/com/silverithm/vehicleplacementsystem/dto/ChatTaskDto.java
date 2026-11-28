package com.silverithm.vehicleplacementsystem.dto;

import com.silverithm.vehicleplacementsystem.entity.ChatMessageTask;
import java.time.LocalDateTime;
import java.util.List;

/** 팀을 부른 채팅 글에 붙는 업무 — ChatMessageDTO.task */
public record ChatTaskDto(Long id, List<String> teams, String status, String assigneeId, String assigneeName,
                          String assignedByName, LocalDateTime assignedAt, String completedById,
                          String completedByName, LocalDateTime completedAt) {

    public static ChatTaskDto from(ChatMessageTask t) {
        return new ChatTaskDto(t.getId(), t.teamList(), t.getStatus(), t.getAssigneeId(), t.getAssigneeName(),
                t.getAssignedByName(), t.getAssignedAt(), t.getCompletedById(), t.getCompletedByName(),
                t.getCompletedAt());
    }
}
