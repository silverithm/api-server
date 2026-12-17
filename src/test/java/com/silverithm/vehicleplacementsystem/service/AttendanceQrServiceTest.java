package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.PiiEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.*;
import com.silverithm.vehicleplacementsystem.dto.Location;
import com.silverithm.vehicleplacementsystem.entity.AppUser;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.EncryptedPiiConverter;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.UserRole;
import com.silverithm.vehicleplacementsystem.entity.VacationRequest;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.*;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import com.silverithm.vehicleplacementsystem.entity.CompanyTeam;
import com.silverithm.vehicleplacementsystem.entity.CompanyTeamMember;
import com.silverithm.vehicleplacementsystem.entity.CompanyTeamSeed;
import org.springframework.context.annotation.Import;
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
        "spring.datasource.url=jdbc:h2:mem:attqr;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.properties.hibernate.show_sql=false",
        "logging.level.org.hibernate.SQL=WARN"
})
class AttendanceQrServiceTest {

    private static final double LAT = 35.1709043;
    private static final double LNG = 128.0820769;
    // 2026-11-30(월) 09:03 KST
    private static final Instant NINE = LocalDateTime.of(2026, 11, 30, 9, 3).atZone(AttendanceQrService.SEOUL).toInstant();

    @Autowired AttendanceSiteRepository siteRepository;
    @Autowired AttendanceScanLogRepository scanLogRepository;
    @Autowired EmployeeAttendanceRepository attendanceRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired VacationRequestRepository vacationRequestRepository;
    @Autowired EntityManager em;
    @Autowired TeamDirectory teamDirectory;
    @Autowired CompanyTeamRepository teamRepository;
    @Autowired CompanyTeamMemberRepository teamMemberRepository;
    @Autowired CompanyTeamSeedRepository teamSeedRepository;
    @Autowired UserRepository userRepository;
    @Autowired ElderRepository elderRepository;

    WorkTaskAccess access = mock(WorkTaskAccess.class);
    AttendanceQrService service;
    Company company;
    Company other;
    Member kim;
    String token;
    String qrUrl;

    @BeforeEach
    void setUp() {
        company = companyRepository.save(Company.of("숲속", "진주시 주약동 721", new Location(LAT, LNG)));
        other = companyRepository.save(Company.of("다른곳", "서울", new Location(37.5, 127.0)));
        kim = member("김요양", "요양보호사", company);
        member("이간호", "간호사", company);
        service = new AttendanceQrService(siteRepository, scanLogRepository, attendanceRepository, memberRepository,
                companyRepository, vacationRequestRepository, access, teamDirectory, userRepository, elderRepository);
        at(NINE);
        asMember(kim);
        token = service.siteOf(company).getQrToken(); // 기관 좌표로 장소가 만들어진다
        qrUrl = "https://carev.kr/attend?t=" + token;
    }

    private Member member(String name, String position, Company c) {
        Member m = Member.builder().name(name).username(name + c.getId()).password("pw")
                .email(name + "@t.test").role(Member.Role.CAREGIVER).status(Member.MemberStatus.ACTIVE)
                .position(position).company(c).build();
        ReflectionTestUtils.setField(m, "createdAt", LocalDateTime.now());
        return memberRepository.save(m);
    }

    private void at(Instant instant) {
        service.useClock(Clock.fixed(instant, AttendanceQrService.SEOUL));
    }

