package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.*;
import com.silverithm.vehicleplacementsystem.entity.AttendanceScanLog;
import com.silverithm.vehicleplacementsystem.entity.AttendanceSite;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance;
import com.silverithm.vehicleplacementsystem.entity.AttendanceStatus;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.VacationRequest;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.AttendanceScanLogRepository;
import com.silverithm.vehicleplacementsystem.repository.AttendanceSiteRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import com.silverithm.vehicleplacementsystem.repository.EmployeeAttendanceRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.VacationRequestRepository;
import com.silverithm.vehicleplacementsystem.util.GeoDistance;
import com.silverithm.vehicleplacementsystem.util.QrSvg;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * QR 출퇴근 — 센터 위치·QR 토큰 관리, 직원이 찍은 QR 판정, 관리자 현황.
 * 기관은 늘 토큰에서 정한다(요청 값을 믿지 않는다). 시각은 Asia/Seoul.
 */
@Service
public class AttendanceQrService {

    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    public static final String QR_BASE = "https://carev.kr/attend?t=";
    public static final Set<Integer> RADIUS_CHOICES = Set.of(50, 100, 200, 300, 500);
    public static final double MAX_ACCURACY_M = 150;
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AttendanceSiteRepository siteRepository;
    private final AttendanceScanLogRepository scanLogRepository;
    private final EmployeeAttendanceRepository attendanceRepository;
    private final MemberRepository memberRepository;
    private final CompanyRepository companyRepository;
    private final VacationRequestRepository vacationRequestRepository;
    private final WorkTaskAccess access;
    private final TeamDirectory teamDirectory;
    private Clock clock = Clock.system(SEOUL);

    public AttendanceQrService(AttendanceSiteRepository siteRepository,
                               AttendanceScanLogRepository scanLogRepository,
                               EmployeeAttendanceRepository attendanceRepository,
                               MemberRepository memberRepository,
                               CompanyRepository companyRepository,
                               VacationRequestRepository vacationRequestRepository,
                               WorkTaskAccess access,
                               TeamDirectory teamDirectory) {
        this.siteRepository = siteRepository;
        this.scanLogRepository = scanLogRepository;
        this.attendanceRepository = attendanceRepository;
        this.memberRepository = memberRepository;
        this.companyRepository = companyRepository;
        this.vacationRequestRepository = vacationRequestRepository;
        this.access = access;
        this.teamDirectory = teamDirectory;
    }

    /** 테스트에서 시각을 고정한다 */
    void useClock(Clock clock) {
        this.clock = clock;
    }

    // ───────────── 센터 위치 · QR ─────────────

    @Transactional
    public SiteView getSite() {
        WorkTaskAccess.Caller caller = requireAdmin();
        return view(siteOf(caller.company()));
    }

    @Transactional
    public SiteView updateSite(SiteInput input) {
        WorkTaskAccess.Caller caller = requireAdmin();
        if (input == null || input.latitude() == null || input.longitude() == null
                || input.latitude() < -90 || input.latitude() > 90
                || input.longitude() < -180 || input.longitude() > 180) {
            throw new CustomException("위도·경도를 올바르게 입력해 주세요", HttpStatus.BAD_REQUEST);
        }
        int radius = input.radiusM() == null ? AttendanceSite.DEFAULT_RADIUS_M : input.radiusM();
        if (!RADIUS_CHOICES.contains(radius)) {
            throw new CustomException("반경은 50·100·200·300·500m 중에서 골라 주세요", HttpStatus.BAD_REQUEST);
        }
        AttendanceSite site = siteOf(caller.company());
        site.relocate(input.latitude(), input.longitude(), radius, trimToNull(input.addressLabel(), 200),
                caller.name());
        return view(siteRepository.save(site));
    }

    @Transactional
    public SiteView reissueQr() {
        WorkTaskAccess.Caller caller = requireAdmin();
        AttendanceSite site = siteOf(caller.company());
        site.reissue(newToken(), caller.name());
        return view(siteRepository.save(site));
    }

