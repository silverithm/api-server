package com.silverithm.vehicleplacementsystem.lab.service;

import static com.silverithm.vehicleplacementsystem.lab.service.LabTestAsserts.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.silverithm.vehicleplacementsystem.dto.Location;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.Elderly;
import com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.*;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportCheck;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTrip;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportVehicle;
import com.silverithm.vehicleplacementsystem.lab.repository.*;
import com.silverithm.vehicleplacementsystem.repository.*;
import com.silverithm.vehicleplacementsystem.service.AttendanceQrService;
import com.silverithm.vehicleplacementsystem.service.FileStorageService;
import com.silverithm.vehicleplacementsystem.service.TeamDirectory;
import com.silverithm.vehicleplacementsystem.service.WorkTaskAccess;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

/** 송영 출퇴근(실험) — 다섯 방식의 판정, 출퇴근 반영, 운행 기록, 설정·댁·차량 QR */
@LabJpaTest
class LabTransportAttendServiceTest {

    private static final double LAT = 35.1709043;
    private static final double LNG = 128.0820769;
    // 2026-12-01(화) 09:03 KST
    private static final Instant NINE = LocalDateTime.of(2026, 12, 1, 9, 3)
            .atZone(AttendanceQrService.SEOUL).toInstant();

    @Autowired EntityManager em;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired ElderRepository elderRepository;
    @Autowired EmployeeAttendanceRepository attendanceRepository;
    @Autowired AttendanceSiteRepository siteRepository;
    @Autowired AttendanceScanLogRepository scanLogRepository;
    @Autowired VacationRequestRepository vacationRequestRepository;
    @Autowired LabTransportAttendSettingsRepository settingsRepository;
    @Autowired LabTransportHomeRepository homes;
    @Autowired LabTransportVehicleRepository vehicles;
    @Autowired LabTransportVehicleQrRepository vehicleQrs;
    @Autowired LabTransportCheckRepository checks;
    @Autowired LabTransportTripRepository trips;
    @Autowired LabTransportTripPointRepository points;
    @Autowired LabTransportTripStopRepository stops;

    /** 사진 저장소 대신 메모리에 둔다 */
    static class FakeStorage extends FileStorageService {
        final Map<String, byte[]> files = new HashMap<>();

        @Override
        public String storeBytes(byte[] bytes, String extension, String subDirectory) throws IOException {
            String path = subDirectory + "/" + (files.size() + 1) + extension;
            files.put(path, bytes);
            return path;
        }

        @Override
        public byte[] loadFile(String filePath) {
            return files.get(filePath);
        }
    }

    LabTestAccess access = new LabTestAccess();
    FakeStorage storage = new FakeStorage();
    LabTransportAttendSupport support;
    LabTransportAttendAdminService admin;
    LabTransportDriveService drive;
    Company forest;
    Company other;
    Member kim;
    Member lee;
    Elderly hong;
    Elderly park;

    @BeforeEach
    void setUp() {
        forest = companyRepository.save(Company.of("숲속", "진주시", new Location(LAT, LNG)));
        other = companyRepository.save(Company.of("다른곳", "서울", new Location(37.5, 127.0)));
        kim = LabTestFixtures.member(em, forest, "김기사", Member.Role.CAREGIVER, Member.MemberStatus.ACTIVE);
        lee = LabTestFixtures.member(em, forest, "이기사", Member.Role.CAREGIVER, Member.MemberStatus.ACTIVE);
        hong = LabTestFixtures.elder(em, forest, "홍어르신");
        park = LabTestFixtures.elder(em, forest, "박어르신");

        AttendanceQrService qr = new AttendanceQrService(siteRepository, scanLogRepository, attendanceRepository,
                memberRepository, companyRepository, vacationRequestRepository, mock(WorkTaskAccess.class),
                mock(TeamDirectory.class), mock(com.silverithm.vehicleplacementsystem.repository.UserRepository.class),
                elderRepository);
        support = new LabTransportAttendSupport(settingsRepository, points, stops, vehicles, companyRepository,
                memberRepository, qr);
        support.useClock(Clock.fixed(NINE, AttendanceQrService.SEOUL));
        LabElderDirectory elders = new LabElderDirectory(elderRepository);
        admin = new LabTransportAttendAdminService(access, support, elders, memberRepository, homes, vehicles,
                vehicleQrs, checks, trips, storage);
        drive = new LabTransportDriveService(access, support, elders, memberRepository, attendanceRepository, homes,
                vehicles, vehicleQrs, checks, trips, points, stops, storage);
        access.companyId = forest.getId();
        asDriver(kim);
    }

    private void asDriver(Member m) {
        access.driverMemberId = m.getId();
        access.companyId = m.getCompany().getId();
    }