    private void asMember(Member m) {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller(String.valueOf(m.getId()), m.getName(),
                m.getCompany(), false));
    }

    private void asAdmin(Company c) {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_1", "원장", c, true));
    }

    /** 실제 관리자 계정(app_user) — 채팅 식별자 "admin_{id}" */
    private AppUser adminUser(String name, String position, Company c) {
        AppUser u = new AppUser(name, name + c.getId() + "@a.test", "pw", UserRole.ROLE_ADMIN, null, c,
                "ck-" + name + c.getId());
        ReflectionTestUtils.setField(u, "position", position);
        return userRepository.save(u);
    }

    private void asAdminUser(AppUser u) {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_" + u.getId(), u.getUsername(),
                u.getCompany(), true));
    }

    private QrCheckResponse scan(String mode, double lat, double lng, double accuracy) {
        return service.qrCheck(new QrCheckRequest(qrUrl, lat, lng, accuracy, mode));
    }

    @Test
    @DisplayName("처음 부르면 기관 좌표로 장소가 만들어지고 기본 반경은 100m")
    void lazySiteFromCompanyCoordinates() {
        assertThat(siteRepository.findByCompanyId(company.getId())).isPresent();
        asAdmin(company);
        SiteView site = service.getSite();
        assertThat(site.configured()).isTrue();
        assertThat(site.latitude()).isEqualTo(LAT);
        assertThat(site.radiusM()).isEqualTo(100);
        assertThat(site.addressLabel()).isEqualTo("진주시 주약동 721");
        assertThat(site.qrUrl()).isEqualTo(qrUrl);
        assertThat(site.qrSvg()).startsWith("<svg");
    }

    @Test
    @DisplayName("좌표가 없는 기관은 configured=false, 위치를 저장하면 true")
    void unconfiguredThenConfigured() {
        Company blank = companyRepository.save(Company.of("좌표없음", "?", null));
        asAdmin(blank);
        assertThat(service.getSite().configured()).isFalse();
        SiteView saved = service.updateSite(new SiteInput(35.0, 128.0, 200, "정문"));
        assertThat(saved.configured()).isTrue();
        assertThat(saved.radiusM()).isEqualTo(200);
        assertThatThrownBy(() -> service.updateSite(new SiteInput(35.0, 128.0, 77, "x")))
                .isInstanceOf(CustomException.class);
    }

    @Test
    @DisplayName("반경 안 첫 찍기는 CHECK_IN — 방법 QR·거리가 기록된다")
    void checkIn() {
        QrCheckResponse r = scan("AUTO", LAT + 0.0003, LNG, 20);
        assertThat(r.result()).isEqualTo("CHECK_IN");
        assertThat(r.time()).isEqualTo("09:03");
        assertThat(r.distanceM()).isBetween(32, 34);
        assertThat(r.radiusM()).isEqualTo(100);
        assertThat(r.checkInTime()).isEqualTo("09:03");
        var row = attendanceRepository.findByMemberIdAndDate(kim.getId(), LocalDate.of(2026, 11, 30)).orElseThrow();
        assertThat(row.getCheckInMethod()).isEqualTo("QR");
        assertThat(row.getCheckInDistanceM()).isEqualTo(r.distanceM());
    }

    @Test
    @DisplayName("이미 출근했는데 AUTO면 NEED_CONFIRM_CHECK_OUT — 아무것도 바뀌지 않는다")
    void needConfirm() {
        scan("AUTO", LAT, LNG, 10);
        at(NINE.plusSeconds(3600 * 9));
        QrCheckResponse r = scan("AUTO", LAT, LNG, 10);
        assertThat(r.result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        assertThat(r.checkOutTime()).isNull();
    }

    @Test
    @DisplayName("CHECK_OUT은 기록하고, 나중에 다시 하면 덮어쓴다")
    void checkOutOverwrites() {
        scan("AUTO", LAT, LNG, 10);
        at(NINE.plusSeconds(3600 * 9));
        assertThat(scan("CHECK_OUT", LAT, LNG, 10).checkOutTime()).isEqualTo("18:03");
        at(NINE.plusSeconds(3600 * 10));
        QrCheckResponse again = scan("CHECK_OUT", LAT, LNG, 10);
        assertThat(again.result()).isEqualTo("CHECK_OUT");
        assertThat(again.checkOutTime()).isEqualTo("19:03");
        assertThat(again.checkInTime()).isEqualTo("09:03");
    }

    @Test
    @DisplayName("반경 밖이면 OUT_OF_RANGE — 기록 없이 시도만 남는다")
    void outOfRange() {
        QrCheckResponse r = scan("AUTO", LAT + 0.002, LNG, 10); // 약 222m
        assertThat(r.result()).isEqualTo("OUT_OF_RANGE");
        assertThat(r.distanceM()).isGreaterThan(100);
        assertThat(attendanceRepository.findByMemberIdAndDate(kim.getId(), LocalDate.of(2026, 11, 30))).isEmpty();
        assertThat(scanLogRepository.findAll()).extracting("result").containsExactly("OUT_OF_RANGE");
    }

    @Test
    @DisplayName("반경 경계 — 100m 안은 통과, 넘으면 거절")
    void radiusBoundary() {
        assertThat(scan("AUTO", LAT + 0.0009, LNG, 10).result()).isEqualTo("CHECK_IN"); // 약 100.07 → 100m
        // 새 날로 넘어가서 다시
        at(NINE.plusSeconds(86400));
        assertThat(scan("AUTO", LAT + 0.00095, LNG, 10).result()).isEqualTo("OUT_OF_RANGE"); // 약 105m
    }

    @Test
    @DisplayName("정확도 150m 초과면 LOW_ACCURACY")
    void lowAccuracy() {
        assertThat(scan("AUTO", LAT, LNG, 151).result()).isEqualTo("LOW_ACCURACY");
        assertThat(scan("AUTO", LAT, LNG, 150).result()).isEqualTo("CHECK_IN");
    }

    @Test
    @DisplayName("모르는 토큰·다른 기관 토큰·엉뚱한 주소는 BAD_QR")
    void badQr() {
        String foreign = service.siteOf(other).getQrToken();
        assertThat(service.qrCheck(new QrCheckRequest("https://carev.kr/attend?t=" + foreign, LAT, LNG, 10.0, "AUTO"))
                .result()).isEqualTo("BAD_QR");
        assertThat(service.qrCheck(new QrCheckRequest("https://carev.kr/attend?t=nope", LAT, LNG, 10.0, "AUTO"))
                .result()).isEqualTo("BAD_QR");
        assertThat(service.qrCheck(new QrCheckRequest("https://example.com", LAT, LNG, 10.0, "AUTO"))
                .result()).isEqualTo("BAD_QR");
        assertThat(attendanceRepository.count()).isZero();
        assertThat(scanLogRepository.count()).isEqualTo(3);
    }

    @Test
    @DisplayName("위치가 등록되지 않았으면 SITE_NOT_SET")
    void siteNotSet() {
        Company blank = companyRepository.save(Company.of("좌표없음", "?", null));
        Member m = member("박직원", "사무원", blank);
        asMember(m);
        String t = service.siteOf(blank).getQrToken();
        QrCheckResponse r = service.qrCheck(new QrCheckRequest("https://carev.kr/attend?t=" + t, LAT, LNG, 10.0, "AUTO"));
        assertThat(r.result()).isEqualTo("SITE_NOT_SET");
    }

    @Test
    @DisplayName("QR을 다시 만들면 옛 QR은 BAD_QR")
    void reissueKillsOldQr() {
        asAdmin(company);
        SiteView fresh = service.reissueQr();
        assertThat(fresh.qrUrl()).isNotEqualTo(qrUrl);
        asMember(kim);
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("BAD_QR");
    }

    @Test
    @DisplayName("계정이 없는 관리자 식별자는 찍을 수 없고, 직원은 관리자 API를 못 쓴다")
    void roles() {
        asAdmin(company); // admin_1 — app_user에 없는 계정
        assertThatThrownBy(() -> scan("AUTO", LAT, LNG, 10)).isInstanceOf(CustomException.class);
        AppUser foreign = adminUser("남원장", "시설장", other);
        asAdminUser(foreign); // 다른 기관 관리자가 우리 QR을 찍으면 BAD_QR(우리 기관 QR이 아니다)
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("BAD_QR");
        asMember(kim);
        assertThatThrownBy(() -> service.getSite()).isInstanceOf(CustomException.class);
        assertThatThrownBy(() -> service.daily("2026-11-30")).isInstanceOf(CustomException.class);
    }

    @Test
    @DisplayName("내 기록 — 오늘과 이번 달 목록")
    void myRecords() {
        scan("AUTO", LAT, LNG, 10);
        MyRecords mine = service.myRecords("2026-11");
        assertThat(mine.today().checkInTime()).isEqualTo("09:03");
        assertThat(mine.records()).hasSize(1);
        assertThat(mine.records().get(0).checkInMethod()).isEqualTo("QR");
        assertThat(service.myRecords("2026-10").records()).isEmpty();
    }

    @Test
    @DisplayName("오늘 현황 — 집계·팀·휴가·거절된 시도")
    void daily() {
        scan("AUTO", LAT, LNG, 10);
        scan("AUTO", LAT + 0.01, LNG, 10); // 반경 밖 — 같은 사람이지만 이미 출근했고 이건 거절
        VacationRequest v = VacationRequest.builder().userName("이간호").userId(null).date(LocalDate.of(2026, 11, 30))
                .status(VacationRequest.VacationStatus.APPROVED).role("CAREGIVER").company(company).build();
        vacationRequestRepository.save(v);
        asAdmin(company);
        // 팀은 기관이 만든 것을 따른다 — 김요양은 두 팀, 이간호는 팀 없음 (이 테스트는 트랜잭션 안이라 시드 대신 직접 만든다)
        teamSeedRepository.save(new CompanyTeamSeed(company.getId()));
        CompanyTeam care = teamRepository.save(new CompanyTeam(company.getId(), "요양팀", 0));
        CompanyTeam support = teamRepository.save(new CompanyTeam(company.getId(), "지원팀", 1));
        teamMemberRepository.save(new CompanyTeamMember(care.getId(), kim.getId()));
        teamMemberRepository.save(new CompanyTeamMember(support.getId(), kim.getId()));

        Daily d = service.daily("2026-11-30");
        assertThat(d.counts().total()).isEqualTo(2);
        assertThat(d.counts().checkedIn()).isEqualTo(1);
        assertThat(d.counts().onVacation()).isEqualTo(1);
        assertThat(d.counts().notYet()).isZero();
        DailyRow kimRow = d.rows().stream().filter(r -> r.name().equals("김요양")).findFirst().orElseThrow();
        assertThat(kimRow.team()).isEqualTo("요양팀·지원팀");
        assertThat(kimRow.teams()).containsExactly("요양팀", "지원팀");
        DailyRow leeRow = d.rows().stream().filter(r -> r.name().equals("이간호")).findFirst().orElseThrow();
        assertThat(leeRow.team()).isNull(); // 직책이 간호사여도 기관이 팀에 넣지 않았으면 팀 없음
        assertThat(leeRow.teams()).isEmpty();
        assertThat(kimRow.checkInMethod()).isEqualTo("QR");
        assertThat(d.rows().stream().filter(r -> r.name().equals("이간호")).findFirst().orElseThrow().vacation())
                .isEqualTo("연차");
        assertThat(d.rejected()).hasSize(1);
        assertThat(d.rejected().get(0).memberName()).isEqualTo("김요양");
        assertThat(d.rejected().get(0).result()).isEqualTo("OUT_OF_RANGE");
        assertThat(d.rejected().get(0).personId()).isEqualTo(String.valueOf(kim.getId()));
        assertThat(d.radiusM()).isEqualTo(100);

        // 월별 — 휴무만 있는 날도 칸이 생기고(출근일에는 안 셈), 팀이 붙는다
        Monthly m = service.monthly("2026-11");
        MonthMember lee = m.members().stream().filter(x -> x.name().equals("이간호")).findFirst().orElseThrow();
        assertThat(lee.days().get("2026-11-30").vacation()).isEqualTo("연차");
        assertThat(lee.days().get("2026-11-30").in()).isNull();
        assertThat(lee.workedDays()).isZero();
        assertThat(lee.teams()).isEmpty();
        MonthMember kimM = m.members().stream().filter(x -> x.name().equals("김요양")).findFirst().orElseThrow();
        assertThat(kimM.team()).isEqualTo("요양팀·지원팀");
        assertThat(kimM.teams()).containsExactly("요양팀", "지원팀");
        assertThat(kimM.days().get("2026-11-30").vacation()).isNull();
        assertThat(kimM.workedDays()).isEqualTo(1);
    }

    @Test
    @DisplayName("관리자가 고치면 MANUAL, 월간에 반영된다")
    void manualAndMonthly() {
        asAdmin(company);
        RecordView saved = service.saveRecord(new RecordInput(kim.getId(), "2026-11-12", "08:55", "18:10", "병원 다녀옴", null));
        assertThat(saved.checkInMethod()).isEqualTo("MANUAL");
        assertThat(saved.checkOutTime()).isEqualTo("18:10");
        assertThat(saved.note()).isEqualTo("병원 다녀옴");
        Monthly m = service.monthly("2026-11");
        MonthMember mm = m.members().stream().filter(x -> x.name().equals("김요양")).findFirst().orElseThrow();
        assertThat(mm.workedDays()).isEqualTo(1);
        assertThat(mm.days().get("2026-11-12").in()).isEqualTo("08:55");
        assertThat(mm.days().get("2026-11-12").note()).isEqualTo("병원 다녀옴");
        // 비우면 지워진다
        RecordView cleared = service.saveRecord(new RecordInput(kim.getId(), "2026-11-12", null, null, null, null));
        assertThat(cleared.checkInTime()).isNull();
        assertThat(cleared.checkInMethod()).isNull();
        // 다른 기관 직원은 못 고친다
        Member stranger = member("남", "사무원", other);
        assertThatThrownBy(() -> service.saveRecord(new RecordInput(stranger.getId(), "2026-11-12", "09:00", null, null, null)))
                .isInstanceOf(CustomException.class);
    }

    @Test
    @DisplayName("JSON 필드 이름이 약속과 같다")
    void jsonFieldNames() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        QrCheckResponse r = scan("AUTO", LAT, LNG, 10);
        var json = mapper.readTree(mapper.writeValueAsString(r));
        assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "result", "time", "distanceM", "radiusM", "siteLabel", "checkInTime", "checkOutTime");
        asAdmin(company);
        var site = mapper.readTree(mapper.writeValueAsString(service.getSite()));
        assertThat(site.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "qrUrl", "qrSvg", "latitude", "longitude", "radiusM", "addressLabel", "updatedAt", "configured");
        var daily = mapper.readTree(mapper.writeValueAsString(service.daily("2026-11-30")));
        assertThat(daily.fieldNames()).toIterable().containsExactlyInAnyOrder("date", "radiusM", "counts", "rows", "rejected");
        assertThat(daily.get("counts").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("total", "checkedIn", "checkedOut", "notYet", "onVacation");
        assertThat(daily.get("rows").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder(
                "memberId", "name", "position", "team", "teams", "checkInTime", "checkInMethod", "checkInDistanceM",
                "checkOutTime", "checkOutMethod", "checkOutDistanceM", "vacation", "note",
                "personId", "admin", "checkInPlace", "checkOutPlace", "checkInElderName",
                "checkOutElderName", "periods", "workedMinutes");
        var monthly = mapper.readTree(mapper.writeValueAsString(service.monthly("2026-11")));
        assertThat(monthly.get("members").get(0).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("memberId", "name", "position", "workedDays", "days", "personId", "admin",
                        "workedMinutes", "team", "teams");
        var dayJson = java.util.stream.StreamSupport.stream(monthly.get("members").spliterator(), false)
                .map(x -> x.get("days")).filter(x -> x.size() > 0).findFirst().orElseThrow().elements().next();
        assertThat(dayJson.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("in", "out", "inMethod", "outMethod", "inPlace", "outPlace", "inElderName",
                        "outElderName", "periods", "workedMinutes", "vacation", "note");
        asMember(kim);
        var me = mapper.readTree(mapper.writeValueAsString(service.myRecords("2026-11")));
        assertThat(me.fieldNames()).toIterable().containsExactlyInAnyOrder("today", "records", "ways", "admin");
        assertThat(me.get("ways").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("qr", "home", "homeRadiusM", "homeRegister");
        assertThat(me.get("records").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder(
                "date", "checkInTime", "checkOutTime", "checkInMethod", "checkOutMethod", "checkInPlace",
                "checkOutPlace", "checkInElderName", "checkOutElderName", "periods", "workedMinutes");
        assertThat(me.get("today").fieldNames()).toIterable().containsExactlyInAnyOrder(
                "date", "checkInTime", "checkOutTime", "checkInMethod", "checkOutMethod", "checkInPlace",
                "checkOutPlace", "checkInElderName", "checkOutElderName", "periods", "workedMinutes");
        assertThat(me.get("today").get("periods").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder(
                "in", "out", "inMethod", "outMethod", "inPlace", "outPlace", "inElderName", "outElderName",
                "minutes");
    }

    @Test
    @DisplayName("관리자 계정도 QR로 출퇴근 — admin_user_id 행, 내 기록·오늘 현황·월별에 관리자 줄")
    void adminChecksIn() {
        AppUser boss = adminUser("김원장", "시설장", company);
        asAdminUser(boss);
        QrCheckResponse r = scan("AUTO", LAT, LNG, 10);
        assertThat(r.result()).isEqualTo("CHECK_IN");
        var row = attendanceRepository.findByAdminUserIdAndDate(boss.getId(), LocalDate.of(2026, 11, 30)).orElseThrow();
        assertThat(row.getMember()).isNull();
        assertThat(row.getCheckInMethod()).isEqualTo("QR");
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");

        MyRecords mine = service.myRecords("2026-11");
        assertThat(mine.admin()).isTrue();
        assertThat(mine.today().checkInTime()).isEqualTo("09:03");
        assertThat(mine.records()).hasSize(1);
        assertThat(mine.ways().qr()).isTrue();
        assertThat(mine.ways().home()).isFalse();

        asMember(kim);
        scan("AUTO", LAT, LNG, 10);
        asAdmin(company);
        Daily d = service.daily("2026-11-30");
        assertThat(d.counts().total()).isEqualTo(3);
        assertThat(d.counts().checkedIn()).isEqualTo(2);
        DailyRow first = d.rows().get(0);
        assertThat(first.admin()).isTrue();
        assertThat(first.personId()).isEqualTo("admin_" + boss.getId());
        assertThat(first.memberId()).isNull();
        assertThat(first.name()).isEqualTo("김원장");
        assertThat(first.position()).isEqualTo("시설장");
        assertThat(first.checkInTime()).isEqualTo("09:03");
        assertThat(d.rows().stream().filter(x -> x.name().equals("김요양")).findFirst().orElseThrow().personId())
                .isEqualTo(String.valueOf(kim.getId()));

        Monthly m = service.monthly("2026-11");
        MonthMember bossMonth = m.members().get(0);
        assertThat(bossMonth.admin()).isTrue();
        assertThat(bossMonth.workedDays()).isEqualTo(1);

        // 관리자 줄도 손으로 고친다(personId)
        RecordView fixed = service.saveRecord(new RecordInput(null, "2026-11-30", "08:50", null, "출장", "admin_" + boss.getId()));
        assertThat(fixed.personId()).isEqualTo("admin_" + boss.getId());
        assertThat(fixed.memberId()).isNull();
        assertThat(fixed.checkInTime()).isEqualTo("08:50");
        assertThat(fixed.checkInMethod()).isEqualTo("MANUAL");
        // 다른 기관 관리자는 못 고친다
        AppUser foreign = adminUser("남원장", "시설장", other);
        assertThatThrownBy(() -> service.saveRecord(new RecordInput(null, "2026-11-30", "09:00", null, null,
                "admin_" + foreign.getId()))).isInstanceOf(CustomException.class);
        // 지운 관리자 계정은 오늘 현황에서 빠진다
        boss.softDelete();
        userRepository.save(boss);
        assertThat(service.daily("2026-11-30").rows()).noneMatch(DailyRowLike::isAdmin);
    }

    @Test
    @DisplayName("메모만 고치면 QR 방식이 '직접 입력'으로 바뀌지 않는다")
    void noteOnlyKeepsMethod() {
        scan("AUTO", LAT, LNG, 10);
        asAdmin(company);
        RecordView saved = service.saveRecord(new RecordInput(kim.getId(), "2026-11-30", "09:03", null, "늦게 옴", null));
        assertThat(saved.checkInMethod()).isEqualTo("QR");
        assertThat(saved.note()).isEqualTo("늦게 옴");
    }

    /** 람다에서 관리자 줄을 고르는 작은 도우미 */
    private interface DailyRowLike {
        static boolean isAdmin(DailyRow r) {
            return r.admin();
        }
    }

    // ───────── 하루 두 번 출퇴근(2026-12-11) ─────────

    private java.time.Instant kst(int hour, int minute) {
        return LocalDateTime.of(2026, 11, 30, hour, minute).atZone(AttendanceQrService.SEOUL).toInstant();
    }

    @Test
    @DisplayName("오전 퇴근 뒤 오후에 찍으면 새 구간이 열린다 — 오전 기록은 그대로, 시간은 두 구간의 합")
    void twoPeriodsADay() {
        at(kst(8, 0));
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("CHECK_IN");
        at(kst(10, 0));
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        assertThat(scan("CHECK_OUT", LAT, LNG, 10).result()).isEqualTo("CHECK_OUT");

        at(kst(16, 0));
        QrCheckResponse pm = scan("AUTO", LAT, LNG, 10);
        assertThat(pm.result()).isEqualTo("CHECK_IN");
        assertThat(pm.checkInTime()).isEqualTo("16:00"); // 지금 구간의 출근
        assertThat(pm.checkOutTime()).isNull();

        at(kst(17, 50));
        QrCheckResponse ask = scan("AUTO", LAT, LNG, 10);
        assertThat(ask.result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        assertThat(ask.checkInTime()).isEqualTo("16:00");
        QrCheckResponse out = scan("CHECK_OUT", LAT, LNG, 10);
        assertThat(out.result()).isEqualTo("CHECK_OUT");
        assertThat(out.checkInTime()).isEqualTo("16:00");
        assertThat(out.checkOutTime()).isEqualTo("17:50");

        em.flush();
        em.clear();
        var row = attendanceRepository.findByMemberIdAndDate(kim.getId(), LocalDate.of(2026, 11, 30)).orElseThrow();
        assertThat(row.spans()).hasSize(2);
        assertThat(row.getCheckInTime()).hasToString("08:00"); // 요약: 첫 출근
        assertThat(row.getCheckOutTime()).hasToString("17:50"); // 요약: 마지막 퇴근
        assertThat(row.workedMinutes()).isEqualTo(120 + 110);

        asAdmin(company);
        DailyRow d = service.daily("2026-11-30").rows().stream().filter(r -> "김요양".equals(r.name()))
                .findFirst().orElseThrow();
        assertThat(d.periods()).extracting(PeriodView::in).containsExactly("08:00", "16:00");
        assertThat(d.periods()).extracting(PeriodView::out).containsExactly("10:00", "17:50");
        assertThat(d.workedMinutes()).isEqualTo(230);
        MonthMember mm = service.monthly("2026-11").members().stream().filter(x -> x.name().equals("김요양"))
                .findFirst().orElseThrow();
        assertThat(mm.workedDays()).isEqualTo(1);
        assertThat(mm.workedMinutes()).isEqualTo(230);
        assertThat(mm.days().get("2026-11-30").periods()).hasSize(2);
    }

    @Test
    @DisplayName("오후 구간 근무 중이면 오늘 요약의 퇴근은 비어 있다 — 옛 앱 카드가 '근무 중'으로 보인다")
    void workingInSecondPeriod() {
        at(kst(8, 0));
        scan("AUTO", LAT, LNG, 10);
        at(kst(10, 0));
        scan("CHECK_OUT", LAT, LNG, 10);
        at(kst(16, 0));
        scan("AUTO", LAT, LNG, 10);
        MyRecords me = service.myRecords("2026-11");
        assertThat(me.today().checkInTime()).isEqualTo("08:00");
        assertThat(me.today().checkOutTime()).isNull();
        assertThat(me.today().periods()).hasSize(2);
        assertThat(me.today().workedMinutes()).isEqualTo(120);
        asAdmin(company);
        Counts c = service.daily("2026-11-30").counts();
        assertThat(c.checkedIn()).isEqualTo(1);
        assertThat(c.checkedOut()).isZero();
    }

    private java.time.Instant kst(int hour, int minute, int second) {
        return LocalDateTime.of(2026, 11, 30, hour, minute, second).atZone(AttendanceQrService.SEOUL).toInstant();
    }

    private com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance todayRow() {
        em.flush();
        em.clear();
        return attendanceRepository.findByMemberIdAndDate(kim.getId(), LocalDate.of(2026, 11, 30)).orElseThrow();
    }

    @Test
    @DisplayName("퇴근을 찍은 화면이 같은 QR을 1초 뒤 또 읽어도 출근이 두 번 생기지 않는다 (12/17 숲속 18:01:22→18:01:23)")
    void sameScreenRescanAfterCheckOutDoesNotStartNewPeriod() {
        at(kst(8, 17, 56));
        scan("AUTO", LAT, LNG, 20);
        at(kst(18, 1, 21));
        assertThat(scan("AUTO", LAT, LNG, 20).result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        at(kst(18, 1, 22));
        assertThat(scan("CHECK_OUT", LAT, LNG, 20).result()).isEqualTo("CHECK_OUT");
        at(kst(18, 1, 23));
        QrCheckResponse again = scan("AUTO", LAT, LNG, 20);
        assertThat(again.result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        assertThat(again.checkOutTime()).isEqualTo("18:01"); // 새 앱은 이 값으로 '이미 퇴근했어요'를 가린다
        var row = todayRow();
        assertThat(row.spans()).hasSize(1);
        assertThat(row.getCheckInTime()).hasToString("08:17");
        assertThat(row.getCheckOutTime()).hasToString("18:01");
    }

    @Test
    @DisplayName("퇴근한 지 30분 안에 다시 찍으면 되묻고, 그렇다고 하면 퇴근 시각만 옮긴다")
    void rescanWithinGuardAsksThenMovesOut() {
        at(kst(8, 18));
        scan("AUTO", LAT, LNG, 10);
        at(kst(17, 26));
        scan("CHECK_OUT", LAT, LNG, 10);
        at(kst(17, 55));
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        assertThat(todayRow().getCheckOutTime()).hasToString("17:26"); // 되묻기만 하고 쓰지 않는다
        assertThat(scan("CHECK_OUT", LAT, LNG, 10).result()).isEqualTo("CHECK_OUT");
        var row = todayRow();
        assertThat(row.spans()).hasSize(1);
        assertThat(row.getCheckOutTime()).hasToString("17:55");
    }

    @Test
    @DisplayName("퇴근한 지 30분이 지나면 새 출근이다")
    void rescanAfterGuardStartsNewPeriod() {
        at(kst(8, 0));
        scan("AUTO", LAT, LNG, 10);
        at(kst(10, 0));
        scan("CHECK_OUT", LAT, LNG, 10);
        at(kst(10, 29));
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        at(kst(10, 30));
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("CHECK_IN");
        assertThat(todayRow().spans()).extracting(s -> s.in().toString()).containsExactly("08:00", "10:30");
    }

    @Test
    @DisplayName("'다시 출근하기'(CHECK_IN)를 직접 고르면 30분 안이라도 새 출근, 근무 중이면 여전히 되묻는다")
    void explicitCheckInStartsNewPeriod() {
        at(kst(8, 0));
        assertThat(scan("CHECK_IN", LAT, LNG, 10).result()).isEqualTo("CHECK_IN");
        at(kst(9, 0));
        assertThat(scan("CHECK_IN", LAT, LNG, 10).result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        scan("CHECK_OUT", LAT, LNG, 10);
        at(kst(9, 5));
        assertThat(scan("CHECK_IN", LAT, LNG, 10).result()).isEqualTo("CHECK_IN");
        assertThat(todayRow().spans()).hasSize(2);
    }

    @Test
    @DisplayName("출근하자마자 잘못 누른 퇴근은 다시 찍으면 거둬진다 — 처음 출근이 이어진다 (12/14 07:59→08:00→08:00)")
    void mistakenCheckOutIsCancelled() {
        at(kst(7, 59, 50));
        scan("AUTO", LAT, LNG, 10);
        at(kst(8, 0, 5));
        scan("CHECK_OUT", LAT, LNG, 10);
        at(kst(8, 0, 50));
        QrCheckResponse back = scan("AUTO", LAT, LNG, 10);
        assertThat(back.result()).isEqualTo("CHECK_IN");
        assertThat(back.checkInTime()).isEqualTo("07:59");
        assertThat(back.checkOutTime()).isNull();
        var row = todayRow();
        assertThat(row.spans()).hasSize(1);
        assertThat(row.isWorking()).isTrue();
        assertThat(row.getCheckInTime()).hasToString("07:59");
    }

    @Test
    @DisplayName("저녁에야 출근·퇴근을 몰아 찍어도, 몇 초 뒤 또 읽힌 QR이 방금 퇴근을 거두지 않는다")
    void sameScreenRescanKeepsShortPeriod() {
        at(kst(18, 0, 0));
        scan("AUTO", LAT, LNG, 10);
        at(kst(18, 1, 0));
        scan("CHECK_OUT", LAT, LNG, 10);
        at(kst(18, 1, 9));
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("NEED_CONFIRM_CHECK_OUT");
        assertThat(todayRow().getCheckOutTime()).hasToString("18:01");
    }

    @Test
    @DisplayName("퇴근한 뒤에 CHECK_OUT으로 오면(앱이 되물은 뒤) 여전히 마지막 퇴근을 옮긴다")
    void checkOutAfterCheckOutMovesLastOut() {
        at(kst(9, 0));
        scan("AUTO", LAT, LNG, 10);
        at(kst(18, 0));
        scan("CHECK_OUT", LAT, LNG, 10);
        at(kst(18, 20));
        QrCheckResponse moved = scan("CHECK_OUT", LAT, LNG, 10);
        assertThat(moved.result()).isEqualTo("CHECK_OUT");
        assertThat(moved.checkOutTime()).isEqualTo("18:20");
        var row = attendanceRepository.findByMemberIdAndDate(kim.getId(), LocalDate.of(2026, 11, 30)).orElseThrow();
        assertThat(row.spans()).hasSize(1);
    }

    @Test
    @DisplayName("구간 표가 생기기 전 행(요약 칸만 있음)도 구간 하나로 읽히고, 오후 출근이 두 번째 구간이 된다")
    void legacyRowWithoutPeriods() {
        var legacy = new com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance(kim, company,
                LocalDate.of(2026, 11, 30), com.silverithm.vehicleplacementsystem.entity.AttendanceStatus.PRESENT);
        ReflectionTestUtils.setField(legacy, "checkInTime", java.time.LocalTime.of(8, 0));
        ReflectionTestUtils.setField(legacy, "checkInMethod", "QR");
        ReflectionTestUtils.setField(legacy, "checkOutTime", java.time.LocalTime.of(10, 0));
        ReflectionTestUtils.setField(legacy, "checkOutMethod", "QR");
        attendanceRepository.saveAndFlush(legacy);
        em.clear();

        at(kst(16, 0));
        assertThat(scan("AUTO", LAT, LNG, 10).result()).isEqualTo("CHECK_IN");
        em.flush();
        em.clear();
        var row = attendanceRepository.findByMemberIdAndDate(kim.getId(), LocalDate.of(2026, 11, 30)).orElseThrow();
        assertThat(row.spans()).extracting(s -> s.in().toString()).containsExactly("08:00", "16:00");
        assertThat(row.spans().get(0).inMethod()).isEqualTo("QR");
        assertThat(row.getCheckOutTime()).isNull();
    }

    @Test
    @DisplayName("관리자는 구간을 통째로 고친다 — 그대로인 칸은 방식이 남고, 바뀐 칸만 MANUAL")
    void adminEditsPeriods() {
        at(kst(8, 0));
        scan("AUTO", LAT, LNG, 10);
        at(kst(10, 0));
        scan("CHECK_OUT", LAT, LNG, 10);
        asAdmin(company);
        RecordView v = service.saveRecord(new RecordInput(kim.getId(), "2026-11-30", null, null, "운전",
                null, java.util.List.of(new PeriodInput("08:00", "10:00"), new PeriodInput("16:00", "18:00"))));
        assertThat(v.periods()).hasSize(2);
        assertThat(v.periods().get(0).inMethod()).isEqualTo("QR");
        assertThat(v.periods().get(1).inMethod()).isEqualTo("MANUAL");
        assertThat(v.checkInTime()).isEqualTo("08:00");
        assertThat(v.checkOutTime()).isEqualTo("18:00");
        assertThat(v.workedMinutes()).isEqualTo(240);
        assertThat(v.note()).isEqualTo("운전");

        // 옛 화면(구간 없이 출근·퇴근 하나)으로 퇴근만 고치면 마지막 구간의 퇴근이 바뀐다
        RecordView legacy = service.saveRecord(new RecordInput(kim.getId(), "2026-11-30", "08:00", "18:30", null, null));
        assertThat(legacy.periods()).extracting(PeriodView::out).containsExactly("10:00", "18:30");

        // 구간을 빈 목록으로 보내면 그날 기록이 다 지워진다
        RecordView cleared = service.saveRecord(new RecordInput(kim.getId(), "2026-11-30", null, null, null, null,
                java.util.List.of()));
        assertThat(cleared.periods()).isEmpty();
        assertThat(cleared.checkInTime()).isNull();

        assertThatThrownBy(() -> service.saveRecord(new RecordInput(kim.getId(), "2026-11-30", null, null, null, null,
                java.util.List.of(new PeriodInput("8시", null))))).isInstanceOf(CustomException.class);
    }
}
