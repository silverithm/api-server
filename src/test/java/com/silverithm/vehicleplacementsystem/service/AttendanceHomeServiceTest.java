package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.PiiEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.Daily;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.DailyRow;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.GeocodeAll;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HereInput;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeCheckRequest;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeCheckResponse;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeImport;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeImportRequest;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeImportResult;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeImportRow;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeInput;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeRow;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeSettings;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeSettingsInput;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.Homes;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.MyRecords;
import com.silverithm.vehicleplacementsystem.dto.Location;
import com.silverithm.vehicleplacementsystem.entity.AppUser;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.ElderHomeLocation;
import com.silverithm.vehicleplacementsystem.entity.Elderly;
import com.silverithm.vehicleplacementsystem.entity.EncryptedPiiConverter;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.UserRole;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.*;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

@DataJpaTest
@Import({QuerydslConfiguration.class, BillingKeyEncryptionConfig.class, PiiEncryptionConfig.class,
        EncryptedPiiConverter.class, TeamDirectory.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@TestPropertySource(properties = {
        "spring.profiles.active=test",
        "billing.encryption.key=dGVzdC1vbmx5LWtleS1mb3ItamVwYS1zbGljZS10ZXN0cw==",
        "pii.encryption.key=dGVzdC1vbmx5LXBpaS1rZXktZm9yLWpwYS1zbGljZS10ZXN0",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:atthome;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.properties.hibernate.show_sql=false",
        "logging.level.org.hibernate.SQL=WARN"
})
class AttendanceHomeServiceTest {

    // 센터(진주시 주약동)와 어르신 댁 두 곳 — 센터에서 1km쯤 떨어져 QR 반경과 겹치지 않는다
    private static final double LAT = 35.1709043;
    private static final double LNG = 128.0820769;
    private static final double SOON_LAT = 35.1799;   // 김순자 댁
    private static final double SOON_LNG = 128.0820;
    private static final double YOUNG_LAT = 35.1830;  // 이영자 댁 (김순자 댁에서 북쪽 약 345m)
    private static final double YOUNG_LNG = 128.0820;
    // 2026-12-07(월) 08:12 KST
    private static final Instant MORNING = LocalDateTime.of(2026, 12, 7, 8, 12).atZone(AttendanceQrService.SEOUL)
            .toInstant();

    @Autowired AttendanceSiteRepository siteRepository;
    @Autowired AttendanceScanLogRepository scanLogRepository;
    @Autowired EmployeeAttendanceRepository attendanceRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired VacationRequestRepository vacationRequestRepository;
    @Autowired TeamDirectory teamDirectory;
    @Autowired UserRepository userRepository;
    @Autowired ElderRepository elderRepository;
    @Autowired ElderHomeLocationRepository homeRepository;

    WorkTaskAccess access = mock(WorkTaskAccess.class);
    KakaoLocalClient kakao = mock(KakaoLocalClient.class);
    AttendanceQrService qr;
    AttendanceHomeService service;
    Company company;
    Company other;
    Member driver;
    Member nurse;
    AppUser boss;
    Elderly soon;
    Elderly young;
    Elderly mal;

    @BeforeEach
    void setUp() {
        company = companyRepository.save(Company.of("숲속", "진주시 주약동 721", new Location(LAT, LNG)));
        other = companyRepository.save(Company.of("다른곳", "서울", new Location(37.5, 127.0)));
        driver = member("박기사", "운전원", company);
        nurse = member("이간호", "간호사", company);
        boss = adminUser("김원장", "시설장", company);
        soon = elder("김순자", "경남 진주시 주약동 1", company);
        young = elder("이영자", null, company);
        mal = elder("박말순", "경남 진주시 강남동 2", company);
        qr = new AttendanceQrService(siteRepository, scanLogRepository, attendanceRepository, memberRepository,
                companyRepository, vacationRequestRepository, access, teamDirectory, userRepository, elderRepository);
        qr.useClock(Clock.fixed(MORNING, AttendanceQrService.SEOUL));
        service = new AttendanceHomeService(qr, siteRepository, homeRepository, elderRepository, kakao);
        when(kakao.ready()).thenReturn(true);
        asBoss();
        qr.siteOf(company);
        homeRepository.save(new ElderHomeLocation(soon.getId(), company.getId())
                .place(SOON_LAT, SOON_LNG, ElderHomeLocation.MAP, "김원장", LocalDateTime.now()));
        homeRepository.save(new ElderHomeLocation(young.getId(), company.getId())
                .place(YOUNG_LAT, YOUNG_LNG, ElderHomeLocation.DRIVER, "박기사", LocalDateTime.now()));
    }

    private Member member(String name, String position, Company c) {
        Member m = Member.builder().name(name).username(name + c.getId()).password("pw")
                .email(name + c.getId() + "@t.test").role(Member.Role.CAREGIVER).status(Member.MemberStatus.ACTIVE)
                .position(position).company(c).build();
        ReflectionTestUtils.setField(m, "createdAt", LocalDateTime.now());
        return memberRepository.save(m);
    }

    private AppUser adminUser(String name, String position, Company c) {
        AppUser u = new AppUser(name, name + c.getId() + "@a.test", "pw", UserRole.ROLE_ADMIN, null, c,
                "ck-" + name + c.getId());
        ReflectionTestUtils.setField(u, "position", position);
        return userRepository.save(u);
    }

    private Elderly elder(String name, String address, Company c) {
        Elderly e = address == null ? new Elderly(name, false, c) : new Elderly(name, address, null, false, c);
        return elderRepository.save(e);
    }

    private void asMember(Member m) {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller(String.valueOf(m.getId()), m.getName(),
                m.getCompany(), false));
    }

    private void asBoss() {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_" + boss.getId(), boss.getUsername(),
                company, true));
    }

    private void turnOn() {
        asBoss();
        service.updateSettings(new HomeSettingsInput(true, 150, true));
    }

    private HomeCheckResponse check(String mode, double lat, double lng, double accuracy) {
        return service.homeCheck(new HomeCheckRequest(lat, lng, accuracy, mode));
    }

    private static int status(Throwable t) {
        return ((CustomException) t).getHttpStatus().value();
    }

    @Test
    @DisplayName("기본은 꺼져 있다 — NOT_ALLOWED, 기록 없음")
    void offByDefault() {
        asBoss();
        HomeSettings s = service.settings();
        assertThat(s.homeCheckOn()).isFalse();
        assertThat(s.homeRadiusM()).isEqualTo(150);
        assertThat(s.homeRegisterOn()).isFalse(); // 댁 앞 등록은 기본 꺼짐 — 위치는 주소로 넣는다

        asMember(driver);
        HomeCheckResponse r = check("AUTO", SOON_LAT, SOON_LNG, 10);
        assertThat(r.result()).isEqualTo("NOT_ALLOWED");
        assertThat(attendanceRepository.count()).isZero();
        assertThat(qr.myRecords("2026-12").ways().home()).isFalse();
    }

    @Test
    @DisplayName("켜면 모든 직원이 쓴다 — 송영 담당 지정 없이(12/7)")
    void openToEveryone() {
        turnOn();
        for (Member m : List.of(driver, nurse)) {
            asMember(m);
            MyRecords mine = qr.myRecords("2026-12");
            assertThat(mine.ways().home()).isTrue();
            assertThat(mine.ways().homeRadiusM()).isEqualTo(150);
            assertThat(mine.ways().homeRegister()).isTrue();
        }
        asMember(nurse);
        assertThat(check("AUTO", SOON_LAT, SOON_LNG, 10).result()).isEqualTo("CHECK_IN");
        asBoss();
        service.updateSettings(new HomeSettingsInput(false, null, null));
        asMember(nurse);
        assertThat(qr.myRecords("2026-12").ways().home()).isFalse();
    }

    @Test
    @DisplayName("센터 안에서 누르면 AT_CENTER — 기록 없음, 센터 자리는 댁으로 등록 못 함, 반경 안 댁이 있으면 그대로 출근")
    void atCenter() {
        turnOn();
        asMember(nurse);
        HomeCheckResponse r = check("AUTO", LAT + 0.0002, LNG, 10); // 센터에서 약 22m, 가장 가까운 댁은 약 1km
        assertThat(r.result()).isEqualTo("AT_CENTER");
        assertThat(r.canRegister()).isFalse();
        assertThat(attendanceRepository.count()).isZero();
        asBoss();
        assertThat(qr.daily("2026-12-07").rejected()).isEmpty(); // 실패 목록에는 안 나온다
        asMember(nurse);
        assertThatThrownBy(() -> service.registerHere(mal.getId(), new HereInput(LAT, LNG, 8.0)))
                .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST.value()))
                .hasMessageContaining("센터 안");
        // 센터 바로 옆 어르신 댁(약 55m)이면 센터 반경 안이어도 그 댁 출근
        homeRepository.save(new ElderHomeLocation(mal.getId(), company.getId())
                .place(LAT + 0.0005, LNG, ElderHomeLocation.MAP, "김원장", LocalDateTime.now()));
        HomeCheckResponse near = check("AUTO", LAT, LNG, 10);
        assertThat(near.result()).isEqualTo("CHECK_IN");
        assertThat(near.elderName()).isEqualTo("박말순");
    }

    @Test
    @DisplayName("가장 가까운 댁 150m 안이면 출근 — 방식 HOME, 어르신·거리가 남는다")
    void checkInNearHome() {
        turnOn();
        asMember(driver);
        HomeCheckResponse r = check("AUTO", SOON_LAT + 0.0004, SOON_LNG, 12); // 약 44m
        assertThat(r.result()).isEqualTo("CHECK_IN");
        assertThat(r.time()).isEqualTo("08:12");
        assertThat(r.elderlyId()).isEqualTo(soon.getId());
        assertThat(r.elderName()).isEqualTo("김순자");
        assertThat(r.place()).isEqualTo("김순자 어르신 댁");
        assertThat(r.distanceM()).isBetween(43, 46);
        assertThat(r.radiusM()).isEqualTo(150);
        assertThat(r.checkInTime()).isEqualTo("08:12");
        assertThat(r.canRegister()).isTrue(); // 박말순 님은 아직 위치가 없다

        var row = attendanceRepository.findByMemberIdAndDate(driver.getId(), LocalDate.of(2026, 12, 7)).orElseThrow();
        assertThat(row.getCheckInMethod()).isEqualTo("HOME");
        assertThat(row.getCheckInElderlyId()).isEqualTo(soon.getId());
        assertThat(row.getCheckInDistanceM()).isEqualTo(r.distanceM());

        MyRecords mine = qr.myRecords("2026-12");
        assertThat(mine.today().checkInMethod()).isEqualTo("HOME");
        assertThat(mine.today().checkInPlace()).isEqualTo("김순자 어르신 댁");
        assertThat(mine.today().checkInElderName()).isEqualTo("김순자");
        assertThat(mine.records().get(0).checkInPlace()).isEqualTo("김순자 어르신 댁");
    }

    @Test
    @DisplayName("출근 뒤 AUTO는 되묻고, CHECK_OUT은 다른 댁에서 퇴근으로 남는다")
    void checkOutAtAnotherHome() {
        turnOn();
        asMember(driver);
        check("AUTO", SOON_LAT, SOON_LNG, 10);
        qr.useClock(Clock.fixed(MORNING.plusSeconds(3600 * 9), AttendanceQrService.SEOUL));
        HomeCheckResponse ask = check("AUTO", YOUNG_LAT, YOUNG_LNG, 10);
        assertThat(ask.result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        assertThat(ask.checkOutTime()).isNull();
        HomeCheckResponse out = check("CHECK_OUT", YOUNG_LAT, YOUNG_LNG, 10);
        assertThat(out.result()).isEqualTo("CHECK_OUT");
        assertThat(out.elderName()).isEqualTo("이영자");
        assertThat(out.checkInTime()).isEqualTo("08:12");
        assertThat(out.checkOutTime()).isEqualTo("17:12");
        var row = attendanceRepository.findByMemberIdAndDate(driver.getId(), LocalDate.of(2026, 12, 7)).orElseThrow();
        assertThat(row.getCheckOutMethod()).isEqualTo("HOME");
        assertThat(row.getCheckOutElderlyId()).isEqualTo(young.getId());
    }

    @Test
    @DisplayName("반경 밖이면 OUT_OF_RANGE — 가장 가까운 분과 거리, 기록 없이 시도만")
    void outOfRange() {
        turnOn();
        asMember(driver);
        HomeCheckResponse r = check("AUTO", SOON_LAT - 0.003, SOON_LNG, 10); // 김순자 댁 남쪽 약 333m
        assertThat(r.result()).isEqualTo("OUT_OF_RANGE");
        assertThat(r.elderName()).isEqualTo("김순자");
        assertThat(r.place()).isEqualTo("김순자 어르신 댁");
        assertThat(r.distanceM()).isBetween(320, 345);
        assertThat(r.elderLatitude()).isEqualTo(SOON_LAT); // 앱이 지도에 가장 가까운 댁을 그린다
        assertThat(r.elderLongitude()).isEqualTo(SOON_LNG);
        assertThat(attendanceRepository.count()).isZero();
        assertThat(scanLogRepository.findAll()).singleElement().satisfies(l -> {
            assertThat(l.getMethod()).isEqualTo("HOME");
            assertThat(l.getElderlyId()).isEqualTo(soon.getId());
            assertThat(l.getResult()).isEqualTo("OUT_OF_RANGE");
        });

        asBoss();
        Daily d = qr.daily("2026-12-07");
        assertThat(d.rejected()).singleElement().satisfies(x -> {
            assertThat(x.memberName()).isEqualTo("박기사");
            assertThat(x.method()).isEqualTo("HOME");
            assertThat(x.elderName()).isEqualTo("김순자");
            assertThat(x.place()).isEqualTo("김순자 어르신 댁");
            assertThat(x.personId()).isEqualTo(String.valueOf(driver.getId()));
        });
    }

    @Test
    @DisplayName("반경 경계 — 150m는 통과, 넘으면 거절. 반경을 바꾸면 따른다")
    void radiusBoundary() {
        turnOn();
        asMember(driver);
        assertThat(check("AUTO", SOON_LAT - 0.00134, SOON_LNG, 10).result()).isEqualTo("CHECK_IN"); // 약 149m
        qr.useClock(Clock.fixed(MORNING.plusSeconds(86400), AttendanceQrService.SEOUL));
        assertThat(check("AUTO", SOON_LAT - 0.0014, SOON_LNG, 10).result()).isEqualTo("OUT_OF_RANGE"); // 약 156m
        asBoss();
        service.updateSettings(new HomeSettingsInput(null, 200, null));
        asMember(driver);
        assertThat(check("AUTO", SOON_LAT - 0.0014, SOON_LNG, 10).result()).isEqualTo("CHECK_IN");
    }

    @Test
    @DisplayName("정확도 150m 초과는 LOW_ACCURACY, 위치 있는 댁이 없으면 NO_HOMES")
    void lowAccuracyAndNoHomes() {
        turnOn();
        asMember(driver);
        assertThat(check("AUTO", SOON_LAT, SOON_LNG, 151).result()).isEqualTo("LOW_ACCURACY");
        homeRepository.deleteAll();
        HomeCheckResponse none = check("AUTO", SOON_LAT, SOON_LNG, 10);
        assertThat(none.result()).isEqualTo("NO_HOMES");
        assertThat(none.canRegister()).isTrue();
        assertThat(attendanceRepository.count()).isZero();
    }

    @Test
    @DisplayName("관리자 계정도 어르신 댁에서 출퇴근한다")
    void adminAtHome() {
        turnOn();
        asBoss();
        assertThat(qr.myRecords("2026-12").ways().home()).isTrue();
        HomeCheckResponse r = check("AUTO", SOON_LAT, SOON_LNG, 10);
        assertThat(r.result()).isEqualTo("CHECK_IN");
        var row = attendanceRepository.findByAdminUserIdAndDate(boss.getId(), LocalDate.of(2026, 12, 7)).orElseThrow();
        assertThat(row.getCheckInMethod()).isEqualTo("HOME");

        Daily d = qr.daily("2026-12-07");
        DailyRow bossRow = d.rows().get(0);
        assertThat(bossRow.admin()).isTrue();
        assertThat(bossRow.checkInPlace()).isEqualTo("김순자 어르신 댁");
        assertThat(bossRow.checkInElderName()).isEqualTo("김순자");
    }

    @Test
    @DisplayName("설정 — 반경은 100·150·200·300만, 안 보낸 값은 그대로, 관리자만")
    void settingsValidation() {
        asBoss();
        assertThatThrownBy(() -> service.updateSettings(new HomeSettingsInput(true, 120, true)))
                .isInstanceOf(CustomException.class);
        HomeSettings s = service.updateSettings(new HomeSettingsInput(true, 300, false));
        assertThat(s.homeCheckOn()).isTrue();
        assertThat(s.homeRadiusM()).isEqualTo(300);
        assertThat(s.homeRegisterOn()).isFalse();
        HomeSettings kept = service.updateSettings(new HomeSettingsInput(false, null, null));
        assertThat(kept.homeCheckOn()).isFalse();
        assertThat(kept.homeRadiusM()).isEqualTo(300);
        assertThat(kept.homeRegisterOn()).isFalse();
        asMember(driver);
        assertThatThrownBy(() -> service.settings()).isInstanceOf(CustomException.class);
        assertThatThrownBy(() -> service.homes()).isInstanceOf(CustomException.class);
    }

    @Test
    @DisplayName("직원이 댁 앞에서 등록 — 위치 없는 분만, 정확도 50m 이하만, 한 번만")
    void registerHere() {
        turnOn();
        asMember(driver);
        assertThat(service.unregistered()).extracting("name").containsExactly("박말순");
        assertThatThrownBy(() -> service.registerHere(mal.getId(), new HereInput(35.19, 128.09, 60.0)))
                .isInstanceOf(CustomException.class);
        HomeRow row = service.registerHere(mal.getId(), new HereInput(35.19, 128.09, 8.0));
        assertThat(row.source()).isEqualTo("DRIVER");
        assertThat(row.setBy()).isEqualTo("박기사");
        assertThat(service.unregistered()).isEmpty();
        assertThatThrownBy(() -> service.registerHere(mal.getId(), new HereInput(35.19, 128.09, 8.0)))
                .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.CONFLICT.value()));
        assertThatThrownBy(() -> service.registerHere(soon.getId(), new HereInput(35.19, 128.09, 8.0)))
                .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.CONFLICT.value()));
        // 등록 뒤 바로 그 댁에서 출근이 된다
        assertThat(check("AUTO", 35.19, 128.09, 8).elderName()).isEqualTo("박말순");

        // 다른 직원도 볼 수 있다(지정 없음), 등록이 꺼져 있으면 못 한다
        asMember(nurse);
        assertThat(service.unregistered()).isEmpty();
        asBoss();
        service.updateSettings(new HomeSettingsInput(true, 150, false));
        asMember(driver);
        assertThatThrownBy(() -> service.unregistered()).isInstanceOf(CustomException.class);
        // 다른 기관 어르신은 못 건드린다
        turnOn();
        Elderly foreign = elder("남어르신", null, other);
        asMember(driver);
        assertThatThrownBy(() -> service.registerHere(foreign.getId(), new HereInput(35.19, 128.09, 8.0)))
                .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND.value()));
    }

    @Test
    @DisplayName("관리자 어르신 댁 목록 — 위치 없는 분 먼저, 지도에서 정하기·지우기")
    void adminHomes() {
        asBoss();
        Homes h = service.homes();
        assertThat(h.total()).isEqualTo(3);
        assertThat(h.located()).isEqualTo(2);
        assertThat(h.radiusM()).isEqualTo(150);
        assertThat(h.rows()).extracting("name").containsExactly("박말순", "김순자", "이영자");
        assertThat(h.rows().get(0).latitude()).isNull();
        assertThat(h.rows().get(0).address()).isEqualTo("경남 진주시 강남동 2");
        assertThat(h.rows().get(2).source()).isEqualTo("DRIVER");

        when(kakao.reverse(35.2, 128.1)).thenReturn(Optional.of("경남 진주시 상대동 300"));
        HomeRow placed = service.placeHome(mal.getId(), new HomeInput(35.2, 128.1));
        assertThat(placed.source()).isEqualTo("MAP");
        assertThat(placed.setBy()).isEqualTo("김원장");
        assertThat(placed.placeAddress()).isEqualTo("경남 진주시 상대동 300"); // 지도에 찍은 자리의 주소
        HomeRow moved = service.placeHome(young.getId(), new HomeInput(35.21, 128.11));
        assertThat(moved.source()).isEqualTo("MAP");
        assertThat(moved.placeAddress()).isNull(); // 카카오가 답을 못 주면 비워 두고 뒤에서 채운다
        assertThat(service.homes().located()).isEqualTo(3);
        service.clearHome(soon.getId());
        assertThat(service.homes().located()).isEqualTo(2);
        assertThatThrownBy(() -> service.placeHome(mal.getId(), new HomeInput(91.0, 128.1)))
                .isInstanceOf(CustomException.class);
        Elderly foreign = elder("남어르신", null, other);
        assertThatThrownBy(() -> service.placeHome(foreign.getId(), new HomeInput(35.2, 128.1)))
                .isInstanceOf(CustomException.class);
    }

    @Test
    @DisplayName("주소가 생기거나 바뀌면 좌표를 다시 찾는다 — 그대로면 안 건드리고, 못 찾으면 옛 위치를 지운다")
    void addressSaved() {
        when(kakao.geocode("경남 진주시 강남동 2")).thenReturn(Optional.of(
                new KakaoLocalClient.Place("경남 진주시 강남동 2", "", 35.18, 128.09)));
        service.onAddressSaved(mal, null, "경남 진주시 강남동 2", null);
        ElderHomeLocation found = homeRepository.findById(mal.getId()).orElseThrow();
        assertThat(found.getSource()).isEqualTo("ADDRESS");
        assertThat(found.getLatitude()).isEqualTo(35.18);

        // 같은 주소(띄어쓰기만 다름)면 카카오를 부르지 않는다
        service.onAddressSaved(soon, "경남 진주시 주약동 1", "경남  진주시 주약동 1 ", null);
        verify(kakao, never()).geocode(eq("경남  진주시 주약동 1 "));
        assertThat(homeRepository.findById(soon.getId()).orElseThrow().getSource()).isEqualTo("MAP");

        // 이사 — 새 주소를 못 찾으면 옛 위치(지도에서 정한 것이어도)를 지운다
        when(kakao.geocode("어딘가 모를 곳")).thenReturn(Optional.empty());
        service.onAddressSaved(soon, "경남 진주시 주약동 1", "어딘가 모를 곳", null);
        assertThat(homeRepository.findById(soon.getId())).isEmpty();
    }

    @Test
    @DisplayName("주소로 한꺼번에 찾기 — 주소 있고 위치 없는 분만")
    void geocodeAll() {
        Elderly sun = elder("최선희", "찾을 수 없는 주소", company);
        when(kakao.geocode("경남 진주시 강남동 2")).thenReturn(Optional.of(
                new KakaoLocalClient.Place("경남 진주시 강남동 2", "", 35.18, 128.09)));
        when(kakao.geocode("찾을 수 없는 주소")).thenReturn(Optional.empty());
        asBoss();
        GeocodeAll r = service.geocodeAll();
        assertThat(r.found()).isEqualTo(1);   // 박말순
        assertThat(r.failed()).isEqualTo(1);  // 최선희
        assertThat(r.skipped()).isEqualTo(2); // 김순자(이미 있음)·이영자(주소 없음)
        assertThat(r.remaining()).isZero();
        assertThat(homeRepository.findById(sun.getId())).isEmpty();
        assertThat(homeRepository.findById(mal.getId()).orElseThrow().getSource()).isEqualTo("ADDRESS");
        // 주소로 찾은 자리는 어르신 주소가 있으니 자리 주소는 뒤에서(좌표→주소) 채운다 — 키워드로 찾으면 이름이 오기도 해서
        assertThat(homeRepository.findById(mal.getId()).orElseThrow().getPlaceAddress()).isNull();
    }

    @Test
    @DisplayName("자리 주소 채우기 — 비어 있는 곳만, 못 찾으면 ''로 두어 다시 묻지 않고, 카카오가 실패하면 그 차례는 멈춘다")
    void backfillPlaceAddresses() {
        // 카카오가 실패(빈 값) — 한 곳도 채우지 않고 멈춘다
        assertThat(service.backfillPlaceAddresses()).isZero();
        when(kakao.reverse(SOON_LAT, SOON_LNG)).thenReturn(Optional.of("경남 진주시 주약동 50"));
        when(kakao.reverse(YOUNG_LAT, YOUNG_LNG)).thenReturn(Optional.of(""));
        assertThat(service.backfillPlaceAddresses()).isEqualTo(2);
        assertThat(homeRepository.findById(soon.getId()).orElseThrow().getPlaceAddress()).isEqualTo("경남 진주시 주약동 50");
        assertThat(homeRepository.findById(young.getId()).orElseThrow().getPlaceAddress()).isEmpty();
        assertThat(service.backfillPlaceAddresses()).isZero(); // 이미 다 찾아봤다
        asBoss();
        assertThat(service.homes().rows()).filteredOn(r -> r.name().equals("이영자")).singleElement()
                .satisfies(r -> assertThat(r.placeAddress()).isNull());
        assertThat(service.homes().rows()).filteredOn(r -> r.name().equals("김순자")).singleElement()
                .satisfies(r -> assertThat(r.placeAddress()).isEqualTo("경남 진주시 주약동 50"));
        // 키가 없으면 아무것도 안 한다
        when(kakao.ready()).thenReturn(false);
        assertThat(service.backfillPlaceAddresses()).isZero();
    }

    @Test
    @DisplayName("주소 찾기 — 키가 없으면 503, 짧은 글자는 400")
    void addressSearch() {
        asBoss();
        when(kakao.search(anyString())).thenReturn(List.of(
                new KakaoLocalClient.Place("진주시청", "경남 진주시 동진로 155", 35.18, 128.10)));
        assertThat(service.addressSearch("진주시청")).singleElement()
                .satisfies(hit -> assertThat(hit.label()).isEqualTo("진주시청"));
        assertThatThrownBy(() -> service.addressSearch("진"))
                .satisfies(t -> assertThat(status(t)).isEqualTo(400));
        when(kakao.ready()).thenReturn(false);
        assertThatThrownBy(() -> service.addressSearch("진주시청"))
                .satisfies(t -> assertThat(status(t)).isEqualTo(503));
        asMember(driver);
        assertThatThrownBy(() -> service.addressSearch("진주시청")).isInstanceOf(CustomException.class);
    }

    // ───────────── 엑셀로 주소 넣기 (12/8) ─────────────

    private static final String MAL_ADDR = "경남 진주시 강남동 2";
    private static final String NEW_ADDR = "경남 진주시 상평동 10";

    private void kakaoKnows(String address, double lat, double lng) {
        when(kakao.geocode(address)).thenReturn(Optional.of(new KakaoLocalClient.Place(address + " (도로명)", "", lat,
                lng)));
    }

    private HomeImport importRows(boolean save, boolean overwrite, HomeImportRow... rows) {
        return service.importHomes(new HomeImportRequest(List.of(rows), save, overwrite));
    }

    private static HomeImportResult rowOf(HomeImport r, int row) {
        return r.rows().stream().filter(x -> x.row() == row).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("엑셀 미리보기 — 이름으로 찾고 결과 코드를 줄마다 준다, 아무것도 저장하지 않는다")
    void importPreview() {
        Elderly twinA = elder("정옥순", null, company);
        Elderly twinB = elder("정옥순", null, company);
        kakaoKnows(MAL_ADDR, 35.18, 128.09);
        kakaoKnows(NEW_ADDR, 35.19, 128.10);
        when(kakao.geocode("없는 주소 99")).thenReturn(Optional.empty());
        asBoss();
        HomeImport r = importRows(false, false,
                new HomeImportRow(2, "박 말순 어르신", "경남  진주시 강남동 2 "),   // OK (띄어쓰기·'어르신' 무시)
                new HomeImportRow(3, "홍길동", NEW_ADDR),                          // NO_ELDER
                new HomeImportRow(4, "정옥순", NEW_ADDR),                          // DUPLICATE_NAME
                new HomeImportRow(5, "이영자", ""),                                // NO_ADDRESS (위치는 있지만 주소 칸 비어 있음)
                new HomeImportRow(6, "김순자", NEW_ADDR),                          // ALREADY
                new HomeImportRow(7, "박말순", NEW_ADDR),                          // DUPLICATE_ROW
                new HomeImportRow(8, "최없음", "없는 주소 99"));                   // NO_ELDER
        assertThat(rowOf(r, 2).result()).isEqualTo("OK");
        assertThat(rowOf(r, 2).elderlyId()).isEqualTo(mal.getId());
        assertThat(rowOf(r, 2).elderName()).isEqualTo("박말순");
        assertThat(rowOf(r, 2).label()).isEqualTo(MAL_ADDR + " (도로명)");
        assertThat(rowOf(r, 2).latitude()).isEqualTo(35.18);
        assertThat(rowOf(r, 2).saved()).isFalse();
        assertThat(rowOf(r, 3).result()).isEqualTo("NO_ELDER");
        assertThat(rowOf(r, 4).result()).isEqualTo("DUPLICATE_NAME");
        assertThat(rowOf(r, 4).sameName()).isEqualTo(2);
        assertThat(rowOf(r, 5).result()).isEqualTo("NO_ADDRESS");
        assertThat(rowOf(r, 6).result()).isEqualTo("ALREADY");
        assertThat(rowOf(r, 7).result()).isEqualTo("DUPLICATE_ROW");
        assertThat(rowOf(r, 8).result()).isEqualTo("NO_ELDER");
        assertThat(r.save()).isFalse();
        assertThat(r.total()).isEqualTo(7);
        assertThat(r.ok()).isEqualTo(1);
        assertThat(r.skipped()).isEqualTo(2);
        assertThat(r.failed()).isEqualTo(4);
        assertThat(r.saved()).isZero();
        assertThat(homeRepository.findById(mal.getId())).isEmpty();
        assertThat(homeRepository.findById(twinA.getId())).isEmpty();
        assertThat(homeRepository.findById(twinB.getId())).isEmpty();
        // 같은 주소는 한 번만 묻는다 — 띄어쓰기를 정리한 주소로
        verify(kakao).geocode(MAL_ADDR);
    }

    @Test
    @DisplayName("엑셀 저장 — OK 줄만 ADDRESS로 저장하고, 비어 있는 어르신 주소를 채운다")
    void importSave() {
        kakaoKnows(NEW_ADDR, 35.19, 128.10);
        when(kakao.geocode("못 찾는 곳")).thenReturn(Optional.empty());
        asBoss();
        HomeImport r = importRows(true, false,
                new HomeImportRow(2, "이영자", NEW_ADDR),     // 위치 있음 → ALREADY
                new HomeImportRow(3, "박말순", "못 찾는 곳"),  // NOT_FOUND
                new HomeImportRow(4, "김순자", NEW_ADDR));    // ALREADY
        assertThat(r.saved()).isZero();
        assertThat(rowOf(r, 3).result()).isEqualTo("NOT_FOUND");

        homeRepository.deleteById(young.getId());
        HomeImport saved = importRows(true, false, new HomeImportRow(2, "이영자", NEW_ADDR));
        assertThat(saved.saved()).isEqualTo(1);
        assertThat(rowOf(saved, 2).saved()).isTrue();
        ElderHomeLocation home = homeRepository.findById(young.getId()).orElseThrow();
        assertThat(home.getSource()).isEqualTo("ADDRESS");
        assertThat(home.getLatitude()).isEqualTo(35.19);
        assertThat(home.getSetByName()).isEqualTo(boss.getUsername());
        // 이영자는 주소가 비어 있었다 → 올린 주소로 채움
        assertThat(elderRepository.findById(young.getId()).orElseThrow().getHomeAddressName()).isEqualTo(NEW_ADDR);
    }

    @Test
    @DisplayName("엑셀 덮어쓰기 — 위치가 있던 분도 주소로 바꾸고, 원래 적힌 어르신 주소는 그대로 둔다")
    void importOverwrite() {
        kakaoKnows(NEW_ADDR, 35.19, 128.10);
        asBoss();
        HomeImport r = importRows(true, true, new HomeImportRow(2, "김순자", NEW_ADDR));
        assertThat(rowOf(r, 2).result()).isEqualTo("OK");
        assertThat(rowOf(r, 2).replaced()).isTrue();
        ElderHomeLocation home = homeRepository.findById(soon.getId()).orElseThrow();
        assertThat(home.getSource()).isEqualTo("ADDRESS");
        assertThat(home.getLatitude()).isEqualTo(35.19);
        assertThat(elderRepository.findById(soon.getId()).orElseThrow().getHomeAddressName())
                .isEqualTo("경남 진주시 주약동 1");
    }

    @Test
    @DisplayName("엑셀 — 센터 주소를 적은 줄은 AT_CENTER로 저장하지 않는다")
    void importAtCenter() {
        kakaoKnows("진주시 주약동 721", LAT, LNG);
        asBoss();
        HomeImport r = importRows(true, false, new HomeImportRow(2, "박말순", "진주시 주약동 721"));
        assertThat(rowOf(r, 2).result()).isEqualTo("AT_CENTER");
        assertThat(r.saved()).isZero();
        assertThat(homeRepository.findById(mal.getId())).isEmpty();
    }

    @Test
    @DisplayName("엑셀 — 관리자만, 빈 요청·500줄 초과는 400, 카카오 키가 없으면 503, 다른 기관 어르신은 못 찾는다")
    void importGuards() {
        asMember(driver);
        assertThatThrownBy(() -> importRows(false, false, new HomeImportRow(2, "박말순", MAL_ADDR)))
                .isInstanceOf(CustomException.class);
        asBoss();
        assertThatThrownBy(() -> service.importHomes(new HomeImportRequest(List.of(), false, false)))
                .satisfies(t -> assertThat(status(t)).isEqualTo(400));
        assertThatThrownBy(() -> service.importHomes(null))
                .satisfies(t -> assertThat(status(t)).isEqualTo(400));
        List<HomeImportRow> many = new ArrayList<>();
        for (int i = 0; i < 501; i++) {
            many.add(new HomeImportRow(i + 2, "박말순", MAL_ADDR));
        }
        assertThatThrownBy(() -> service.importHomes(new HomeImportRequest(many, false, false)))
                .satisfies(t -> assertThat(status(t)).isEqualTo(400))
                .hasMessageContaining("500줄");
        when(kakao.ready()).thenReturn(false);
        assertThatThrownBy(() -> importRows(false, false, new HomeImportRow(2, "박말순", MAL_ADDR)))
                .satisfies(t -> assertThat(status(t)).isEqualTo(503));
        when(kakao.ready()).thenReturn(true);
        elder("남어르신", null, other);
        HomeImport r = importRows(false, false, new HomeImportRow(2, "남어르신", MAL_ADDR));
        assertThat(rowOf(r, 2).result()).isEqualTo("NO_ELDER");
    }

    @Test
    @DisplayName("이름 맞추기 — 띄어쓰기와 끝의 '어르신'·'님'을 뺀다")
    void nameKey() {
        assertThat(AttendanceHomeService.nameKey(" 김 순자 어르신")).isEqualTo("김순자");
        assertThat(AttendanceHomeService.nameKey("김순자님")).isEqualTo("김순자");
        assertThat(AttendanceHomeService.nameKey(null)).isEmpty();
    }

    @Test
    @DisplayName("JSON 필드 이름이 약속과 같다")
    void jsonFieldNames() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        turnOn();
        asMember(driver);
        var r = mapper.readTree(mapper.writeValueAsString(check("AUTO", SOON_LAT, SOON_LNG, 10)));
        assertThat(r.fieldNames()).toIterable().containsExactlyInAnyOrder("result", "time", "distanceM", "radiusM",
                "elderlyId", "elderName", "place", "checkInTime", "checkOutTime", "canRegister", "elderLatitude",
                "elderLongitude");
        asBoss();
        var settings = mapper.readTree(mapper.writeValueAsString(service.settings()));
        assertThat(settings.fieldNames()).toIterable().containsExactlyInAnyOrder("homeCheckOn", "homeRadiusM",
                "homeRegisterOn");
        var homes = mapper.readTree(mapper.writeValueAsString(service.homes()));
        assertThat(homes.fieldNames()).toIterable().containsExactlyInAnyOrder("radiusM", "total", "located", "rows");
        assertThat(homes.get("rows").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder("elderlyId", "name",
                "address", "latitude", "longitude", "source", "setBy", "setAt", "placeAddress");
        when(kakao.geocode(anyString())).thenReturn(Optional.of(new KakaoLocalClient.Place("경남 진주시 강남동 2", "",
                35.18, 128.09)));
        var imported = mapper.readTree(mapper.writeValueAsString(service.importHomes(new HomeImportRequest(
                List.of(new HomeImportRow(2, "박말순", "경남 진주시 강남동 2")), false, false))));
        assertThat(imported.fieldNames()).toIterable().containsExactlyInAnyOrder("save", "total", "ok", "skipped",
                "failed", "saved", "rows");
        assertThat(imported.get("rows").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder("row", "name",
                "address", "result", "elderlyId", "elderName", "label", "latitude", "longitude", "replaced", "saved",
                "sameName");
        var daily = mapper.readTree(mapper.writeValueAsString(qr.daily("2026-12-07")));
        assertThat(daily.get("rows").get(0).get("personId").asText()).isEqualTo("admin_" + boss.getId());
    }
}
