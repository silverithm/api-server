package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.*;
import com.silverithm.vehicleplacementsystem.entity.AppUser;
import com.silverithm.vehicleplacementsystem.entity.AttendanceScanLog;
import com.silverithm.vehicleplacementsystem.entity.AttendanceSite;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.Elderly;
import com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance;
import com.silverithm.vehicleplacementsystem.entity.AttendanceStatus;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.VacationRequest;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.AttendanceScanLogRepository;
import com.silverithm.vehicleplacementsystem.repository.AttendanceSiteRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import com.silverithm.vehicleplacementsystem.repository.ElderRepository;
import com.silverithm.vehicleplacementsystem.repository.EmployeeAttendanceRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.UserRepository;
import com.silverithm.vehicleplacementsystem.repository.VacationRequestRepository;
import com.silverithm.vehicleplacementsystem.util.GeoDistance;
import com.silverithm.vehicleplacementsystem.util.QrSvg;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * QR 출퇴근 — 센터 위치·QR 토큰 관리, 직원·관리자가 찍은 QR 판정, 관리자 현황.
 * 기관은 늘 토큰에서 정한다(요청 값을 믿지 않는다). 시각은 Asia/Seoul.
 *
 * <p>찍는 사람은 직원(members) 또는 관리자 계정(app_user, 채팅 식별자 "admin_3")이다(2026-12-06 숲속 요청).
 * 관리자 줄은 employee_attendance.admin_user_id로 남는다. 어르신 댁 출퇴근은 {@link AttendanceHomeService}가
 * 이 서비스의 {@link #record}로 같은 행에 쓴다.
 */
@Service
public class AttendanceQrService {

    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    public static final String QR_BASE = "https://carev.kr/attend?t=";
    public static final Set<Integer> RADIUS_CHOICES = Set.of(50, 100, 200, 300, 500);
    public static final double MAX_ACCURACY_M = 150;
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 관리자가 손으로 넣을 수 있는 하루 구간 수 */
    static final int MAX_PERIODS = 10;
    /** 퇴근한 지 이만큼(분) 안에 다시 읽히면 새 출근으로 치지 않고 되묻는다 — 오후 출근은 몇 시간 뒤다 */
    static final int AFTER_OUT_GUARD_MIN = 30;
    /** 출근하자마자 잘못 누른 퇴근으로 보는 길이(분) — 이보다 짧은 구간은 다시 찍으면 퇴근을 거둔다 */
    static final int MISTAKEN_OUT_MIN = 10;
    /** 퇴근을 기록한 바로 그 화면이 같은 QR을 또 읽은 것으로 보는 시간(초) */
    static final int SAME_SCREEN_SEC = 20;

    private final AttendanceSiteRepository siteRepository;
    private final AttendanceScanLogRepository scanLogRepository;
    private final EmployeeAttendanceRepository attendanceRepository;
    private final MemberRepository memberRepository;
    private final CompanyRepository companyRepository;
    private final VacationRequestRepository vacationRequestRepository;
    private final WorkTaskAccess access;
    private final TeamDirectory teamDirectory;
    private final UserRepository userRepository;
    private final ElderRepository elderRepository;
    private Clock clock = Clock.system(SEOUL);

    /**
     * 출퇴근을 찍는 사람 — 직원이면 member, 관리자 계정이면 adminUserId가 찬다.
     * key는 채팅 식별자와 같은 꼴(직원 "12" / 관리자 "admin_3").
     */
    public record Person(Company company, Member member, Long adminUserId, String name, String key,
                         String position) {
        public boolean admin() {
            return adminUserId != null;
        }

        public Long memberId() {
            return member == null ? null : member.getId();
        }
    }

    /** 기록 한 번의 결과 — result는 CHECK_IN · NEED_CONFIRM_CHECK_OUT · CHECK_OUT */
    public record Recorded(String result, EmployeeAttendance row) {
    }

    public AttendanceQrService(AttendanceSiteRepository siteRepository,
                               AttendanceScanLogRepository scanLogRepository,
                               EmployeeAttendanceRepository attendanceRepository,
                               MemberRepository memberRepository,
                               CompanyRepository companyRepository,
                               VacationRequestRepository vacationRequestRepository,
                               WorkTaskAccess access,
                               TeamDirectory teamDirectory,
                               UserRepository userRepository,
                               ElderRepository elderRepository) {
        this.siteRepository = siteRepository;
        this.scanLogRepository = scanLogRepository;
        this.attendanceRepository = attendanceRepository;
        this.memberRepository = memberRepository;
        this.companyRepository = companyRepository;
        this.vacationRequestRepository = vacationRequestRepository;
        this.access = access;
        this.teamDirectory = teamDirectory;
        this.userRepository = userRepository;
        this.elderRepository = elderRepository;
    }

    /** 테스트에서 시각을 고정한다 */
    void useClock(Clock clock) {
        this.clock = clock;
    }

    LocalDateTime now() {
        return LocalDateTime.now(clock);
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
        Person member = requirePerson();
        Company company = member.company();
        LocalDateTime now = LocalDateTime.now(clock);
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

        Recorded recorded = record(member, now, request.mode(), "QR", distance, null);
        EmployeeAttendance row = recorded.row();
        log(member, now, request.latitude(), request.longitude(), request.accuracyM(), distance, recorded.result(),
                "QR", null);
        return new QrCheckResponse(recorded.result(), time, distance, site.getRadiusM(), site.getAddressLabel(),
                currentIn(row), currentOut(row));
    }

    /**
     * 위치 판정을 통과한 한 번을 오늘 기록에 쓴다(QR·어르신 댁 공통). 하루에 근무 구간이 여러 개일 수 있다.
     * <ul>
     *   <li>오늘 기록이 없으면 AUTO는 출근(CHECK_IN), CHECK_OUT은 출근 없이 퇴근.</li>
     *   <li>근무 중(마지막 구간에 퇴근 없음)이면 AUTO는 아무것도 쓰지 않고 NEED_CONFIRM_CHECK_OUT(되물은 뒤
     *       CHECK_OUT으로 다시 온다), CHECK_OUT은 그 구간의 퇴근.</li>
     *   <li>퇴근한 뒤 CHECK_OUT은 마지막 퇴근을 옮긴다(나중 값이 이긴다).</li>
     *   <li>퇴근한 뒤 AUTO는 새 구간을 열어 CHECK_IN(오전·오후로 나눠 일하는 운전원, 2026-12-11). 다만 퇴근한 지
     *       30분이 안 됐으면 새 출근으로 치지 않는다(2026-12-18) — 앱의 QR 화면이 닫히는 사이 카메라가 같은 QR을
     *       한 번 더 읽어, 퇴근한 바로 그 분에 출근이 또 생기던 문제. 쓰지 않고 NEED_CONFIRM_CHECK_OUT으로 되묻고,
     *       그렇다고 하면 CHECK_OUT으로 와서 퇴근 시각만 옮겨진다.</li>
     *   <li>출근하자마자(10분 안) 잘못 누른 퇴근은 다시 찍으면 퇴근을 거두고 처음 출근을 이어 간다(CHECK_IN).</li>
     *   <li>CHECK_IN은 '다시 출근하기'를 직접 고른 것 — 퇴근한 뒤면 기다리는 시간 없이 새 구간을 연다.</li>
     * </ul>
     */
    Recorded record(Person person, LocalDateTime now, String mode, String method, Integer distance, Long elderlyId) {
        boolean wantsCheckOut = "CHECK_OUT".equalsIgnoreCase(mode);
        boolean wantsCheckIn = "CHECK_IN".equalsIgnoreCase(mode);
        LocalDate today = now.toLocalDate();
        LocalTime minute = now.toLocalTime().withSecond(0).withNano(0);
        EmployeeAttendance row = rowOf(person, today);
        EmployeeAttendance.Span current = row == null ? null : row.currentSpan();
        if (current != null && current.open() && !wantsCheckOut) {
            return new Recorded("NEED_CONFIRM_CHECK_OUT", row);
        }
        if (current != null && !wantsCheckOut && !wantsCheckIn && leftWithin(current, minute, AFTER_OUT_GUARD_MIN)) {
            Integer worked = current.minutes();
            boolean mistaken = worked != null && worked < MISTAKEN_OUT_MIN && !justCheckedOut(person, now);
            if (!mistaken) {
                return new Recorded("NEED_CONFIRM_CHECK_OUT", row);
            }
            row.cancelLastCheckOut();
            return new Recorded("CHECK_IN", attendanceRepository.save(row));
        }
        if (row == null) {
            row = newRow(person, today);
        }
        if (!wantsCheckOut) {
            row.startPeriod(minute, method, distance, elderlyId);
            return new Recorded("CHECK_IN", attendanceRepository.save(row));
        }
        row.recordCheckOut(minute, method, distance, elderlyId);
        return new Recorded("CHECK_OUT", attendanceRepository.save(row));
    }

    /** 마지막 퇴근에서 지금까지 minutes분이 안 지났다(관리자가 뒤 시각으로 고쳐 둔 퇴근도 포함) */
    private static boolean leftWithin(EmployeeAttendance.Span span, LocalTime now, int minutes) {
        return span.out() != null && Duration.between(span.out(), now).toMinutes() < minutes;
    }

    /** 몇 초 전에 이 사람의 퇴근이 기록됐다 — 사람이 다시 누른 것이 아니라 같은 화면이 또 읽은 것 */
    private boolean justCheckedOut(Person person, LocalDateTime now) {
        return scanLogRepository.findByCompanyIdAndScannedAtGreaterThanEqualAndScannedAtLessThanOrderByScannedAtDesc(
                        person.company().getId(), now.minusSeconds(SAME_SCREEN_SEC), now.plusSeconds(1)).stream()
                .anyMatch(l -> "CHECK_OUT".equals(l.getResult())
                        && Objects.equals(l.getMemberId(), person.memberId())
                        && Objects.equals(l.getAdminUserId(), person.adminUserId()));
    }

    /** 지금(마지막) 구간의 출근 — 앱이 "출근은 오후 4:00였어요"처럼 보여 준다 */
    public static String currentIn(EmployeeAttendance row) {
        EmployeeAttendance.Span s = row == null ? null : row.currentSpan();
        return s == null ? null : hhmm(s.in());
    }

    public static String currentOut(EmployeeAttendance row) {
        EmployeeAttendance.Span s = row == null ? null : row.currentSpan();
        return s == null ? null : hhmm(s.out());
    }

    /** 구간들을 화면용으로 */
    static List<PeriodView> periodViews(EmployeeAttendance a, Map<Long, String> elders) {
        if (a == null) {
            return List.of();
        }
        return a.spans().stream().map(s -> new PeriodView(hhmm(s.in()), hhmm(s.out()), s.inMethod(), s.outMethod(),
                place(elders, s.inElderlyId()), place(elders, s.outElderlyId()), elders.get(s.inElderlyId()),
                elders.get(s.outElderlyId()), s.minutes())).toList();
    }

    /** 이 사람의 그날 기록(없으면 null) */
    EmployeeAttendance rowOf(Person person, LocalDate date) {
        return (person.admin()
                ? attendanceRepository.findByAdminUserIdAndDate(person.adminUserId(), date)
                : attendanceRepository.findByMemberIdAndDate(person.memberId(), date)).orElse(null);
    }

    private static EmployeeAttendance newRow(Person person, LocalDate date) {
        return person.admin()
                ? EmployeeAttendance.ofAdmin(person.adminUserId(), person.company(), date)
                : new EmployeeAttendance(person.member(), person.company(), date, AttendanceStatus.PRESENT);
    }

    private QrCheckResponse reject(Person member, QrCheckRequest request, LocalDateTime now, String result,
                                   Integer distance, int radiusM, String label, String time) {
        log(member, now, request == null ? null : request.latitude(), request == null ? null : request.longitude(),
                request == null ? null : request.accuracyM(), distance, result, "QR", null);
        EmployeeAttendance row = rowOf(member, now.toLocalDate());
        return new QrCheckResponse(result, time, distance, radiusM, label, currentIn(row), currentOut(row));
    }

    /** 찍어 본 시도를 한 줄 남긴다(성공·실패 모두) */
    void log(Person person, LocalDateTime now, Double latitude, Double longitude, Double accuracyM,
             Integer distance, String result, String method, Long elderlyId) {
        scanLogRepository.save(new AttendanceScanLog(person.company().getId(), person.memberId(), now,
                latitude, longitude, accuracyM, distance, result).by(person.adminUserId(), method, elderlyId));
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
        Person person = requirePerson();
        YearMonth ym = parseMonth(month);
        LocalDate today = LocalDate.now(clock);
        List<EmployeeAttendance> rows = person.admin()
                ? attendanceRepository.findByAdminUserIdAndDateBetweenOrderByDateAsc(person.adminUserId(),
                        ym.atDay(1), ym.atEndOfMonth())
                : attendanceRepository.findByMemberIdAndDateBetweenOrderByDateAsc(person.memberId(), ym.atDay(1),
                        ym.atEndOfMonth());
        EmployeeAttendance t = rowOf(person, today);
        List<EmployeeAttendance> all = new ArrayList<>(rows);
        if (t != null) {
            all.add(t);
        }
        Map<Long, String> names = elderNames(person.company().getId(), elderIdsOf(all));
        List<DayRecord> records = rows.stream()
                .map(a -> new DayRecord(a.getDate().toString(), hhmm(a.getCheckInTime()), hhmm(a.getCheckOutTime()),
                        a.getCheckInMethod(), a.getCheckOutMethod(), place(names, a.getCheckInElderlyId()),
                        place(names, a.getCheckOutElderlyId()), names.get(a.getCheckInElderlyId()),
                        names.get(a.getCheckOutElderlyId()), periodViews(a, names), a.workedMinutes()))
                .toList();
        TodayRecord todayRecord = new TodayRecord(today.toString(),
                t == null ? null : hhmm(t.getCheckInTime()), t == null ? null : hhmm(t.getCheckOutTime()),
                t == null ? null : t.getCheckInMethod(), t == null ? null : t.getCheckOutMethod(),
                t == null ? null : place(names, t.getCheckInElderlyId()),
                t == null ? null : place(names, t.getCheckOutElderlyId()),
                t == null ? null : names.get(t.getCheckInElderlyId()),
                t == null ? null : names.get(t.getCheckOutElderlyId()),
                periodViews(t, names), t == null ? null : t.workedMinutes());
        return new MyRecords(todayRecord, records, waysOf(person), person.admin());
    }

    /** 이 사람이 쓸 수 있는 방식 — 어르신 댁은 기관이 켰으면 모두(직원·관리자) */
    Ways waysOf(Person person) {
        AttendanceSite site = siteRepository.findByCompanyId(person.company().getId()).orElse(null);
        int radius = site == null ? AttendanceSite.DEFAULT_HOME_RADIUS_M : site.getHomeRadiusM();
        boolean home = site != null && site.isHomeCheckOn();
        return new Ways(true, home, radius, home && site.isHomeRegisterOn());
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
        List<Person> people = peopleOf(company, members);
        List<EmployeeAttendance> dayRows = attendanceRepository.findByCompanyIdAndDate(company.getId(), date);
        Map<String, EmployeeAttendance> byPerson = new LinkedHashMap<>();
        dayRows.forEach(a -> byPerson.put(keyOf(a), a));
        List<VacationRequest> vacations = vacationRequestRepository.findByCompanyAndDate(company, date).stream()
                .filter(v -> v.getStatus() == VacationRequest.VacationStatus.APPROVED).toList();

        Map<Long, List<String>> teamsOf = teamDirectory.teamsByMemberId(company.getId(),
                members.stream().map(Member::getId).toList());
        List<AttendanceScanLog> logs = scanLogRepository
                .findByCompanyIdAndScannedAtGreaterThanEqualAndScannedAtLessThanOrderByScannedAtDesc(
                        company.getId(), date.atStartOfDay(), date.plusDays(1).atStartOfDay()).stream()
                .filter(l -> isFailure(l.getResult()))
                .toList();
        Set<Long> elderIds = new HashSet<>(elderIdsOf(dayRows));
        logs.forEach(l -> {
            if (l.getElderlyId() != null) {
                elderIds.add(l.getElderlyId());
            }
        });
        Map<Long, String> elders = elderNames(company.getId(), elderIds);

        List<DailyRow> rows = new ArrayList<>();
        int in = 0, out = 0, notYet = 0, vac = 0;
        for (Person p : people) {
            EmployeeAttendance a = byPerson.get(p.key());
            String vacation = vacationLabel(p, vacations);
            boolean hasIn = a != null && a.getCheckInTime() != null;
            if (hasIn) in++;
            if (a != null && a.getCheckOutTime() != null) out++;
            if (vacation != null) vac++;
            if (!hasIn && vacation == null) notYet++;
            List<String> teams = p.admin() ? List.of() : teamsOf.getOrDefault(p.memberId(), List.of());
            rows.add(new DailyRow(p.memberId(), p.name(), p.position(), joinTeams(teams), teams,
                    a == null ? null : hhmm(a.getCheckInTime()), a == null ? null : a.getCheckInMethod(),
                    a == null ? null : a.getCheckInDistanceM(),
                    a == null ? null : hhmm(a.getCheckOutTime()), a == null ? null : a.getCheckOutMethod(),
                    a == null ? null : a.getCheckOutDistanceM(), vacation, a == null ? null : a.getNote(),
                    p.key(), p.admin(),
                    a == null ? null : place(elders, a.getCheckInElderlyId()),
                    a == null ? null : place(elders, a.getCheckOutElderlyId()),
                    a == null ? null : elders.get(a.getCheckInElderlyId()),
                    a == null ? null : elders.get(a.getCheckOutElderlyId()),
                    periodViews(a, elders), a == null ? null : a.workedMinutes()));
        }

        Map<String, String> names = new LinkedHashMap<>();
        people.forEach(p -> names.put(p.key(), p.name()));
        List<Rejected> rejected = logs.stream()
                .map(l -> new Rejected(nameOfLog(l, names), l.getScannedAt().toLocalTime().format(HHMM),
                        l.getResult(), l.getDistanceM(), l.getMethod() == null ? "QR" : l.getMethod(),
                        elders.get(l.getElderlyId()), place(elders, l.getElderlyId()), personIdOfLog(l)))
                .toList();

        return new Daily(date.toString(), site.getRadiusM(),
                new Counts(rows.size(), in, out, notYet, vac), rows, rejected);
    }

    /** 관리자 계정(지워지지 않은)이 먼저, 그다음 직원 — 둘 다 이름순 */
    List<Person> peopleOf(Company company, List<Member> members) {
        List<Person> out = new ArrayList<>();
        userRepository.findByCompanyAndDeletedAtIsNull(company).stream()
                .sorted(Comparator.comparing(u -> u.getUsername() == null ? "" : u.getUsername()))
                .forEach(u -> out.add(adminPerson(company, u)));
        members.forEach(m -> out.add(memberPerson(m)));
        return out;
    }

    private static Person adminPerson(Company company, AppUser u) {
        return new Person(company, null, u.getId(), u.getUsername(), ChatService.toAdminChatUserId(u.getId()),
                adminPosition(u));
    }

    private static Person memberPerson(Member m) {
        return new Person(m.getCompany(), m, null, m.getName(), String.valueOf(m.getId()),
                MemberTeams.positionName(m));
    }

    static String adminPosition(AppUser u) {
        if (u.getPosition() != null && !u.getPosition().isBlank()) {
            return u.getPosition().trim();
        }
        if (u.getPositionEntity() != null && u.getPositionEntity().getName() != null) {
            return u.getPositionEntity().getName();
        }
        return "관리자";
    }

    /** 기록 한 줄의 사람 열쇠 — 직원 "12" / 관리자 "admin_3" */
    static String keyOf(EmployeeAttendance a) {
        return a.getAdminUserId() != null ? ChatService.toAdminChatUserId(a.getAdminUserId())
                : String.valueOf(a.getMember().getId());
    }

    /** 기록을 찍은 사람의 personId — 직원 "12", 관리자 "admin_3" */
    static String personIdOfLog(AttendanceScanLog l) {
        if (l.getAdminUserId() != null) {
            return ChatService.toAdminChatUserId(l.getAdminUserId());
        }
        return l.getMemberId() == null ? null : String.valueOf(l.getMemberId());
    }

    private String nameOfLog(AttendanceScanLog l, Map<String, String> names) {
        if (l.getAdminUserId() != null) {
            String key = ChatService.toAdminChatUserId(l.getAdminUserId());
            return names.containsKey(key) ? names.get(key)
                    : userRepository.findById(l.getAdminUserId()).map(AppUser::getUsername).orElse(null);
        }
        if (l.getMemberId() == null) {
            return null;
        }
        String key = String.valueOf(l.getMemberId());
        return names.containsKey(key) ? names.get(key)
                : memberRepository.findById(l.getMemberId()).map(Member::getName).orElse(null);
    }

    /** 기록들이 가리키는 어르신 id(출근·퇴근) */
    static Set<Long> elderIdsOf(Collection<EmployeeAttendance> rows) {
        Set<Long> ids = new HashSet<>();
        for (EmployeeAttendance a : rows) {
            for (EmployeeAttendance.Span s : a.spans()) {
                if (s.inElderlyId() != null) ids.add(s.inElderlyId());
                if (s.outElderlyId() != null) ids.add(s.outElderlyId());
            }
        }
        return ids;
    }

    /** 기관 안 어르신의 이름(복호화된) — 다른 기관 어르신은 빠진다 */
    Map<Long, String> elderNames(Long companyId, Collection<Long> ids) {
        Map<Long, String> out = new LinkedHashMap<>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        for (Elderly e : elderRepository.findAllById(ids.stream().filter(Objects::nonNull).toList())) {
            boolean mine = (e.getCompany() != null && companyId.equals(e.getCompany().getId()))
                    || (e.getUser() != null && e.getUser().getCompany() != null
                    && companyId.equals(e.getUser().getCompany().getId()));
            if (mine) {
                out.put(e.getId(), e.getName());
            }
        }
        return out;
    }

    /** "김순자 어르신 댁" — 이름을 모르면 null */
    static String place(Map<Long, String> names, Long elderlyId) {
        String name = elderlyId == null ? null : names.get(elderlyId);
        return name == null || name.isBlank() ? null : name + " 어르신 댁";
    }

    /** AT_CENTER는 센터에서 '어르신 댁에서'를 잘못 누른 안내라 실패로 세지 않는다 */
    private static boolean isFailure(String result) {
        return !Set.of("CHECK_IN", "CHECK_OUT", "NEED_CONFIRM_CHECK_OUT", "AT_CENTER").contains(result);
    }

    private static String vacationLabel(Person p, List<VacationRequest> vacations) {
        for (VacationRequest v : vacations) {
            boolean mine = (v.getUserId() != null && v.getUserId().equals(p.key()))
                    || (v.getUserId() == null && p.name() != null && p.name().equals(v.getUserName()));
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
        List<EmployeeAttendance> monthRows = attendanceRepository.findByCompanyIdAndDateBetween(company.getId(),
                ym.atDay(1), ym.atEndOfMonth());
        Map<Long, String> elders = elderNames(company.getId(), elderIdsOf(monthRows));
        Map<String, Map<String, EmployeeAttendance>> rowsOf = new LinkedHashMap<>();
        for (EmployeeAttendance a : monthRows) {
            rowsOf.computeIfAbsent(keyOf(a), k -> new java.util.TreeMap<>()).put(a.getDate().toString(), a);
        }
        // 그달 승인된 휴무 — 날짜별로. 휴무만 있는 날도 표에 보이게 days에 넣는다
        Map<String, List<VacationRequest>> vacationsOn = new LinkedHashMap<>();
        vacationRequestRepository.findByCompanyAndDateBetween(company, ym.atDay(1), ym.atEndOfMonth()).stream()
                .filter(v -> v.getStatus() == VacationRequest.VacationStatus.APPROVED && v.getDate() != null)
                .forEach(v -> vacationsOn.computeIfAbsent(v.getDate().toString(), k -> new ArrayList<>()).add(v));
        Map<Long, List<String>> teamsOf = teamDirectory.teamsByMemberId(company.getId(),
                members.stream().map(Member::getId).toList());

        List<MonthMember> result = peopleOf(company, members).stream().map(p -> {
            Map<String, EmployeeAttendance> rows = rowsOf.getOrDefault(p.key(), Map.of());
            Map<String, MonthDay> mine = new java.util.TreeMap<>();
            java.util.Set<String> dates = new java.util.TreeSet<>(rows.keySet());
            vacationsOn.forEach((date, list) -> {
                if (vacationLabel(p, list) != null) {
                    dates.add(date);
                }
            });
            for (String date : dates) {
                EmployeeAttendance a = rows.get(date);
                String vacation = vacationLabel(p, vacationsOn.getOrDefault(date, List.of()));
                mine.put(date, a == null
                        ? new MonthDay(null, null, null, null, null, null, null, null, List.of(), null, vacation, null)
                        : new MonthDay(hhmm(a.getCheckInTime()), hhmm(a.getCheckOutTime()),
                                a.getCheckInMethod(), a.getCheckOutMethod(), place(elders, a.getCheckInElderlyId()),
                                place(elders, a.getCheckOutElderlyId()), elders.get(a.getCheckInElderlyId()),
                                elders.get(a.getCheckOutElderlyId()), periodViews(a, elders), a.workedMinutes(),
                                vacation, a.getNote()));
            }
            int worked = (int) mine.values().stream().filter(d -> d.in() != null || d.out() != null).count();
            int minutes = mine.values().stream().map(MonthDay::workedMinutes).filter(Objects::nonNull)
                    .mapToInt(Integer::intValue).sum();
            List<String> teams = p.admin() ? List.of() : teamsOf.getOrDefault(p.memberId(), List.of());
            return new MonthMember(p.memberId(), p.name(), p.position(), worked, mine, p.key(), p.admin(), minutes,
                    joinTeams(teams), teams);
        }).toList();
        return new Monthly(ym.toString(), result);
    }

    // ───────────── 관리자가 손으로 고친다 ─────────────

    @Transactional
    public RecordView saveRecord(RecordInput input) {
        WorkTaskAccess.Caller caller = requireAdmin();
        if (input == null || (input.memberId() == null && (input.personId() == null || input.personId().isBlank()))
                || input.date() == null) {
            throw new CustomException("직원과 날짜를 알려 주세요", HttpStatus.BAD_REQUEST);
        }
        Person person = personInCompany(caller.company(), input.memberId(), input.personId());
        LocalDate date = parseDate(input.date());
        LocalTime in = parseTime(input.checkInTime());
        LocalTime out = parseTime(input.checkOutTime());
        EmployeeAttendance found = rowOf(person, date);
        EmployeeAttendance row = found != null ? found : newRow(person, date);
        // 시간이 그대로면 방식·어르신 댁도 그대로 둔다 — 메모만 고쳐도 'QR'이 '직접 입력'으로 바뀌지 않게
        if (input.periods() != null) {
            List<EmployeeAttendance.Times> times = new ArrayList<>();
            for (PeriodInput p : input.periods()) {
                if (p == null) {
                    continue;
                }
                LocalTime pin = parseTime(p.checkInTime());
                LocalTime pout = parseTime(p.checkOutTime());
                if (pin != null || pout != null) {
                    times.add(new EmployeeAttendance.Times(pin, pout));
                }
            }
            if (times.size() > MAX_PERIODS) {
                throw new CustomException("하루 근무 구간은 " + MAX_PERIODS + "개까지 넣을 수 있어요", HttpStatus.BAD_REQUEST);
            }
            row.replacePeriods(times);
        } else if (in == null && out == null) {
            // 옛 화면에서 둘 다 비우면 그날 기록을 다 지운다(구간이 여러 개여도)
            row.replacePeriods(List.of());
        } else {
            if (!Objects.equals(in, row.getCheckInTime())) {
                row.recordCheckIn(in, in == null ? null : "MANUAL", null, null);
            }
            if (!Objects.equals(out, row.getCheckOutTime())) {
                row.recordCheckOut(out, out == null ? null : "MANUAL", null, null);
            }
        }
        if (input.note() != null) {
            row.updateNote(trimToNull(input.note(), 500));
        }
        EmployeeAttendance saved = attendanceRepository.save(row);
        Map<Long, String> elders = elderNames(caller.company().getId(), elderIdsOf(List.of(saved)));
        return new RecordView(person.memberId(), date.toString(), hhmm(saved.getCheckInTime()),
                hhmm(saved.getCheckOutTime()), saved.getCheckInMethod(), saved.getCheckOutMethod(), saved.getNote(),
                person.key(), periodViews(saved, elders), saved.workedMinutes());
    }

    // ───────────── 도우미 ─────────────

    /** 여러 팀이면 "요양팀·지원팀", 팀이 없으면 null */
    static String joinTeams(List<String> names) {
        return names == null || names.isEmpty() ? null : String.join("·", names);
    }

    WorkTaskAccess.Caller requireAdmin() {
        WorkTaskAccess.Caller caller = access.requireCaller();
        if (!caller.admin()) {
            throw new CustomException("관리자만 할 수 있어요", HttpStatus.FORBIDDEN);
        }
        return caller;
    }

    /** 부른 사람 — 직원 또는 관리자 계정. 관리자도 출퇴근을 찍는다(2026-12-06) */
    Person requirePerson() {
        WorkTaskAccess.Caller caller = access.requireCaller();
        String id = caller.personId();
        if (id == null || id.isBlank()) {
            throw new CustomException("출퇴근을 기록할 수 없는 계정이에요", HttpStatus.FORBIDDEN);
        }
        if (id.startsWith("admin_")) {
            Long userId = parseId(id.substring("admin_".length()));
            AppUser user = userId == null ? null : userRepository.findById(userId)
                    .filter(u -> u.getDeletedAt() == null && u.getCompany() != null
                            && u.getCompany().getId().equals(caller.companyId()))
                    .orElse(null);
            if (user == null) {
                throw new CustomException("관리자 정보를 찾을 수 없습니다", HttpStatus.FORBIDDEN);
            }
            return adminPerson(caller.company(), user);
        }
        Long memberId = parseId(id);
        return memberPerson((memberId == null ? java.util.Optional.<Member>empty() : memberRepository.findById(memberId))
                .filter(m -> m.getCompany() != null)
                .orElseThrow(() -> new CustomException("직원 정보를 찾을 수 없습니다", HttpStatus.FORBIDDEN)));
    }

    /** 관리자가 고르는 사람 — 같은 기관의 직원(memberId) 또는 관리자 계정(personId "admin_3") */
    Person personInCompany(Company company, Long memberId, String personId) {
        String key = personId != null && !personId.isBlank() ? personId.trim()
                : memberId == null ? null : String.valueOf(memberId);
        if (key != null && key.startsWith("admin_")) {
            Long userId = parseId(key.substring("admin_".length()));
            return (userId == null ? java.util.Optional.<AppUser>empty() : userRepository.findById(userId))
                    .filter(u -> u.getDeletedAt() == null && u.getCompany() != null
                            && u.getCompany().getId().equals(company.getId()))
                    .map(u -> adminPerson(company, u))
                    .orElseThrow(() -> new CustomException("관리자를 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        }
        Long id = key == null ? null : parseId(key);
        return (id == null ? java.util.Optional.<Member>empty() : memberRepository.findById(id))
                .filter(m -> m.getCompany() != null && m.getCompany().getId().equals(company.getId()))
                .map(AttendanceQrService::memberPerson)
                .orElseThrow(() -> new CustomException("직원을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
    }

    private static Long parseId(String text) {
        try {
            return Long.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String hhmm(LocalTime time) {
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