    private void at(int hour, int minute) {
        support.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 1, hour, minute)
                .atZone(AttendanceQrService.SEOUL).toInstant(), AttendanceQrService.SEOUL));
    }

    /** 홍어르신 댁을 센터에서 북쪽으로 약 2.2km 떨어진 곳에 둔다 */
    private static final double HOME_LAT = LAT + 0.02;

    private void putHome(Elderly e, double lat, double lng) {
        access.companyId = forest.getId();
        admin.putHome(e.getId(), new HomeInput(lat, lng));
        asDriver(kim);
    }

    private CheckResult check(String method, String mode, Double lat, Double lng, Double acc) {
        return drive.check(new CheckInput(method, mode, lat, lng, acc, null, null));
    }

    private LabTransportCheck lastCheck() {
        List<LabTransportCheck> all = checks.findAll();
        return all.get(all.size() - 1);
    }

    private EmployeeAttendance today(Member m) {
        return attendanceRepository.findByMemberIdAndDate(m.getId(), LocalDate.of(2026, 12, 1)).orElse(null);
    }

    private static String jpeg() {
        return Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2});
    }

    private CheckResult photo(String mode, String base64, Double photoLat, Double photoLng, String takenAt,
                              Double liveLat, Double liveLng, Double acc) {
        return drive.check(new CheckInput("PHOTO", mode, liveLat, liveLng, acc, null,
                new PhotoInput(base64, photoLat, photoLng, takenAt)));
    }

    private LabTransportVehicle vehicle(Company c, String no, boolean active) {
        LabTransportVehicle v = new LabTransportVehicle(c.getId());
        v.fill(no, "카니발", null, null, null, null, true, active, null);
        return vehicles.save(v);
    }

    private String tokenOf(Long companyId, Long vehicleId) {
        Long keep = access.companyId;
        access.companyId = companyId;
        String url = admin.listVehicleQrs().stream().filter(q -> q.vehicleId().equals(vehicleId)).findFirst()
                .orElseThrow().url();
        access.companyId = keep;
        return url.substring(url.indexOf("?v=") + 3);
    }

    // ───────── HOME ─────────

    // 어르신 댁 반경 안이면 T_HOME으로 출근이 찍히고 거리·어르신 이름이 남는다
    @Test
    void homeCheckInWithinRadiusRecordsAttendance() {
        putHome(hong, HOME_LAT, LNG);
        CheckResult r = check("HOME", "IN", HOME_LAT + 0.0007, LNG, 20.0); // 약 78m
        assertThat(r.result()).isEqualTo("CHECK_IN");
        assertThat(r.distanceM()).isBetween(70, 85);
        assertThat(r.detail()).startsWith("홍어르신 어르신 댁 ").endsWith("m");
        assertThat(r.checkInTime()).isEqualTo("09:03");
        EmployeeAttendance a = today(kim);
        assertThat(a.getCheckInMethod()).isEqualTo("T_HOME");
        assertThat(a.getCheckInDistanceM()).isEqualTo(r.distanceM());
        assertThat(lastCheck().getResult()).isEqualTo("CHECK_IN");
        assertThat(lastCheck().getHomeElderlyId()).isEqualTo(hong.getId());
    }

    // 반경 밖이면 OUT_OF_RANGE와 가장 가까운 댁을 알려 주고 출근은 찍지 않는다 — 실패도 기록에 남는다
    @Test
    void homeOutsideRadiusIsRejectedWithNearest() {
        putHome(hong, HOME_LAT, LNG);
        CheckResult r = check("HOME", "IN", HOME_LAT + 0.004, LNG, 20.0); // 약 445m
        assertThat(r.result()).isEqualTo("OUT_OF_RANGE");
        assertThat(r.nearest().name()).isEqualTo("홍어르신");
        assertThat(r.nearest().distanceM()).isBetween(430, 460);
        assertThat(today(kim)).isNull();
        assertThat(lastCheck().getResult()).isEqualTo("OUT_OF_RANGE");
    }

    // 등록된 댁이 하나도 없으면 NO_HOME, 위치가 없거나 정확하지 않으면 NO_LOCATION·LOW_ACCURACY
    @Test
    void homeNeedsHomesAndGoodLocation() {
        assertThat(check("HOME", "IN", LAT, LNG, 20.0).result()).isEqualTo("NO_HOME");
        putHome(hong, HOME_LAT, LNG);
        assertThat(check("HOME", "IN", null, null, null).result()).isEqualTo("NO_LOCATION");
        assertThat(check("HOME", "IN", HOME_LAT, LNG, 151.0).result()).isEqualTo("LOW_ACCURACY");
        assertThat(check("HOME", "IN", HOME_LAT, LNG, 150.0).result()).isEqualTo("CHECK_IN");
    }

    // 반경 설정(200m)이 판정에 쓰인다
    @Test
    void homeRadiusSettingApplies() {
        putHome(hong, HOME_LAT, LNG);
        access.companyId = forest.getId();
        admin.updateSettings(new SettingsInput(null, null, null, null, null, 200, null, null, null));
        asDriver(kim);
        assertThat(check("HOME", "IN", HOME_LAT + 0.0016, LNG, 20.0).result()).isEqualTo("CHECK_IN"); // 약 178m
    }

    // ───────── 이미 출근 · 퇴근 덮어쓰기 ─────────

    // 오늘 출근이 이미 있으면 ALREADY_IN이고 시각·방식은 그대로다
    @Test
    void secondCheckInIsAlreadyInAndChangesNothing() {
        assertThat(check("FREE", "IN", null, null, null).result()).isEqualTo("NOT_EXEMPT");
        designate(kim);
        assertThat(check("FREE", "IN", null, null, null).result()).isEqualTo("CHECK_IN");
        at(10, 30);
        putHome(hong, HOME_LAT, LNG);
        CheckResult r = check("HOME", "IN", HOME_LAT, LNG, 10.0);
        assertThat(r.result()).isEqualTo("ALREADY_IN");
        assertThat(r.checkInTime()).isEqualTo("09:03");
        EmployeeAttendance a = today(kim);
        assertThat(a.getCheckInMethod()).isEqualTo("T_FREE");
        assertThat(a.getCheckInDistanceM()).isNull();
        assertThat(lastCheck().getResult()).isEqualTo("ALREADY_IN");
    }

    // 퇴근한 뒤 다시 IN이면 두 번째 근무 구간이 열린다(오전·오후 운전원, 2026-12-11)
    @Test
    void checkInAfterCheckOutOpensSecondPeriod() {
        designate(kim);
        assertThat(check("FREE", "IN", null, null, null).result()).isEqualTo("CHECK_IN");
        at(11, 0);
        assertThat(check("FREE", "OUT", null, null, null).result()).isEqualTo("CHECK_OUT");
        at(15, 30);
        CheckResult pm = check("FREE", "IN", null, null, null);
        assertThat(pm.result()).isEqualTo("CHECK_IN");
        assertThat(pm.checkInTime()).isEqualTo("15:30");
        assertThat(pm.checkOutTime()).isNull();
        EmployeeAttendance a = today(kim);
        assertThat(a.spans()).hasSize(2);
        assertThat(a.isWorking()).isTrue();
        assertThat(a.getCheckInTime()).hasToString("09:03");
    }

    // 퇴근은 나중 값이 이기고, 출근 행이 없어도 행이 만들어진다
    @Test
    void checkOutOverwritesAndCreatesRow() {
        designate(kim);
        assertThat(check("FREE", "OUT", null, null, null).result()).isEqualTo("CHECK_OUT"); // 출근 행 없음
        assertThat(today(kim).getCheckInTime()).isNull();
        assertThat(today(kim).getCheckOutMethod()).isEqualTo("T_FREE");
        at(18, 7);
        CheckResult later = check("FREE", "OUT", null, null, null);
        assertThat(later.checkOutTime()).isEqualTo("18:07");
        assertThat(today(kim).getCheckOutTime()).hasToString("18:07");
    }

    // ───────── PHOTO ─────────

    // 사진 좌표가 센터 구역 안이면 성공하고 사진은 성공했을 때만 저장된다
    @Test
    void photoSuccessStoresPhoto() {
        CheckResult r = photo("IN", jpeg(), LAT + 0.03, LNG, "2026-12-01T09:00:00", null, null, null);
        assertThat(r.result()).isEqualTo("CHECK_IN");
        assertThat(r.detail()).startsWith("센터에서 3.").endsWith("km");
        assertThat(today(kim).getCheckInMethod()).isEqualTo("T_PHOTO");
        assertThat(storage.files).hasSize(1);
        LabTransportCheck c = lastCheck();
        assertThat(c.getLocationSource()).isEqualTo("PHOTO");
        assertThat(c.getPhotoPath()).startsWith("lab-transport/" + forest.getId() + "/");
        // 관리자가 사진을 data URL로 본다
        access.companyId = forest.getId();
        assertThat(admin.checkPhoto(c.getId()).dataUrl()).startsWith("data:image/jpeg;base64,");
    }

    // 사진에 위치가 없으면 휴대폰 위치(LIVE)를 쓰고, 댁 반경 안이면 '어르신 댁 근처'로 남긴다
    @Test
    void photoFallsBackToLiveLocationAndNamesNearbyHome() {
        putHome(hong, HOME_LAT, LNG);
        CheckResult r = photo("IN", jpeg(), null, null, null, HOME_LAT + 0.0005, LNG, 30.0);
        assertThat(r.result()).isEqualTo("CHECK_IN");
        assertThat(r.detail()).isEqualTo("홍어르신 어르신 댁 근처");
        assertThat(lastCheck().getLocationSource()).isEqualTo("LIVE");
    }

    // 실패(사진 아님·너무 옛 사진·구역 밖·위치 없음·센터 없음)는 모두 사진을 저장하지 않는다
    @Test
    void photoFailuresDoNotStorePhoto() {
        String notJpeg = Base64.getEncoder().encodeToString(new byte[] {1, 2, 3, 4});
        assertThat(photo("IN", notJpeg, LAT, LNG, null, null, null, null).result()).isEqualTo("BAD_PHOTO");
        assertThat(photo("IN", "!!!", LAT, LNG, null, null, null, null).result()).isEqualTo("BAD_PHOTO");
        assertThat(photo("IN", jpeg(), LAT, LNG, "2026-12-01T08:20:00", null, null, null).result())
                .isEqualTo("PHOTO_TOO_OLD"); // 43분 전
        assertThat(photo("IN", jpeg(), LAT, LNG, "2026-12-01T09:10:00", null, null, null).result())
                .isEqualTo("PHOTO_TOO_OLD"); // 7분 뒤
        assertThat(photo("IN", jpeg(), LAT + 0.2, LNG, null, null, null, null).result()).isEqualTo("OUT_OF_AREA");
        assertThat(photo("IN", jpeg(), null, null, null, null, null, null).result()).isEqualTo("NO_LOCATION");
        assertThat(photo("IN", jpeg(), null, null, null, LAT, LNG, 400.0).result()).isEqualTo("LOW_ACCURACY");
        assertThat(storage.files).isEmpty();
        assertThat(today(kim)).isNull();
        assertThat(checks.findAll()).hasSize(7);
        // 30분 전·5분 뒤 경계는 통과한다
        assertThat(photo("IN", jpeg(), LAT, LNG, "2026-12-01T08:33:00", null, null, null).result())
                .isEqualTo("CHECK_IN");
    }

    // 센터 좌표가 없으면 SITE_NOT_SET
    @Test
    void photoNeedsCenter() {
        asDriver(otherMember());
        assertThat(photo("IN", jpeg(), 35.0, 128.0, null, null, null, null).result()).isNotEqualTo("CHECK_IN");
        Company noSite = companyRepository.save(Company.of("좌표없음", "주소", null));
        Member m = LabTestFixtures.member(em, noSite, "무좌표", Member.Role.CAREGIVER, Member.MemberStatus.ACTIVE);
        asDriver(m);
        assertThat(photo("IN", jpeg(), 35.0, 128.0, null, null, null, null).result()).isEqualTo("SITE_NOT_SET");
        assertThat(storage.files).isEmpty();
    }

    private Member otherMember() {
        return LabTestFixtures.member(em, other, "타기관", Member.Role.CAREGIVER, Member.MemberStatus.ACTIVE);
    }

    // ───────── FREE ─────────

    private void designate(Member... members) {
        access.companyId = forest.getId();
        admin.updateSettings(new SettingsInput(null, null, null, null, null, null, null, null,
                java.util.Arrays.stream(members).map(Member::getId).toList()));
        asDriver(kim);
    }

    // 지정된 사람만 위치 없이 출근하고, 위치는 참고로만 남는다
    @Test
    void freeOnlyForDesignated() {
        designate(lee);
        assertThat(check("FREE", "IN", null, null, null).result()).isEqualTo("NOT_EXEMPT");
        assertThat(today(kim)).isNull();
        assertThat(drive.me(null).methods().free()).isFalse();

        asDriver(lee);
        assertThat(drive.me(null).methods().free()).isTrue();
        CheckResult r = check("FREE", "IN", LAT + 5, LNG, 9999.0); // 이상한 위치도 판정하지 않는다
        assertThat(r.result()).isEqualTo("CHECK_IN");
        assertThat(r.detail()).isEqualTo("송영 담당 · 위치 확인 안 함");
        assertThat(today(lee).getCheckInMethod()).isEqualTo("T_FREE");
    }

    // ───────── VEHICLE_QR ─────────

    // 차량 QR을 센터 구역 안에서 찍으면 T_CAR 출근, 다른 기관 토큰·비활성 차량·모르는 토큰은 BAD_QR
    @Test
    void vehicleQrRules() {
        LabTransportVehicle car = vehicle(forest, "12가3456", true);
        LabTransportVehicle old = vehicle(forest, "99하9999", true);
        LabTransportVehicle foreign = vehicle(other, "34나5678", true);
        String token = tokenOf(forest.getId(), car.getId());
        String oldToken = tokenOf(forest.getId(), old.getId());
        String foreignToken = tokenOf(other.getId(), foreign.getId());
        old.fill("99하9999", "카니발", null, null, null, null, true, false, null); // 비활성

        assertThat(drive.check(new CheckInput("VEHICLE_QR", "IN", LAT + 0.04, LNG, 20.0, foreignToken, null)).result())
                .isEqualTo("BAD_QR");
        assertThat(drive.check(new CheckInput("VEHICLE_QR", "IN", LAT, LNG, 20.0, oldToken, null)).result())
                .isEqualTo("BAD_QR");
        assertThat(drive.check(new CheckInput("VEHICLE_QR", "IN", LAT, LNG, 20.0, "nope", null)).result())
                .isEqualTo("BAD_QR");
        assertThat(drive.check(new CheckInput("VEHICLE_QR", "IN", LAT + 0.2, LNG, 20.0, token, null)).result())
                .isEqualTo("OUT_OF_AREA");
        assertThat(today(kim)).isNull();

        CheckResult r = drive.check(new CheckInput("VEHICLE_QR", "IN", LAT + 0.04, LNG, 20.0,
                "https://carev.kr/drive?v=" + token, null)); // 주소째 와도 토큰을 꺼낸다
        assertThat(r.result()).isEqualTo("CHECK_IN");
        assertThat(r.detail()).startsWith("12가3456 · 센터에서 4.").endsWith("km");
        assertThat(today(kim).getCheckInMethod()).isEqualTo("T_CAR");
        assertThat(lastCheck().getVehicleId()).isEqualTo(car.getId());
    }

    // ───────── 꺼진 방식 ─────────

    // 꺼 둔 방식은 OFF
    @Test
    void disabledMethodIsOff() {
        access.companyId = forest.getId();
        admin.updateSettings(new SettingsInput(false, false, false, false, null, null, null, null, null));
        asDriver(kim);
        for (String m : List.of("HOME", "PHOTO", "FREE", "VEHICLE_QR")) {
            assertThat(check(m, "IN", LAT, LNG, 10.0).result()).as(m).isEqualTo("OFF");
        }
        assertThat(today(kim)).isNull();
        DriveMe me = drive.me(null);
        assertThat(me.methods().home()).isFalse();
        assertThat(me.methods().trip()).isTrue();
    }

    // ───────── TRIP ─────────

    private TripStartInput start(String direction, Long vehicleId, boolean checkIn) {
        return new TripStartInput(direction, vehicleId, LAT, LNG, 15.0, checkIn);
    }

    private static PointInput pt(double lat, double lng, Double acc, long at) {
        return new PointInput(lat, lng, acc, at);
    }

    // 출발이 출근(T_TRIP)이 되고, 끝이 퇴근이 된다
    @Test
    void tripStartAndEndWriteAttendance() {
        TripResponse started = drive.startTrip(start("PICKUP", null, true));
        assertThat(started.attendance().result()).isEqualTo("CHECK_IN");
        assertThat(started.trip().active()).isTrue();
        assertThat(today(kim).getCheckInMethod()).isEqualTo("T_TRIP");
        assertThat(today(kim).getCheckInDistanceM()).isNull();
        assertThat(lastCheck().getTripId()).isEqualTo(started.trip().id());
        assertThat(lastCheck().getDetail()).isEqualTo("등원 송영 출발 09:03");

        at(10, 20);
        TripResponse ended = drive.endTrip(started.trip().id(), new TripEndInput(LAT + 0.01, LNG, 12.0, true));
        assertThat(ended.attendance().result()).isEqualTo("CHECK_OUT");
        assertThat(ended.trip().active()).isFalse();
        assertThat(ended.trip().endedAt()).isEqualTo("10:20");
        assertThat(today(kim).getCheckOutMethod()).isEqualTo("T_TRIP");
        assertThat(ended.trip().distanceM()).isBetween(1100, 1120); // 시작→끝 약 1.1km
    }

    // 출근을 함께 누르지 않았거나 운행=출퇴근을 끄면 출퇴근은 건드리지 않는다
    @Test
    void tripWithoutAttendanceLeavesAttendanceAlone() {
        TripResponse noCheck = drive.startTrip(start("PICKUP", null, false));
        assertThat(noCheck.attendance()).isNull();
        assertThat(today(kim)).isNull();
        assertThat(lastCheck().getResult()).isEqualTo("TRIP_START");

        access.companyId = forest.getId();
        admin.updateSettings(new SettingsInput(null, null, null, null, null, null, null, false, null));
        asDriver(kim);
        assertThat(drive.startTrip(start("DROPOFF", null, true)).attendance()).isNull();
        assertThat(today(kim)).isNull();
    }

    // 이미 출근했으면 출발 때 ALREADY_IN
    @Test
    void tripStartAfterCheckInIsAlreadyIn() {
        designate(kim);
        check("FREE", "IN", null, null, null);
        TripResponse r = drive.startTrip(start("PICKUP", null, true));
        assertThat(r.attendance().result()).isEqualTo("ALREADY_IN");
        assertThat(today(kim).getCheckInMethod()).isEqualTo("T_FREE");
    }

    // 끝내지 않고 새로 출발하면 이전 운행은 마지막 점 시각에 끝난다
    @Test
    void newTripAutoEndsPreviousActiveTrip() {
        TripResponse first = drive.startTrip(start("PICKUP", null, false));
        long t = Instant.parse("2026-12-01T00:30:00Z").toEpochMilli(); // 09:30 KST
        drive.addPoints(first.trip().id(), new PointsInput(List.of(pt(LAT, LNG, 10.0, t))));
        at(11, 0);
        TripResponse second = drive.startTrip(start("DROPOFF", null, false));
        LabTransportTrip old = trips.findById(first.trip().id()).orElseThrow();
        assertThat(old.isActive()).isFalse();
        assertThat(old.getEndedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 9, 30));
        assertThat(trips.findByMemberIdAndStatusOrderByStartedAtDesc(kim.getId(), "ACTIVE"))
                .extracting(LabTransportTrip::getId).containsExactly(second.trip().id());
    }

    // 점 거르기: 정확도 100 초과는 버리고, 한 번에 200개까지, 끝난 운행의 점은 무시, 남의 운행은 403
    @Test
    void pointFiltering() {
        TripResponse trip = drive.startTrip(start("PICKUP", null, false));
        Long id = trip.trip().id();
        long t = Instant.parse("2026-12-01T00:10:00Z").toEpochMilli();
        PointsResult r = drive.addPoints(id, new PointsInput(List.of(
                pt(LAT, LNG, 10.0, t), pt(LAT + 0.001, LNG, 100.0, t + 1000), pt(LAT + 0.002, LNG, 100.5, t + 2000),
                pt(999, LNG, 10.0, t + 3000))));
        assertThat(r.accepted()).isEqualTo(2);
        assertThat(points.findByTripIdOrderByRecordedAtAscIdAsc(id)).hasSize(2);

        List<PointInput> many = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            many.add(pt(LAT, LNG, 10.0, t + 10_000L + i));
        }
        assertThat(drive.addPoints(id, new PointsInput(many)).accepted()).isEqualTo(200);

        asDriver(lee);
        assertRejected(() -> drive.addPoints(id, new PointsInput(List.of(pt(LAT, LNG, 10.0, t)))),
                HttpStatus.FORBIDDEN, "내 운행이 아니에요");

        asDriver(kim);
        drive.endTrip(id, new TripEndInput(null, null, null, false));
        assertThat(drive.addPoints(id, new PointsInput(List.of(pt(LAT, LNG, 10.0, t)))).accepted()).isZero();
        assertThat(points.findByTripIdOrderByRecordedAtAscIdAsc(id)).hasSize(202);
    }

    // 정류에서 댁 배우기: 댁이 없고 정확도 100 이하면 그 자리를 댁으로 저장(TRIP), 이미 있으면 그대로
    @Test
    void stopLearnsHome() {
        Long id = drive.startTrip(start("PICKUP", null, false)).trip().id();
        StopResult poor = drive.addStop(id, new StopInput(hong.getId(), "BOARD", LAT + 0.01, LNG, 101.0));
        assertThat(poor.homeLearned()).isFalse();
        assertThat(homes.findByCompanyIdAndElderlyId(forest.getId(), hong.getId())).isEmpty();

        StopResult good = drive.addStop(id, new StopInput(hong.getId(), "BOARD", LAT + 0.01, LNG, 20.0));
        assertThat(good.homeLearned()).isTrue();
        assertThat(good.stop().elderlyName()).isEqualTo("홍어르신");
        var home = homes.findByCompanyIdAndElderlyId(forest.getId(), hong.getId()).orElseThrow();
        assertThat(home.getSource()).isEqualTo("TRIP");
        assertThat(home.getSetByName()).isEqualTo("김기사");

        StopResult again = drive.addStop(id, new StopInput(hong.getId(), "BOARD", LAT + 0.02, LNG, 5.0));
        assertThat(again.homeLearned()).isFalse();
        assertThat(homes.findByCompanyIdAndElderlyId(forest.getId(), hong.getId()).orElseThrow().getLatitude())
                .isEqualTo(LAT + 0.01);

        // 등원에서 내림은 안 된다
        assertRejected(() -> drive.addStop(id, new StopInput(park.getId(), "ALIGHT", null, null, null)),
                HttpStatus.BAD_REQUEST, "등원 운행에서는 태움만, 하원 운행에서는 내림만 기록할 수 있어요");
        // 되돌리기
        drive.deleteStop(id, good.stop().id());
        assertThat(drive.me(null).activeStops()).hasSize(2);
        // 끝난 운행은 지울 수 없다
        drive.endTrip(id, new TripEndInput(null, null, null, false));
        assertRejected(() -> drive.deleteStop(id, again.stop().id()), HttpStatus.CONFLICT, "이미 끝난 운행이에요");
    }

    // 다른 기관 어르신은 정류에 쓸 수 없다(없는 것과 같은 404)
    @Test
    void stopRejectsOtherCompanyElder() {
        Elderly foreignElder = LabTestFixtures.elder(em, other, "타기관어르신");
        Long id = drive.startTrip(start("PICKUP", null, false)).trip().id();
        assertRejected(() -> drive.addStop(id, new StopInput(foreignElder.getId(), "BOARD", LAT, LNG, 10.0)),
                HttpStatus.NOT_FOUND, "어르신을 찾을 수 없습니다");
    }

    // 운행 상세: 점·정류가 시각순으로, 거리는 점들을 이은 합
    @Test
    void tripDetailAndDistance() {
        Long id = drive.startTrip(start("DROPOFF", null, false)).trip().id();
        long t = Instant.parse("2026-12-01T00:10:00Z").toEpochMilli();
        drive.addPoints(id, new PointsInput(List.of(pt(LAT + 0.01, LNG, 10.0, t), pt(LAT + 0.02, LNG, 10.0, t + 60_000))));
        drive.addStop(id, new StopInput(park.getId(), "ALIGHT", LAT + 0.02, LNG, 10.0));
        access.companyId = forest.getId();
        TripDetail d = admin.tripDetail(id);
        assertThat(d.points()).hasSize(2);
        assertThat(d.points().get(0).get(2)).isEqualTo("09:10:00");
        assertThat(d.stops()).extracting(StopRow::elderlyName).containsExactly("박어르신");
        assertThat(d.distanceM()).isBetween(2220, 2240); // 시작(센터)→+0.01→+0.02 ≈ 2.2km
        assertThat(d.start()).containsExactly(LAT, LNG);
        asDriver(otherMember());
        access.companyId = other.getId();
        assertRejected(() -> admin.tripDetail(id), HttpStatus.NOT_FOUND, "운행을 찾을 수 없습니다");
    }

    // ───────── 댁 등록 · 설정 · 관리자 화면 ─────────

    // 기사의 댁 등록: 정확도 100 초과는 400, 이미 등록돼 있으면 409
    @Test
    void driverHomeRegistration() {
        assertRejected(() -> drive.registerHome(new DriveHomeInput(hong.getId(), LAT, LNG, 101.0)),
                HttpStatus.BAD_REQUEST, "위치가 정확하지 않아요. 밖으로 나가서 다시 눌러 주세요");
        HomeRow row = drive.registerHome(new DriveHomeInput(hong.getId(), LAT, LNG, 100.0));
        assertThat(row.registered()).isTrue();
        assertThat(row.source()).isEqualTo("DRIVER");
        assertThat(row.setByName()).isEqualTo("김기사");
        assertRejected(() -> drive.registerHome(new DriveHomeInput(hong.getId(), LAT, LNG, 10.0)),
                HttpStatus.CONFLICT, "이미 등록된 댁이에요. 바꾸려면 관리자에게 말씀해 주세요");
    }

    // 설정 값 검증: 반경 {100,150,200,300}, km {3,5,10,20,30}, 송영 담당은 우리 기관 직원만
    @Test
    void settingsValidation() {
        access.companyId = forest.getId();
        assertRejected(() -> admin.updateSettings(new SettingsInput(null, null, null, null, null, 120, null, null, null)),
                HttpStatus.BAD_REQUEST, "어르신 댁 반경은 100·150·200·300m 중에서 골라 주세요");
        assertRejected(() -> admin.updateSettings(new SettingsInput(null, null, null, null, null, null, 7, null, null)),
                HttpStatus.BAD_REQUEST, "송영 구역은 3·5·10·20·30km 중에서 골라 주세요");
        Member foreign = otherMember();
        assertRejected(() -> admin.updateSettings(new SettingsInput(null, null, null, null, null, null, null, null,
                List.of(foreign.getId()))), HttpStatus.BAD_REQUEST, "송영 담당은 우리 기관 직원만 고를 수 있어요");

        Settings s = admin.updateSettings(new SettingsInput(true, false, true, true, true, 300, 30, true,
                List.of(kim.getId(), kim.getId(), lee.getId())));
        assertThat(s.homeRadiusM()).isEqualTo(300);
        assertThat(s.areaKm()).isEqualTo(30);
        assertThat(s.photoOn()).isFalse();
        assertThat(s.freeMemberIds()).containsExactly(kim.getId(), lee.getId());
        assertThat(s.members()).extracting(MemberLite::name).contains("김기사", "이기사");
        assertThat(s.driveUrl()).isEqualTo("https://carev.kr/drive");
        assertThat(s.driveQrSvg()).contains("<svg");
        assertThat(s.center()).isNotNull();
        assertThat(s.elderCount()).isEqualTo(2);
        assertThat(s.updatedByName()).isEqualTo("숲속 관리자");
    }

    // 기본값
    @Test
    void settingsDefaults() {
        access.companyId = forest.getId();
        Settings s = admin.getSettings();
        assertThat(s.homeRadiusM()).isEqualTo(150);
        assertThat(s.areaKm()).isEqualTo(10);
        assertThat(s.homeOn() && s.photoOn() && s.freeOn() && s.vehicleQrOn() && s.tripOn()
                && s.tripAttendance()).isTrue();
        assertThat(s.freeMemberIds()).isEmpty();
        assertThat(s.homeCount()).isZero();
    }

    // 어르신 댁 목록은 기관 어르신 모두를 가나다순으로, 관리자가 찍고 지울 수 있다
    @Test
    void adminHomes() {
        access.companyId = forest.getId();
        HomeRow put = admin.putHome(hong.getId(), new HomeInput(LAT, LNG));
        assertThat(put.source()).isEqualTo("ADMIN");
        assertThat(admin.listHomes()).extracting(HomeRow::elderlyName).containsExactly("박어르신", "홍어르신");
        assertThat(admin.listHomes()).extracting(HomeRow::registered).containsExactly(false, true);
        assertRejected(() -> admin.putHome(hong.getId(), new HomeInput(91.0, LNG)), HttpStatus.BAD_REQUEST,
                "위도·경도를 올바르게 알려 주세요");
        admin.deleteHome(hong.getId());
        assertThat(admin.listHomes()).extracting(HomeRow::registered).containsExactly(false, false);
        Elderly foreignElder = LabTestFixtures.elder(em, other, "타기관어르신");
        assertRejected(() -> admin.putHome(foreignElder.getId(), new HomeInput(LAT, LNG)), HttpStatus.NOT_FOUND,
                "어르신을 찾을 수 없습니다");
    }

    // 차량 QR: 처음 부르면 32자 토큰이 만들어지고 그대로 유지되며, 다시 만들면 옛 토큰이 무효가 된다
    @Test
    void vehicleQrTokensAndReissue() {
        LabTransportVehicle car = vehicle(forest, "12가3456", true);
        vehicle(other, "34나5678", true);
        access.companyId = forest.getId();
        List<VehicleQr> first = admin.listVehicleQrs();
        assertThat(first).hasSize(1); // 다른 기관 차량은 보이지 않는다
        String url = first.get(0).url();
        assertThat(url).startsWith("https://carev.kr/drive?v=");
        assertThat(url.substring(url.indexOf("?v=") + 3)).hasSize(32);
        assertThat(admin.listVehicleQrs().get(0).url()).isEqualTo(url);
        assertThat(first.get(0).qrSvg()).contains("<svg");

        String oldToken = url.substring(url.indexOf("?v=") + 3);
        VehicleQr re = admin.reissueVehicleQr(car.getId());
        assertThat(re.url()).isNotEqualTo(url);
        asDriver(kim);
        assertThat(drive.me(oldToken).vehicleError()).isEqualTo("BAD_QR");
        assertThat(drive.me(re.url().substring(re.url().indexOf("?v=") + 3)).vehicle().vehicleNo())
                .isEqualTo("12가3456");
        access.companyId = other.getId();
        assertRejected(() -> admin.reissueVehicleQr(car.getId()), HttpStatus.NOT_FOUND, "차량을 찾을 수 없습니다");
    }

    // 하루 보기: 찍은 기록(실패 포함)은 시각 오름차순, 운행·등록된 댁이 함께 온다
    @Test
    void dayView() {
        putHome(hong, HOME_LAT, LNG);
        check("HOME", "IN", HOME_LAT + 0.004, LNG, 20.0); // 실패
        at(9, 10);
        check("HOME", "IN", HOME_LAT, LNG, 20.0); // 성공
        drive.startTrip(start("PICKUP", null, false));
        access.companyId = forest.getId();
        Day day = admin.day(null);
        assertThat(day.date()).isEqualTo("2026-12-01");
        assertThat(day.checks()).extracting(CheckRow::result).containsExactly("OUT_OF_RANGE", "CHECK_IN", "TRIP_START");
        assertThat(day.checks()).extracting(CheckRow::ok).containsExactly(false, true, true);
        assertThat(day.checks().get(0).memberName()).isEqualTo("김기사");
        assertThat(day.checks().get(0).at()).isEqualTo("09:03");
        assertThat(day.trips()).hasSize(1);
        assertThat(day.homes()).hasSize(1);
        assertThat(day.center()).isNotNull();
        assertThat(admin.day("2026-11-30").checks()).isEmpty();
        assertRejected(() -> admin.day("12/1"), HttpStatus.BAD_REQUEST, "날짜는 YYYY-MM-DD 형식으로 알려 주세요");
    }

    // 내 하루: 오늘 출퇴근·진행 중 운행·어르신 목록(댁 유무)·활성 차량
    @Test
    void driveMe() {
        vehicle(forest, "12가3456", true);
        vehicle(forest, "00가0000", false);
        putHome(hong, HOME_LAT, LNG);
        designate(kim);
        check("FREE", "IN", null, null, null);
        drive.startTrip(start("PICKUP", null, false));
        DriveMe me = drive.me(null);
        assertThat(me.name()).isEqualTo("김기사");
        assertThat(me.today()).isEqualTo("2026-12-01");
        assertThat(me.checkInTime()).isEqualTo("09:03");
        assertThat(me.checkInMethod()).isEqualTo("T_FREE");
        assertThat(me.checkOutTime()).isNull();
        assertThat(me.activeTrip()).isNotNull();
        assertThat(me.todayTrips()).hasSize(1);
        assertThat(me.elders()).extracting(ElderLite::name).containsExactly("박어르신", "홍어르신");
        assertThat(me.elders()).extracting(ElderLite::hasHome).containsExactly(false, true);
        assertThat(me.vehicles()).extracting(VehicleLite::vehicleNo).containsExactly("12가3456");
        assertThat(me.homeRadiusM()).isEqualTo(150);
    }

    // 직원이 아닌(관리자 전용) 계정은 기사 API를 쓸 수 없다 — 요청자 판정은 서비스가 직접 한다
    @Test
    void nonStaffCannotUseDriveApi() {
        access.driverMemberId = null;
        assertRejected(() -> drive.me(null), HttpStatus.FORBIDDEN, "직원 계정으로만 출퇴근을 기록할 수 있어요");
    }

    // 잘못된 방식·모드는 400
    @Test
    void invalidMethodOrMode() {
        assertRejected(() -> check("TRIP", "IN", null, null, null), HttpStatus.BAD_REQUEST, "출퇴근 방식을 알려 주세요");
        assertRejected(() -> check("HOME", "XX", null, null, null), HttpStatus.BAD_REQUEST,
                "출근인지 퇴근인지 알려 주세요");
    }
}
