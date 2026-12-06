package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Entity
@Table(name = "employee_attendance",
        uniqueConstraints = {@UniqueConstraint(columnNames = {"member_id", "date"}),
                @UniqueConstraint(name = "uk_emp_att_admin_date", columnNames = {"admin_user_id", "date"})})
@Getter
@NoArgsConstructor
@EntityListeners(AuditingEntityListener.class)
public class EmployeeAttendance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 직원이 찍은 행. 관리자 계정이 찍은 행이면 null이고 {@link #adminUserId}가 찬다 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id")
    private Member member;

    /** 관리자 계정(app_user)이 찍은 행 — member와 둘 중 하나만 */
    @Column(name = "admin_user_id")
    private Long adminUserId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "company_id", nullable = false)
    private Company company;

    @Column(nullable = false)
    private LocalDate date;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private AttendanceStatus status;

    private LocalTime checkInTime;

    private LocalTime checkOutTime;

    @Column(length = 500)
    private String note;

    /** QR | HOME(어르신 댁) | MANUAL — 어떻게 찍혔는가. 실험실 송영 출퇴근은 T_* */
    @Column(name = "check_in_method", length = 10)
    private String checkInMethod;

    @Column(name = "check_out_method", length = 10)
    private String checkOutMethod;

    /** QR로 찍은 순간 센터와의 거리(m) */
    @Column(name = "check_in_distance_m")
    private Integer checkInDistanceM;

    @Column(name = "check_out_distance_m")
    private Integer checkOutDistanceM;

    /** HOME으로 찍은 어르신 댁 */
    @Column(name = "check_in_elderly_id")
    private Long checkInElderlyId;

    @Column(name = "check_out_elderly_id")
    private Long checkOutElderlyId;

    @CreatedDate
    private LocalDateTime createdAt;

    @LastModifiedDate
    private LocalDateTime modifiedAt;

    public EmployeeAttendance(Member member, Company company, LocalDate date, AttendanceStatus status) {
        this.member = member;
        this.company = company;
        this.date = date;
        this.status = status;
    }

    /** 관리자 계정의 하루 */
    public static EmployeeAttendance ofAdmin(Long adminUserId, Company company, LocalDate date) {
        EmployeeAttendance a = new EmployeeAttendance();
        a.adminUserId = adminUserId;
        a.company = company;
        a.date = date;
        a.status = AttendanceStatus.PRESENT;
        return a;
    }

    public void updateStatus(AttendanceStatus status) {
        this.status = status;
    }

    public void updateCheckInTime(LocalTime checkInTime) {
        this.checkInTime = checkInTime;
    }

    public void updateCheckOutTime(LocalTime checkOutTime) {
        this.checkOutTime = checkOutTime;
    }

    public void updateNote(String note) {
        this.note = note;
    }

    public void recordCheckIn(LocalTime time, String method, Integer distanceM) {
        recordCheckIn(time, method, distanceM, null);
    }

    public void recordCheckIn(LocalTime time, String method, Integer distanceM, Long elderlyId) {
        this.checkInTime = time;
        this.checkInMethod = method;
        this.checkInDistanceM = distanceM;
        this.checkInElderlyId = elderlyId;
        if (this.status == null || this.status == AttendanceStatus.ABSENT) {
            this.status = AttendanceStatus.PRESENT;
        }
    }

    public void recordCheckOut(LocalTime time, String method, Integer distanceM) {
        recordCheckOut(time, method, distanceM, null);
    }

    public void recordCheckOut(LocalTime time, String method, Integer distanceM, Long elderlyId) {
        this.checkOutTime = time;
        this.checkOutMethod = method;
        this.checkOutDistanceM = distanceM;
        this.checkOutElderlyId = elderlyId;
    }
}
