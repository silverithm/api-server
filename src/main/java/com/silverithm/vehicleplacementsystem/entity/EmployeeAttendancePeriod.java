package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Duration;
import java.time.LocalTime;

/**
 * 하루 안의 근무 구간 하나(출근~퇴근). 오전·오후로 나눠 일하는 운전원처럼 하루에 출퇴근을 두 번 이상 찍으면
 * 한 {@link EmployeeAttendance}(그날 한 사람의 행) 아래 구간이 여러 개 생긴다(2026-12-11).
 * 구간은 seq(0부터) 순서다. 마지막 구간에 퇴근이 없으면 지금 근무 중이다.
 */
@Entity
@Table(name = "employee_attendance_period",
        indexes = @Index(name = "idx_emp_att_period_attendance", columnList = "attendance_id, seq"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmployeeAttendancePeriod {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "attendance_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private EmployeeAttendance attendance;

    @Column(nullable = false)
    private int seq;

    private LocalTime checkInTime;

    private LocalTime checkOutTime;

    @Column(name = "check_in_method", length = 10)
    private String checkInMethod;

    @Column(name = "check_out_method", length = 10)
    private String checkOutMethod;

    @Column(name = "check_in_distance_m")
    private Integer checkInDistanceM;

    @Column(name = "check_out_distance_m")
    private Integer checkOutDistanceM;

    @Column(name = "check_in_elderly_id")
    private Long checkInElderlyId;

    @Column(name = "check_out_elderly_id")
    private Long checkOutElderlyId;

    EmployeeAttendancePeriod(EmployeeAttendance attendance, int seq) {
        this.attendance = attendance;
        this.seq = seq;
    }

    void renumber(int seq) {
        this.seq = seq;
    }

    void checkIn(LocalTime time, String method, Integer distanceM, Long elderlyId) {
        this.checkInTime = time;
        this.checkInMethod = method;
        this.checkInDistanceM = distanceM;
        this.checkInElderlyId = elderlyId;
    }

    void checkOut(LocalTime time, String method, Integer distanceM, Long elderlyId) {
        this.checkOutTime = time;
        this.checkOutMethod = method;
        this.checkOutDistanceM = distanceM;
        this.checkOutElderlyId = elderlyId;
    }

    void moveCheckIn(LocalTime time) {
        this.checkInTime = time;
    }

    void moveCheckOut(LocalTime time) {
        this.checkOutTime = time;
    }

    /** 출근했고 아직 퇴근하지 않았다 */
    public boolean isOpen() {
        return checkInTime != null && checkOutTime == null;
    }

    /** 출근·퇴근이 다 있으면 일한 분. 퇴근이 출근보다 이르면 자정을 넘긴 야간으로 본다. 하나라도 없으면 null */
    public Integer minutes() {
        return minutesBetween(checkInTime, checkOutTime);
    }

    public static Integer minutesBetween(LocalTime in, LocalTime out) {
        if (in == null || out == null) {
            return null;
        }
        long m = Duration.between(in, out).toMinutes();
        return (int) (m < 0 ? m + 24 * 60 : m);
    }
}
