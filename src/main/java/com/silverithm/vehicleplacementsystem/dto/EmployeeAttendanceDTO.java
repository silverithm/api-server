package com.silverithm.vehicleplacementsystem.dto;

import com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance;

import java.time.LocalTime;

public record EmployeeAttendanceDTO(
        Long id,
        Long memberId,
        String memberName,
        String status,
        LocalTime checkInTime,
        LocalTime checkOutTime,
        String note
) {
    public static EmployeeAttendanceDTO from(EmployeeAttendance attendance) {
        return new EmployeeAttendanceDTO(
                attendance.getId(),
                // 관리자 계정이 찍은 행(2026-12-06~)은 직원이 없다 — 옛 목록 API는 직원만 다루므로 비워 둔다
                attendance.getMember() == null ? null : attendance.getMember().getId(),
                attendance.getMember() == null ? null : attendance.getMember().getName(),
                attendance.getStatus().name(),
                attendance.getCheckInTime(),
                attendance.getCheckOutTime(),
                attendance.getNote()
        );
    }
}
