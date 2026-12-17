package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 그날 한 사람의 출퇴근. 하루에 여러 번 출퇴근하면(오전·오후 운전원 등) 구간은 {@link EmployeeAttendancePeriod}에
 * 순서대로 쌓이고, 이 행의 checkIn*·checkOut* 칸은 요약이다 — 출근은 첫 구간의 출근, 퇴근은 마지막 구간의 퇴근
 * (마지막 구간이 아직 근무 중이면 비어 있다). 구간 표가 생기기 전 행(구간 없음)은 이 칸 자체가 한 구간이다.
 */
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

    /** 하루 안의 근무 구간(출근~퇴근) — seq 순서. 직접 고치지 말고 아래 메서드를 쓴다 */
    @OneToMany(mappedBy = "attendance", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("seq ASC")
    @BatchSize(size = 100)
    @Getter(AccessLevel.NONE)
    private List<EmployeeAttendancePeriod> periods = new ArrayList<>();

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

    /** 출근 시각만 바꾼다(첫 구간) — 방식은 그대로 */
    public void updateCheckInTime(LocalTime checkInTime) {
        materialize();
        firstOrNew().moveCheckIn(checkInTime);
        sync();
    }

    /** 퇴근 시각만 바꾼다(마지막 구간) — 방식은 그대로 */
    public void updateCheckOutTime(LocalTime checkOutTime) {
        materialize();
        lastOrNew().moveCheckOut(checkOutTime);
        sync();
    }

    public void updateNote(String note) {
        this.note = note;
    }

    /** 첫 구간의 출근을 쓴다(구간이 없으면 만든다) — 관리자 수정·송영처럼 하루 한 번만 다루는 곳 */
    public void recordCheckIn(LocalTime time, String method, Integer distanceM) {
        recordCheckIn(time, method, distanceM, null);
    }

    public void recordCheckIn(LocalTime time, String method, Integer distanceM, Long elderlyId) {
        materialize();
        firstOrNew().checkIn(time, method, distanceM, elderlyId);
        markPresent();
        sync();
    }

    /** 마지막 구간의 퇴근을 쓴다(나중 값이 이긴다, 구간이 없으면 만든다) */
    public void recordCheckOut(LocalTime time, String method, Integer distanceM) {
        recordCheckOut(time, method, distanceM, null);
    }

    public void recordCheckOut(LocalTime time, String method, Integer distanceM, Long elderlyId) {
        materialize();
        lastOrNew().checkOut(time, method, distanceM, elderlyId);
        sync();
    }

    /** 새 근무 구간을 연다 — 퇴근한 뒤 다시 출근할 때(오후 근무) */
    public void startPeriod(LocalTime time, String method, Integer distanceM, Long elderlyId) {
        materialize();
        EmployeeAttendancePeriod p = new EmployeeAttendancePeriod(this, periods.size());
        p.checkIn(time, method, distanceM, elderlyId);
        periods.add(p);
        markPresent();
        sync();
    }

    /** 마지막 구간의 퇴근을 거둔다 — 출근하자마자 잘못 누른 퇴근을 되돌려 처음 출근을 이어 간다 */
    public void cancelLastCheckOut() {
        materialize();
        if (periods.isEmpty() || periods.get(periods.size() - 1).getCheckInTime() == null) {
            return;
        }
        periods.get(periods.size() - 1).checkOut(null, null, null, null);
        sync();
    }

    /** 관리자가 구간을 통째로 고친다. 시각이 그대로인 칸은 방식·거리·어르신 댁을 그대로 두고, 바뀐 칸만 MANUAL */
    public void replacePeriods(List<Times> input) {
        materialize();
        List<Times> wanted = input == null ? List.of() : input.stream()
                .filter(t -> t != null && (t.in() != null || t.out() != null)).toList();
        for (int i = 0; i < wanted.size(); i++) {
            Times t = wanted.get(i);
            EmployeeAttendancePeriod p;
            if (i < periods.size()) {
                p = periods.get(i);
            } else {
                p = new EmployeeAttendancePeriod(this, i);
                periods.add(p);
            }
            if (!java.util.Objects.equals(t.in(), p.getCheckInTime())) {
                p.checkIn(t.in(), t.in() == null ? null : "MANUAL", null, null);
            }
            if (!java.util.Objects.equals(t.out(), p.getCheckOutTime())) {
                p.checkOut(t.out(), t.out() == null ? null : "MANUAL", null, null);
            }
        }
        while (periods.size() > wanted.size()) {
            periods.remove(periods.size() - 1);
        }
        if (!wanted.isEmpty()) {
            markPresent();
        }
        sync();
    }

    /** 관리자가 넣는 구간 하나의 시각 */
    public record Times(LocalTime in, LocalTime out) {
    }

    /** 읽기용 구간 — 구간 표가 생기기 전 행은 요약 칸을 구간 하나로 본다 */
    public record Span(LocalTime in, LocalTime out, String inMethod, String outMethod, Integer inDistanceM,
                       Integer outDistanceM, Long inElderlyId, Long outElderlyId) {
        public boolean open() {
            return in != null && out == null;
        }

        public Integer minutes() {
            return EmployeeAttendancePeriod.minutesBetween(in, out);
        }
    }

    public List<Span> spans() {
        if (!periods.isEmpty()) {
            return periods.stream().map(p -> new Span(p.getCheckInTime(), p.getCheckOutTime(), p.getCheckInMethod(),
                    p.getCheckOutMethod(), p.getCheckInDistanceM(), p.getCheckOutDistanceM(), p.getCheckInElderlyId(),
                    p.getCheckOutElderlyId())).toList();
        }
        if (checkInTime == null && checkOutTime == null) {
            return List.of();
        }
        return List.of(new Span(checkInTime, checkOutTime, checkInMethod, checkOutMethod, checkInDistanceM,
                checkOutDistanceM, checkInElderlyId, checkOutElderlyId));
    }

    /** 지금(마지막) 구간 — 없으면 null */
    public Span currentSpan() {
        List<Span> all = spans();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    /** 마지막 구간이 출근만 있고 퇴근이 없다 */
    public boolean isWorking() {
        Span cur = currentSpan();
        return cur != null && cur.open();
    }

    /** 출근·퇴근이 다 찍힌 구간들의 분을 더한다. 셀 수 있는 구간이 없으면 null */
    public Integer workedMinutes() {
        Integer sum = null;
        for (Span s : spans()) {
            Integer m = s.minutes();
            if (m != null) {
                sum = (sum == null ? 0 : sum) + m;
            }
        }
        return sum;
    }

    // ───────────── 내부 ─────────────

    private void markPresent() {
        if (this.status == null || this.status == AttendanceStatus.ABSENT) {
            this.status = AttendanceStatus.PRESENT;
        }
    }

    /** 구간 표가 생기기 전 행이면 요약 칸을 첫 구간으로 옮겨 둔다 */
    private void materialize() {
        if (!periods.isEmpty() || (checkInTime == null && checkOutTime == null)) {
            return;
        }
        EmployeeAttendancePeriod p = new EmployeeAttendancePeriod(this, 0);
        p.checkIn(checkInTime, checkInMethod, checkInDistanceM, checkInElderlyId);
        p.checkOut(checkOutTime, checkOutMethod, checkOutDistanceM, checkOutElderlyId);
        periods.add(p);
    }

    private EmployeeAttendancePeriod firstOrNew() {
        if (periods.isEmpty()) {
            periods.add(new EmployeeAttendancePeriod(this, 0));
        }
        return periods.get(0);
    }

    private EmployeeAttendancePeriod lastOrNew() {
        if (periods.isEmpty()) {
            periods.add(new EmployeeAttendancePeriod(this, 0));
        }
        return periods.get(periods.size() - 1);
    }

    /** 빈 구간을 지우고 번호를 다시 매긴 뒤, 요약 칸을 첫 출근·마지막 퇴근으로 맞춘다 */
    private void sync() {
        periods.removeIf(p -> p.getCheckInTime() == null && p.getCheckOutTime() == null);
        for (int i = 0; i < periods.size(); i++) {
            if (periods.get(i).getSeq() != i) {
                periods.get(i).renumber(i);
            }
        }
        if (periods.isEmpty()) {
            this.checkInTime = null;
            this.checkInMethod = null;
            this.checkInDistanceM = null;
            this.checkInElderlyId = null;
            this.checkOutTime = null;
            this.checkOutMethod = null;
            this.checkOutDistanceM = null;
            this.checkOutElderlyId = null;
            return;
        }
        EmployeeAttendancePeriod first = periods.get(0);
        EmployeeAttendancePeriod last = periods.get(periods.size() - 1);
        this.checkInTime = first.getCheckInTime();
        this.checkInMethod = first.getCheckInMethod();
        this.checkInDistanceM = first.getCheckInDistanceM();
        this.checkInElderlyId = first.getCheckInElderlyId();
        this.checkOutTime = last.getCheckOutTime();
        this.checkOutMethod = last.getCheckOutMethod();
        this.checkOutDistanceM = last.getCheckOutDistanceM();
        this.checkOutElderlyId = last.getCheckOutElderlyId();
    }
}
