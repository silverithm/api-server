package com.silverithm.vehicleplacementsystem.lab.service;

import static com.silverithm.vehicleplacementsystem.lab.service.LabTransportAttendSupport.MAX_ACCURACY_M;
import static com.silverithm.vehicleplacementsystem.lab.service.LabTransportAttendSupport.MAX_TRACK_ACCURACY_M;
import static com.silverithm.vehicleplacementsystem.lab.service.LabTransportAttendSupport.hhmm;
import static com.silverithm.vehicleplacementsystem.lab.service.LabTransportAttendSupport.validCoord;

import com.silverithm.vehicleplacementsystem.service.AttendanceQrService;
import com.silverithm.vehicleplacementsystem.entity.AttendanceStatus;
import com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.*;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportAttendSettings;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportCheck;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportHome;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTrip;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTripPoint;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTripStop;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportVehicle;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportVehicleQr;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportCheckRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportHomeRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportTripPointRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportTripRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportTripStopRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportVehicleQrRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportVehicleRepository;
import com.silverithm.vehicleplacementsystem.repository.EmployeeAttendanceRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.service.FileStorageService;
import com.silverithm.vehicleplacementsystem.util.GeoDistance;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 송영 출퇴근 — 기사 쪽(/api/v1/lab/drive): 내 하루, 다섯 방식으로 출퇴근 찍기, 어르신 댁 등록, 송영 운행 기록.
 *
 * <p>요청자는 {@link LabAccessService#requireDriver()}가 판정하고 기관은 늘 그 결과에서 정한다.
 * 찍기는 성공이든 실패든 lab_transport_checks에 한 줄 남긴다(어느 방식이 현장에서 막히는지 보려는 실험이라서).
 * 출퇴근은 기존 employee_attendance에 T_HOME·T_PHOTO·T_FREE·T_CAR·T_TRIP 코드로 반영한다(열 길이 10).
 */
@Service
public class LabTransportDriveService {

    static final Set<String> CHECK_METHODS = Set.of("HOME", "PHOTO", "FREE", "VEHICLE_QR");
    static final Set<String> MODES = Set.of("IN", "OUT");
    static final Set<String> DIRECTIONS = Set.of("PICKUP", "DROPOFF");
    static final int MAX_PHOTO_BYTES = 2 * 1024 * 1024;
    static final int MAX_POINTS_PER_CALL = 200;
    static final int PHOTO_EARLIEST_MIN = 30;
    static final int PHOTO_LATEST_MIN = 5;

    private final LabAccessService access;
    private final LabTransportAttendSupport support;
    private final LabElderDirectory elders;
    private final MemberRepository memberRepository;
    private final EmployeeAttendanceRepository attendanceRepository;
    private final LabTransportHomeRepository homes;
    private final LabTransportVehicleRepository vehicles;
    private final LabTransportVehicleQrRepository vehicleQrs;
    private final LabTransportCheckRepository checks;
    private final LabTransportTripRepository trips;
    private final LabTransportTripPointRepository points;
    private final LabTransportTripStopRepository stops;
    private final FileStorageService fileStorage;

    public LabTransportDriveService(LabAccessService access, LabTransportAttendSupport support,
                                    LabElderDirectory elders, MemberRepository memberRepository,
                                    EmployeeAttendanceRepository attendanceRepository,
                                    LabTransportHomeRepository homes, LabTransportVehicleRepository vehicles,
                                    LabTransportVehicleQrRepository vehicleQrs, LabTransportCheckRepository checks,
                                    LabTransportTripRepository trips, LabTransportTripPointRepository points,
                                    LabTransportTripStopRepository stops, FileStorageService fileStorage) {
        this.access = access;
        this.support = support;
        this.elders = elders;
        this.memberRepository = memberRepository;
        this.attendanceRepository = attendanceRepository;
        this.homes = homes;
        this.vehicles = vehicles;
        this.vehicleQrs = vehicleQrs;
        this.checks = checks;
        this.trips = trips;
        this.points = points;
        this.stops = stops;
        this.fileStorage = fileStorage;
    }

    /** 이번 요청의 기사와 기관 설정 */
    private record Ctx(Member member, Long companyId, LabTransportAttendSettings settings) {
        Long memberId() {
            return member.getId();
        }
    }

    private Ctx ctx() {
        LabAccessService.DriverCaller caller = access.requireDriver();
        Member member = memberRepository.findById(caller.memberId())
                .filter(m -> m.getCompany() != null && m.getCompany().getId().equals(caller.companyId()))
                .orElseThrow(() -> new CustomException("직원 정보를 찾을 수 없습니다", HttpStatus.FORBIDDEN));
        return new Ctx(member, caller.companyId(), support.settingsOf(caller.companyId()));
    }

    // ───────────── 내 하루 ─────────────

    @Transactional
    public DriveMe me(String vehicleToken) {
        Ctx c = ctx();
        LabTransportAttendSettings s = c.settings();
        LocalDate today = support.now().toLocalDate();
        EmployeeAttendance att = attendanceRepository.findByMemberIdAndDate(c.memberId(), today).orElse(null);
        Map<Long, String> me = Map.of(c.memberId(), nameOf(c.member()));
        Map<Long, String> elderNames = elders.namesInCompany(c.companyId());

        VehicleLite vehicle = null;
        String vehicleError = null;
        if (vehicleToken != null && !vehicleToken.isBlank()) {
            LabTransportVehicle v = vehicleOfToken(c.companyId(), vehicleToken);
            if (v == null) {
                vehicleError = "BAD_QR";
            } else {
                vehicle = new VehicleLite(v.getId(), v.getVehicleNo(), v.getLabel());
            }
        }

        List<LabTransportTrip> active = trips.findByMemberIdAndStatusOrderByStartedAtDesc(c.memberId(),
                LabTransportTrip.ACTIVE);
        TripSummary activeTrip = active.isEmpty() ? null : support.summary(active.get(0), me);
        List<StopRow> activeStops = active.isEmpty() ? List.of()
                : stops.findByTripIdOrderByStopAtAscIdAsc(active.get(0).getId()).stream()
                        .map(st -> support.stopRow(st, elderNames)).toList();
        List<TripSummary> todayTrips = trips.findByMemberIdAndRunDateOrderByStartedAtAscIdAsc(c.memberId(), today)
                .stream().map(t -> support.summary(t, me)).toList();

        Set<Long> withHome = new HashSet<>();
        homes.findByCompanyId(c.companyId()).forEach(h -> withHome.add(h.getElderlyId()));
        List<ElderLite> elderRows = elderNames.entrySet().stream()
                .sorted(Map.Entry.<Long, String>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(e -> new ElderLite(e.getKey(), e.getValue(), withHome.contains(e.getKey()))).toList();
        List<VehicleLite> activeVehicles = vehicles.findByCompanyIdOrderByActiveDescVehicleNoAscIdAsc(c.companyId())
                .stream().filter(LabTransportVehicle::isActive)
                .map(v -> new VehicleLite(v.getId(), v.getVehicleNo(), v.getLabel())).toList();

        return new DriveMe(nameOf(c.member()), today.toString(),
                att == null ? null : hhmm(att.getCheckInTime()), att == null ? null : att.getCheckInMethod(),
                att == null ? null : hhmm(att.getCheckOutTime()), att == null ? null : att.getCheckOutMethod(),
                new Methods(s.isHomeOn(), s.isPhotoOn(), s.isFreeOn() && s.freeIds().contains(c.memberId()),
                        s.isVehicleQrOn(), s.isTripOn()),
                s.getHomeRadiusM(), s.getAreaKm(), s.isTripAttendance(), vehicle, vehicleError, activeTrip,
                activeStops, todayTrips, elderRows, activeVehicles);
    }

    private static String nameOf(Member m) {
        return m.getName() == null ? "" : m.getName();
    }

    // ───────────── 출퇴근 찍기 ─────────────

    @Transactional
    public CheckResult check(CheckInput in) {
        Ctx c = ctx();
        if (in == null || in.method() == null || !CHECK_METHODS.contains(in.method())) {
            throw LabValidation.bad("출퇴근 방식을 알려 주세요");
        }
        if (in.mode() == null || !MODES.contains(in.mode())) {
            throw LabValidation.bad("출근인지 퇴근인지 알려 주세요");
        }
        LabTransportAttendSettings s = c.settings();
        LabTransportCheck row = new LabTransportCheck(c.companyId(), c.memberId(), support.now(), in.mode(),
                in.method()).live(in.latitude(), in.longitude(), in.accuracyM());
        boolean on = switch (in.method()) {
            case "HOME" -> s.isHomeOn();
            case "PHOTO" -> s.isPhotoOn();
            case "FREE" -> s.isFreeOn();
            default -> s.isVehicleQrOn();
        };
        if (!on) {
            return fail(c, row, "OFF", null, null, null);
        }
        return switch (in.method()) {
            case "HOME" -> checkHome(c, row, in);
            case "PHOTO" -> checkPhoto(c, row, in);
            case "FREE" -> checkFree(c, row, in);
            default -> checkVehicle(c, row, in);
        };
    }

    private CheckResult checkHome(Ctx c, LabTransportCheck row, CheckInput in) {
        String problem = liveProblem(in.latitude(), in.longitude(), in.accuracyM());
        if (problem != null) {
            return fail(c, row, problem, null, null, null);
        }
        List<LabTransportHome> list = homes.findByCompanyId(c.companyId());
        if (list.isEmpty()) {
            return fail(c, row, "NO_HOME", null, null, null);
        }
        Map<Long, String> names = elders.namesInCompany(c.companyId());
        LabTransportHome nearest = null;
        int best = Integer.MAX_VALUE;
        for (LabTransportHome h : list) {
            int d = GeoDistance.meters(in.latitude(), in.longitude(), h.getLatitude(), h.getLongitude());
            if (d < best) {
                best = d;
                nearest = h;
            }
        }
        String name = names.getOrDefault(nearest.getElderlyId(), "");
        row.source("LIVE").links(nearest.getElderlyId(), null, null);
        if (best > c.settings().getHomeRadiusM()) {
            return fail(c, row, "OUT_OF_RANGE", best, null, new Nearest(name, best));
        }
        return commit(c, row, best, name + " 어르신 댁 " + best + "m", null, "T_HOME", null);
    }

    private CheckResult checkPhoto(Ctx c, LabTransportCheck row, CheckInput in) {
        PhotoInput p = in.photo();
        byte[] bytes = p == null ? null : decodeJpeg(p.dataBase64());
        if (p != null) {
            row.photo(validCoord(p.latitude(), p.longitude()) ? p.latitude() : null,
                    validCoord(p.latitude(), p.longitude()) ? p.longitude() : null, parseTakenAt(p.takenAt()));
        }
        if (bytes == null) {
            return fail(c, row, "BAD_PHOTO", null, null, null);
        }
        LocalDateTime now = row.getCheckedAt();
        LocalDateTime taken = row.getPhotoTakenAt();
        if (taken != null && (taken.isBefore(now.minusMinutes(PHOTO_EARLIEST_MIN))
                || taken.isAfter(now.plusMinutes(PHOTO_LATEST_MIN)))) {
            return fail(c, row, "PHOTO_TOO_OLD", null, null, null);
        }
        double lat;
        double lng;
        if (row.getPhotoLatitude() != null) {
            lat = row.getPhotoLatitude();
            lng = row.getPhotoLongitude();
            row.source("PHOTO");
        } else {
            String problem = liveProblem(in.latitude(), in.longitude(), in.accuracyM());
            if (problem != null) {
                return fail(c, row, problem, null, null, null);
            }
            lat = in.latitude();
            lng = in.longitude();
            row.source("LIVE");
        }
        Center center = support.centerOf(c.companyId());
        if (center == null) {
            return fail(c, row, "SITE_NOT_SET", null, null, null);
        }
        int distance = GeoDistance.meters(lat, lng, center.latitude(), center.longitude());
        if (distance > c.settings().getAreaKm() * 1000) {
            return fail(c, row, "OUT_OF_AREA", distance, null, null);
        }
        String detail = nearHomeName(c, lat, lng);
        detail = detail != null ? detail + " 어르신 댁 근처" : "센터에서 " + km(distance);
        return commit(c, row, distance, detail, bytes, "T_PHOTO", null);
    }

    /** 반경 안에서 가장 가까운 댁 어르신 이름. 없으면 null */
    private String nearHomeName(Ctx c, double lat, double lng) {
        LabTransportHome nearest = null;
        int best = Integer.MAX_VALUE;
        for (LabTransportHome h : homes.findByCompanyId(c.companyId())) {
            int d = GeoDistance.meters(lat, lng, h.getLatitude(), h.getLongitude());
            if (d < best) {
                best = d;
                nearest = h;
            }
        }
        if (nearest == null || best > c.settings().getHomeRadiusM()) {
            return null;
        }
        return elders.namesInCompany(c.companyId()).getOrDefault(nearest.getElderlyId(), "");
    }

    private CheckResult checkFree(Ctx c, LabTransportCheck row, CheckInput in) {
        if (!c.settings().freeIds().contains(c.memberId())) {
            return fail(c, row, "NOT_EXEMPT", null, null, null);
        }
        // 위치는 받으면 참고로만 남기고 판정하지 않는다
        if (validCoord(in.latitude(), in.longitude())) {
            row.source("LIVE");
        }
        return commit(c, row, null, "송영 담당 · 위치 확인 안 함", null, "T_FREE", null);
    }

    private CheckResult checkVehicle(Ctx c, LabTransportCheck row, CheckInput in) {
        LabTransportVehicle vehicle = vehicleOfToken(c.companyId(), in.vehicleToken());
        if (vehicle == null) {
            return fail(c, row, "BAD_QR", null, null, null);
        }
        row.links(null, vehicle.getId(), null);
        String problem = liveProblem(in.latitude(), in.longitude(), in.accuracyM());
        if (problem != null) {
            return fail(c, row, problem, null, null, null);
        }
        row.source("LIVE");
        Center center = support.centerOf(c.companyId());
        if (center == null) {
            return fail(c, row, "SITE_NOT_SET", null, null, null);
        }
        int distance = GeoDistance.meters(in.latitude(), in.longitude(), center.latitude(), center.longitude());
        if (distance > c.settings().getAreaKm() * 1000) {
            return fail(c, row, "OUT_OF_AREA", distance, null, null);
        }
        return commit(c, row, distance, vehicle.getVehicleNo() + " · 센터에서 " + km(distance), null, "T_CAR", null);
    }

    /** 이 기관의 활성 차량 QR 토큰이면 그 차량. 다른 기관 토큰·비활성 차량·모르는 토큰은 모두 null */
    private LabTransportVehicle vehicleOfToken(Long companyId, String raw) {
        String token = tokenOf(raw);
        if (token == null) {
            return null;
        }
        LabTransportVehicleQr qr = vehicleQrs.findByTokenAndCompanyId(token, companyId).orElse(null);
        if (qr == null) {
            return null;
        }
        return vehicles.findByIdAndCompanyId(qr.getVehicleId(), companyId).filter(LabTransportVehicle::isActive)
                .orElse(null);
    }

    /** 토큰 그대로이거나 QR 주소(…?v=토큰)가 와도 토큰만 꺼낸다 */
    static String tokenOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String t = raw.trim();
        int i = t.lastIndexOf("v=");
        if (i >= 0) {
            t = t.substring(i + 2);
            int amp = t.indexOf('&');
            if (amp >= 0) {
                t = t.substring(0, amp);
            }
        }
        return t.isBlank() || t.length() > 64 ? null : t;
    }

    private static String liveProblem(Double lat, Double lng, Double accuracy) {
        if (!validCoord(lat, lng)) {
            return "NO_LOCATION";
        }
        if (accuracy == null || accuracy > MAX_ACCURACY_M) {
            return "LOW_ACCURACY";
        }
        return null;
    }

    private static String km(int meters) {
        return String.format(Locale.ROOT, "%.1fkm", meters / 1000.0);
    }

    /** JPEG(FF D8)이고 2MB 이하인 사진 바이트. 아니면 null */
    static byte[] decodeJpeg(String base64) {
        if (base64 == null || base64.isBlank()) {
            return null;
        }
        String body = base64.trim();
        if (body.startsWith("data:")) {
            int comma = body.indexOf(',');
            body = comma < 0 ? "" : body.substring(comma + 1);
        }
        // 디코딩하기 전에 길이로 먼저 거른다 — 커다란 문자열을 풀어 메모리를 쓰지 않으려고
        if (body.length() > (MAX_PHOTO_BYTES / 3 + 1) * 4 + 4) {
            return null;
        }
        try {
            byte[] bytes = Base64.getMimeDecoder().decode(body);
            if (bytes.length < 3 || bytes.length > MAX_PHOTO_BYTES
                    || (bytes[0] & 0xFF) != 0xFF || (bytes[1] & 0xFF) != 0xD8) {
                return null;
            }
            return bytes;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static LocalDateTime parseTakenAt(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim());
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(text.trim()).atZoneSameInstant(LabTransportAttendSupport.SEOUL)
                        .toLocalDateTime();
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
    }

    // ───────────── 판정 결과를 쓰고 반영하기 ─────────────

    /** 실패(또는 아무것도 바꾸지 않은 결과)를 한 줄 남기고 돌려준다 */
    private CheckResult fail(Ctx c, LabTransportCheck row, String code, Integer distance, String detail,
                             Nearest nearest) {
        checks.save(row.outcome(code, distance, detail));
        return resultOf(c, row, code, distance, detail, nearest);
    }

    /**
     * 성공 판정을 출퇴근에 반영한다. IN은 지금 근무 중이 아닐 때만 새 근무 구간을 연다(근무 중이면 ALREADY_IN,
     * 아무것도 안 바꾼다 — 퇴근한 뒤 IN은 오후 근무처럼 두 번째 구간), OUT은 마지막 구간의 퇴근이고 나중 값이 이긴다
     * (출근 행이 없으면 행을 만든다). 사진은 반영이 확정된 뒤에만 저장한다.
     */
    private CheckResult commit(Ctx c, LabTransportCheck row, Integer distance, String detail, byte[] photo,
                               String code, Nearest nearest) {
        LocalDateTime now = row.getCheckedAt();
        LocalDate today = now.toLocalDate();
        LocalTime minute = now.toLocalTime().withSecond(0).withNano(0);
        boolean in = "IN".equals(row.getMode());
        EmployeeAttendance att = attendanceRepository.findByMemberIdAndDate(c.memberId(), today).orElse(null);
        if (in && att != null && att.isWorking()) {
            return fail(c, row, "ALREADY_IN", distance, detail, nearest);
        }
        if (photo != null) {
            try {
                row.photoPath(fileStorage.storeBytes(photo, ".jpg", "lab-transport/" + c.companyId()));
            } catch (Exception e) {
                return fail(c, row, "BAD_PHOTO", distance, "사진을 저장하지 못했어요", nearest);
            }
        }
        if (att == null) {
            att = new EmployeeAttendance(c.member(), c.member().getCompany(), today, AttendanceStatus.PRESENT);
        }
        if (in) {
            att.startPeriod(minute, code, distance, null);
        } else {
            att.recordCheckOut(minute, code, distance);
        }
        attendanceRepository.save(att);
        String result = in ? "CHECK_IN" : "CHECK_OUT";
        checks.save(row.outcome(result, distance, detail));
        return resultOf(c, row, result, distance, detail, nearest);
    }

    private CheckResult resultOf(Ctx c, LabTransportCheck row, String code, Integer distance, String detail,
                                 Nearest nearest) {
        EmployeeAttendance att = attendanceRepository
                .findByMemberIdAndDate(c.memberId(), row.getCheckedAt().toLocalDate()).orElse(null);
        return new CheckResult(code, row.getMode(), hhmm(row.getCheckedAt()), distance, detail,
                AttendanceQrService.currentIn(att), AttendanceQrService.currentOut(att), nearest);
    }

    // ───────────── 어르신 댁 등록 ─────────────

    @Transactional
    public HomeRow registerHome(DriveHomeInput in) {
        Ctx c = ctx();
        if (in == null) {
            throw LabValidation.bad("어르신과 위치를 알려 주세요");
        }
        elders.requireInCompany(in.elderlyId(), c.companyId());
        if (!validCoord(in.latitude(), in.longitude()) || in.accuracyM() == null
                || in.accuracyM() > MAX_TRACK_ACCURACY_M) {
            throw LabValidation.bad("위치가 정확하지 않아요. 밖으로 나가서 다시 눌러 주세요");
        }
        if (homes.findByCompanyIdAndElderlyId(c.companyId(), in.elderlyId()).isPresent()) {
            throw new CustomException("이미 등록된 댁이에요. 바꾸려면 관리자에게 말씀해 주세요", HttpStatus.CONFLICT);
        }
        LabTransportHome home = new LabTransportHome(c.companyId(), in.elderlyId());
        home.place(in.latitude(), in.longitude(), in.accuracyM(), LabTransportHome.DRIVER, nameOf(c.member()),
                support.now());
        homes.save(home);
        return LabTransportAttendSupport.homeRow(in.elderlyId(), elders.nameOf(in.elderlyId()), home);
    }

    // ───────────── 송영 운행 ─────────────

    @Transactional
    public TripResponse startTrip(TripStartInput in) {
        Ctx c = ctx();
        requireTripOn(c);
        if (in == null || in.direction() == null || !DIRECTIONS.contains(in.direction())) {
            throw LabValidation.bad("등원인지 하원인지 알려 주세요");
        }
        Long vehicleId = null;
        if (in.vehicleId() != null) {
            LabTransportVehicle v = vehicles.findByIdAndCompanyId(in.vehicleId(), c.companyId())
                    .orElseThrow(() -> new CustomException("차량을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
            if (!v.isActive()) {
                throw LabValidation.bad("사용하지 않는 차량이에요");
            }
            vehicleId = v.getId();
        }
        // 끝내지 않고 새로 출발하면 이전 운행은 마지막 점 시각(없으면 시작 시각)에 끝낸 것으로 본다
        for (LabTransportTrip old : trips.findByMemberIdAndStatusOrderByStartedAtDesc(c.memberId(),
                LabTransportTrip.ACTIVE)) {
            List<LabTransportTripPoint> pts = points.findByTripIdOrderByRecordedAtAscIdAsc(old.getId());
            old.end(pts.isEmpty() ? old.getStartedAt() : pts.get(pts.size() - 1).getRecordedAt(), null, null);
            trips.save(old);
        }
        LocalDateTime now = support.now();
        boolean located = validCoord(in.latitude(), in.longitude());
        LabTransportTrip trip = trips.save(new LabTransportTrip(c.companyId(), c.memberId(), vehicleId,
                in.direction(), now, located ? in.latitude() : null, located ? in.longitude() : null));

        String detail = directionLabel(in.direction()) + " 송영 출발 " + now.format(LabTransportAttendSupport.HHMM);
        CheckResult attendance = tripAttendance(c, "IN", Boolean.TRUE.equals(in.checkIn()), trip, vehicleId, now,
                in, detail);
        return new TripResponse(support.summary(trip, Map.of(c.memberId(), nameOf(c.member()))), attendance);
    }

    @Transactional
    public PointsResult addPoints(Long tripId, PointsInput in) {
        Ctx c = ctx();
        LabTransportTrip trip = ownTrip(tripId, c);
        if (!trip.isActive() || in == null || in.points() == null) {
            return new PointsResult(0);
        }
        LocalDateTime now = support.now();
        List<LabTransportTripPoint> accepted = new ArrayList<>();
        for (PointInput p : in.points().stream().limit(MAX_POINTS_PER_CALL).toList()) {
            if (p == null || !validCoord(p.latitude(), p.longitude())
                    || (p.accuracyM() != null && p.accuracyM() > MAX_TRACK_ACCURACY_M)) {
                continue;
            }
            LocalDateTime at = p.at() == null ? now : LocalDateTime.ofInstant(Instant.ofEpochMilli(p.at()),
                    LabTransportAttendSupport.SEOUL);
            accepted.add(new LabTransportTripPoint(trip.getId(), at, p.latitude(), p.longitude(), p.accuracyM()));
        }
        points.saveAll(accepted);
        return new PointsResult(accepted.size());
    }

    @Transactional
    public StopResult addStop(Long tripId, StopInput in) {
        Ctx c = ctx();
        LabTransportTrip trip = activeOwnTrip(tripId, c);
        if (in == null || in.kind() == null) {
            throw LabValidation.bad("태움인지 내림인지 알려 주세요");
        }
        boolean validKind = ("BOARD".equals(in.kind()) && "PICKUP".equals(trip.getDirection()))
                || ("ALIGHT".equals(in.kind()) && "DROPOFF".equals(trip.getDirection()));
        if (!validKind) {
            throw LabValidation.bad("등원 운행에서는 태움만, 하원 운행에서는 내림만 기록할 수 있어요");
        }
        elders.requireInCompany(in.elderlyId(), c.companyId());
        boolean located = validCoord(in.latitude(), in.longitude());
        LabTransportTripStop stop = stops.save(new LabTransportTripStop(trip.getId(), in.elderlyId(), in.kind(),
                support.now(), located ? in.latitude() : null, located ? in.longitude() : null, in.accuracyM()));

        // 그 어르신 댁이 아직 없고 위치가 정확하면 이 자리를 댁으로 배운다
        boolean learned = false;
        if (located && in.accuracyM() != null && in.accuracyM() <= MAX_TRACK_ACCURACY_M
                && homes.findByCompanyIdAndElderlyId(c.companyId(), in.elderlyId()).isEmpty()) {
            LabTransportHome home = new LabTransportHome(c.companyId(), in.elderlyId());
            home.place(in.latitude(), in.longitude(), in.accuracyM(), LabTransportHome.TRIP, nameOf(c.member()),
                    support.now());
            homes.save(home);
            learned = true;
        }
        return new StopResult(support.stopRow(stop, Map.of(in.elderlyId(), elders.nameOf(in.elderlyId()))), learned);
    }

    @Transactional
    public void deleteStop(Long tripId, Long stopId) {
        Ctx c = ctx();
        LabTransportTrip trip = activeOwnTrip(tripId, c);
        LabTransportTripStop stop = stops.findById(stopId).filter(s -> s.getTripId().equals(trip.getId()))
                .orElseThrow(() -> new CustomException("기록을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        stops.delete(stop);
    }

    @Transactional
    public TripResponse endTrip(Long tripId, TripEndInput in) {
        Ctx c = ctx();
        LabTransportTrip trip = ownTrip(tripId, c);
        Map<Long, String> me = Map.of(c.memberId(), nameOf(c.member()));
        if (!trip.isActive()) {
            // 같은 요청이 다시 오면(네트워크 재시도) 이미 끝난 운행을 그대로 돌려준다
            return new TripResponse(support.summary(trip, me), null);
        }
        LocalDateTime now = support.now();
        boolean located = in != null && validCoord(in.latitude(), in.longitude());
        trip.end(now, located ? in.latitude() : null, located ? in.longitude() : null);
        trips.save(trip);
        String detail = directionLabel(trip.getDirection()) + " 송영 끝 " + now.format(LabTransportAttendSupport.HHMM);
        CheckResult attendance = tripAttendance(c, "OUT", in != null && Boolean.TRUE.equals(in.checkOut()), trip,
                trip.getVehicleId(), now,
                new TripStartInput(null, null, in == null ? null : in.latitude(), in == null ? null : in.longitude(),
                        in == null ? null : in.accuracyM(), null), detail);
        return new TripResponse(support.summary(trip, me), attendance);
    }

    /**
     * 출발·끝을 출퇴근으로 반영하고(요청했고, 운행=출퇴근이 켜져 있을 때) checks에 한 줄 남긴다.
     * 반영하지 않을 때의 줄은 TRIP_START / TRIP_END로 남긴다. 반영한 결과(CheckResult)만 돌려주고 아니면 null.
     */
    private CheckResult tripAttendance(Ctx c, String mode, boolean wanted, LabTransportTrip trip, Long vehicleId,
                                       LocalDateTime now, TripStartInput loc, String detail) {
        LabTransportCheck row = new LabTransportCheck(c.companyId(), c.memberId(), now, mode, "TRIP")
                .live(loc.latitude(), loc.longitude(), loc.accuracyM())
                .links(null, vehicleId, trip.getId());
        if (validCoord(loc.latitude(), loc.longitude())) {
            row.source("LIVE");
        }
        if (wanted && c.settings().isTripOn() && c.settings().isTripAttendance()) {
            return commit(c, row, null, detail, null, "T_TRIP", null);
        }
        checks.save(row.outcome("IN".equals(mode) ? "TRIP_START" : "TRIP_END", null, detail));
        return null;
    }

    private void requireTripOn(Ctx c) {
        if (!c.settings().isTripOn()) {
            throw new CustomException("송영 운행 기록이 꺼져 있어요", HttpStatus.FORBIDDEN);
        }
    }

    /** 내 운행 — 없으면 404, 남의 운행이면 403 */
    private LabTransportTrip ownTrip(Long tripId, Ctx c) {
        LabTransportTrip trip = trips.findByIdAndCompanyId(tripId, c.companyId())
                .orElseThrow(() -> new CustomException("운행을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        if (!trip.getMemberId().equals(c.memberId())) {
            throw new CustomException("내 운행이 아니에요", HttpStatus.FORBIDDEN);
        }
        return trip;
    }

    private LabTransportTrip activeOwnTrip(Long tripId, Ctx c) {
        LabTransportTrip trip = ownTrip(tripId, c);
        if (!trip.isActive()) {
            throw new CustomException("이미 끝난 운행이에요", HttpStatus.CONFLICT);
        }
        return trip;
    }

    private static String directionLabel(String direction) {
        return "PICKUP".equals(direction) ? "등원" : "하원";
    }
}