    /** 처음 부르면 기관 좌표(company_latitude/longitude)로 장소를 만든다 */
    public AttendanceSite siteOf(Company company) {
        return siteRepository.findByCompanyId(company.getId()).orElseGet(() -> {
            Double lat = company.getCompanyAddress() == null ? null : company.getCompanyAddress().getLatitude();
            Double lng = company.getCompanyAddress() == null ? null : company.getCompanyAddress().getLongitude();
            // 좌표가 0,0이면 등록된 적 없는 값으로 본다
            if (lat != null && lng != null && lat == 0 && lng == 0) {
                lat = null;
                lng = null;
            }
            return siteRepository.save(new AttendanceSite(company, newToken(), lat, lng, company.getAddressName()));
        });
    }

    private SiteView view(AttendanceSite site) {
        String url = QR_BASE + site.getQrToken();
        return new SiteView(url, QrSvg.render(url), site.getLatitude(), site.getLongitude(), site.getRadiusM(),
                site.getAddressLabel(), site.getUpdatedAt(), site.isConfigured());
    }

    public static String newToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); // 32자
    }

    // ───────────── 직원이 QR을 찍는다 ─────────────

    @Transactional
    public QrCheckResponse qrCheck(QrCheckRequest request) {
        Member member = requireMember();
        Company company = member.getCompany();
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        String time = now.toLocalTime().format(HHMM);

        AttendanceSite mine = siteRepository.findByCompanyId(company.getId()).orElse(null);
        String token = tokenOf(request == null ? null : request.qrUrl());
        AttendanceSite scanned = token == null ? null : siteRepository.findByQrToken(token).orElse(null);
        // 다른 기관의 QR이면 토큰이 있어도 모르는 QR로 취급한다 — 남의 기관 위치를 알려주지 않는다
        if (scanned == null || !scanned.getCompany().getId().equals(company.getId())) {
            return reject(member, request, now, "BAD_QR", null, 0, null, time);
        }
        AttendanceSite site = mine == null ? scanned : mine;
        if (!site.isConfigured()) {
            return reject(member, request, now, "SITE_NOT_SET", null, site.getRadiusM(), site.getAddressLabel(), time);
        }
        Double lat = request.latitude();
        Double lng = request.longitude();
        Integer distance = (lat == null || lng == null) ? null
                : GeoDistance.meters(lat, lng, site.getLatitude(), site.getLongitude());
        if (distance == null || request.accuracyM() == null || request.accuracyM() > MAX_ACCURACY_M) {
            return reject(member, request, now, "LOW_ACCURACY", distance, site.getRadiusM(), site.getAddressLabel(), time);
        }
        if (distance > site.getRadiusM()) {
            return reject(member, request, now, "OUT_OF_RANGE", distance, site.getRadiusM(), site.getAddressLabel(), time);
        }

        boolean wantsCheckOut = "CHECK_OUT".equalsIgnoreCase(request.mode());
        EmployeeAttendance row = attendanceRepository.findByMemberIdAndDate(member.getId(), today).orElse(null);
        boolean alreadyIn = row != null && row.getCheckInTime() != null;

        String result;
        if (!alreadyIn && !wantsCheckOut) {
            result = "CHECK_IN";
            if (row == null) {
                row = new EmployeeAttendance(member, company, today, AttendanceStatus.PRESENT);
            }
            row.recordCheckIn(now.toLocalTime().withSecond(0).withNano(0), "QR", distance);
            attendanceRepository.save(row);
        } else if (alreadyIn && !wantsCheckOut) {
            result = "NEED_CONFIRM_CHECK_OUT"; // 아무것도 기록하지 않는다 — 클라이언트가 되물은 뒤 CHECK_OUT으로 다시 보낸다
        } else {
            result = "CHECK_OUT";
            if (row == null) {
                row = new EmployeeAttendance(member, company, today, AttendanceStatus.PRESENT);
            }
            row.recordCheckOut(now.toLocalTime().withSecond(0).withNano(0), "QR", distance);
            attendanceRepository.save(row);
        }
        log(company.getId(), member.getId(), now, request, distance, result);
        return new QrCheckResponse(result, time, distance, site.getRadiusM(), site.getAddressLabel(),
                hhmm(row == null ? null : row.getCheckInTime()), hhmm(row == null ? null : row.getCheckOutTime()));
    }

    private QrCheckResponse reject(Member member, QrCheckRequest request, LocalDateTime now, String result,
                                   Integer distance, int radiusM, String label, String time) {
        log(member.getCompany().getId(), member.getId(), now, request, distance, result);
        EmployeeAttendance row = attendanceRepository.findByMemberIdAndDate(member.getId(), now.toLocalDate()).orElse(null);
        return new QrCheckResponse(result, time, distance, radiusM, label,
                hhmm(row == null ? null : row.getCheckInTime()), hhmm(row == null ? null : row.getCheckOutTime()));
    }

    private void log(Long companyId, Long memberId, LocalDateTime now, QrCheckRequest request, Integer distance,
                     String result) {
        scanLogRepository.save(new AttendanceScanLog(companyId, memberId, now,
                request == null ? null : request.latitude(), request == null ? null : request.longitude(),
                request == null ? null : request.accuracyM(), distance, result));
    }

    /** QR 안의 URL에서 t 값을 꺼낸다. /attend 경로가 아니거나 t가 없으면 null */
    static String tokenOf(String qrUrl) {
        if (qrUrl == null || qrUrl.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(qrUrl.trim());
            if (uri.getPath() == null || !uri.getPath().equals("/attend") || uri.getRawQuery() == null) {
                return null;
            }
            for (String pair : uri.getRawQuery().split("&")) {
                if (pair.startsWith("t=") && pair.length() > 2) {
                    return pair.substring(2);
                }
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
        return null;
    }

    // ───────────── 내 기록 ─────────────

    @Transactional(readOnly = true)
    public MyRecords myRecords(String month) {
        Member member = requireMember();
        YearMonth ym = parseMonth(month);
        LocalDate today = LocalDate.now(clock);
        List<DayRecord> records = attendanceRepository
                .findByMemberIdAndDateBetweenOrderByDateAsc(member.getId(), ym.atDay(1), ym.atEndOfMonth()).stream()
                .map(a -> new DayRecord(a.getDate().toString(), hhmm(a.getCheckInTime()), hhmm(a.getCheckOutTime()),
                        a.getCheckInMethod(), a.getCheckOutMethod()))
                .toList();
        EmployeeAttendance t = attendanceRepository.findByMemberIdAndDate(member.getId(), today).orElse(null);
        return new MyRecords(new TodayRecord(today.toString(), t == null ? null : hhmm(t.getCheckInTime()),
                t == null ? null : hhmm(t.getCheckOutTime())), records);
    }

    // ───────────── 관리자 현황 ─────────────

    @Transactional
    public Daily daily(String dateText) {
        WorkTaskAccess.Caller caller = requireAdmin();
        LocalDate date = dateText == null || dateText.isBlank() ? LocalDate.now(clock) : parseDate(dateText);
        Company company = caller.company();
        AttendanceSite site = siteOf(company);

        List<Member> members = memberRepository.findByCompanyAndStatus(company, Member.MemberStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(m -> m.getName() == null ? "" : m.getName()))
                .toList();
        Map<Long, EmployeeAttendance> byMember = new LinkedHashMap<>();
        attendanceRepository.findByCompanyIdAndDate(company.getId(), date).forEach(a -> byMember.put(a.getMember().getId(), a));
        List<VacationRequest> vacations = vacationRequestRepository.findByCompanyAndDate(company, date).stream()
                .filter(v -> v.getStatus() == VacationRequest.VacationStatus.APPROVED).toList();

        Map<Long, List<String>> teamsOf = teamDirectory.teamsByMemberId(company.getId(),
                members.stream().map(Member::getId).toList());
        List<DailyRow> rows = new ArrayList<>();
        int in = 0, out = 0, notYet = 0, vac = 0;
        for (Member m : members) {
            EmployeeAttendance a = byMember.get(m.getId());
            String vacation = vacationLabel(m, vacations);
            boolean hasIn = a != null && a.getCheckInTime() != null;
            if (hasIn) in++;
            if (a != null && a.getCheckOutTime() != null) out++;
            if (vacation != null) vac++;
            if (!hasIn && vacation == null) notYet++;
            rows.add(new DailyRow(m.getId(), m.getName(), MemberTeams.positionName(m),
                    joinTeams(teamsOf.get(m.getId())), teamsOf.getOrDefault(m.getId(), List.of()),
                    a == null ? null : hhmm(a.getCheckInTime()), a == null ? null : a.getCheckInMethod(),
                    a == null ? null : a.getCheckInDistanceM(),
                    a == null ? null : hhmm(a.getCheckOutTime()), a == null ? null : a.getCheckOutMethod(),
                    a == null ? null : a.getCheckOutDistanceM(), vacation, a == null ? null : a.getNote()));
        }

        Map<Long, String> names = new LinkedHashMap<>();
        members.forEach(m -> names.put(m.getId(), m.getName()));
        List<Rejected> rejected = scanLogRepository
                .findByCompanyIdAndScannedAtGreaterThanEqualAndScannedAtLessThanOrderByScannedAtDesc(
                        company.getId(), date.atStartOfDay(), date.plusDays(1).atStartOfDay()).stream()
                .filter(l -> isFailure(l.getResult()))
                .map(l -> new Rejected(l.getMemberId() == null ? null : names.getOrDefault(l.getMemberId(),
                        memberRepository.findById(l.getMemberId()).map(Member::getName).orElse(null)),
                        l.getScannedAt().toLocalTime().format(HHMM), l.getResult(), l.getDistanceM()))
                .toList();

        return new Daily(date.toString(), site.getRadiusM(),
                new Counts(rows.size(), in, out, notYet, vac), rows, rejected);
    }

    private static boolean isFailure(String result) {
        return !Set.of("CHECK_IN", "CHECK_OUT", "NEED_CONFIRM_CHECK_OUT").contains(result);
    }

    private static String vacationLabel(Member m, List<VacationRequest> vacations) {
        for (VacationRequest v : vacations) {
            boolean mine = (v.getUserId() != null && v.getUserId().equals(String.valueOf(m.getId())))
                    || (v.getUserId() == null && m.getName() != null && m.getName().equals(v.getUserName()));
            if (mine) {
                var d = v.getDurationEnum();
                return d == VacationRequest.VacationDuration.FULL_DAY ? "연차"
                        : d == VacationRequest.VacationDuration.UNUSED ? "휴무" : "반차";
            }
        }
        return null;
    }

    @Transactional(readOnly = true)
    public Monthly monthly(String month) {
        WorkTaskAccess.Caller caller = requireAdmin();
        YearMonth ym = parseMonth(month);
        Company company = caller.company();
        List<Member> members = memberRepository.findByCompanyAndStatus(company, Member.MemberStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(m -> m.getName() == null ? "" : m.getName())).toList();
        Map<Long, Map<String, MonthDay>> days = new LinkedHashMap<>();
        for (EmployeeAttendance a : attendanceRepository.findByCompanyIdAndDateBetween(company.getId(),
                ym.atDay(1), ym.atEndOfMonth())) {
            days.computeIfAbsent(a.getMember().getId(), k -> new java.util.TreeMap<>())
                    .put(a.getDate().toString(), new MonthDay(hhmm(a.getCheckInTime()), hhmm(a.getCheckOutTime()),
                            a.getCheckInMethod(), a.getCheckOutMethod()));
        }
        List<MonthMember> result = members.stream().map(m -> {
            Map<String, MonthDay> mine = days.getOrDefault(m.getId(), Map.of());
            int worked = (int) mine.values().stream().filter(d -> d.in() != null || d.out() != null).count();
            return new MonthMember(m.getId(), m.getName(), MemberTeams.positionName(m), worked, mine);
        }).toList();
        return new Monthly(ym.toString(), result);
    }

    // ───────────── 관리자가 손으로 고친다 ─────────────

    @Transactional
    public RecordView saveRecord(RecordInput input) {
        WorkTaskAccess.Caller caller = requireAdmin();
        if (input == null || input.memberId() == null || input.date() == null) {
            throw new CustomException("직원과 날짜를 알려 주세요", HttpStatus.BAD_REQUEST);
        }
        Member member = memberRepository.findById(input.memberId())
                .filter(m -> m.getCompany() != null && m.getCompany().getId().equals(caller.companyId()))
                .orElseThrow(() -> new CustomException("직원을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        LocalDate date = parseDate(input.date());
        LocalTime in = parseTime(input.checkInTime());
        LocalTime out = parseTime(input.checkOutTime());
        EmployeeAttendance row = attendanceRepository.findByMemberIdAndDate(member.getId(), date)
                .orElseGet(() -> new EmployeeAttendance(member, member.getCompany(), date, AttendanceStatus.PRESENT));
        row.recordCheckIn(in, in == null ? null : "MANUAL", null);
        row.recordCheckOut(out, out == null ? null : "MANUAL", null);
        if (input.note() != null) {
            row.updateNote(trimToNull(input.note(), 500));
        }
        EmployeeAttendance saved = attendanceRepository.save(row);
        return new RecordView(member.getId(), date.toString(), hhmm(saved.getCheckInTime()),
                hhmm(saved.getCheckOutTime()), saved.getCheckInMethod(), saved.getCheckOutMethod(), saved.getNote());
    }

    // ───────────── 도우미 ─────────────

    /** 여러 팀이면 "요양팀·지원팀", 팀이 없으면 null */
    static String joinTeams(List<String> names) {
        return names == null || names.isEmpty() ? null : String.join("·", names);
    }

    private WorkTaskAccess.Caller requireAdmin() {
        WorkTaskAccess.Caller caller = access.requireCaller();
        if (!caller.admin()) {
            throw new CustomException("관리자만 할 수 있어요", HttpStatus.FORBIDDEN);
        }
        return caller;
    }

    private Member requireMember() {
        WorkTaskAccess.Caller caller = access.requireCaller();
        String id = caller.personId();
        if (id == null || id.startsWith("admin_")) {
            throw new CustomException("직원 계정으로만 출퇴근을 기록할 수 있어요", HttpStatus.FORBIDDEN);
        }
        return memberRepository.findById(Long.valueOf(id))
                .filter(m -> m.getCompany() != null)
                .orElseThrow(() -> new CustomException("직원 정보를 찾을 수 없습니다", HttpStatus.FORBIDDEN));
    }

    private static String hhmm(LocalTime time) {
        return time == null ? null : time.format(HHMM);
    }

    private static LocalTime parseTime(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(text.trim(), HHMM);
        } catch (DateTimeParseException e) {
            throw new CustomException("시간은 HH:mm 형식으로 알려 주세요", HttpStatus.BAD_REQUEST);
        }
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw new CustomException("날짜는 YYYY-MM-DD 형식으로 알려 주세요", HttpStatus.BAD_REQUEST);
        }
    }

    private YearMonth parseMonth(String text) {
        if (text == null || text.isBlank()) {
            return YearMonth.now(clock);
        }
        try {
            return YearMonth.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw new CustomException("달은 YYYY-MM 형식으로 알려 주세요", HttpStatus.BAD_REQUEST);
        }
    }

    private static String trimToNull(String text, int max) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
