package com.silverithm.vehicleplacementsystem.lab.service;

import static com.silverithm.vehicleplacementsystem.lab.service.LabTransportAttendSupport.hhmm;
import static com.silverithm.vehicleplacementsystem.lab.service.LabTransportAttendSupport.validCoord;

import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.CheckRow;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.Day;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.HomeInput;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.HomeRow;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.MemberLite;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.PhotoView;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.Settings;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.SettingsInput;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.TripDetail;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.TripSummary;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.VehicleQr;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportAttendSettings;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportCheck;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportHome;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTrip;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportVehicle;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportVehicleQr;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportCheckRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportHomeRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportTripRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportVehicleQrRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportVehicleRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.service.AttendanceQrService;
import com.silverithm.vehicleplacementsystem.service.FileStorageService;
import com.silverithm.vehicleplacementsystem.service.MemberTeams;
import com.silverithm.vehicleplacementsystem.util.QrSvg;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 송영 출퇴근 — 관리자 쪽: 방식 설정, 어르신 댁 위치, 차량 QR, 하루 보기(찍은 기록·운행·사진).
 *
 * <p>기관은 늘 로그인 정보로 구한다(요청 본문의 companyId는 받지 않는다). 어르신·차량 id는 클라이언트 값이라
 * 모두 요청자 기관 소속인지 확인하고 아니면 없는 것과 같은 404로 답한다.
 */
@Service
public class LabTransportAttendAdminService {

    static final Set<Integer> RADIUS_CHOICES = Set.of(100, 150, 200, 300);
    static final Set<Integer> AREA_KM_CHOICES = Set.of(3, 5, 10, 20, 30);
    static final String DRIVE_URL = "https://carev.kr/drive";
    static final String VEHICLE_QR_BASE = DRIVE_URL + "?v=";
    static final int MAX_FREE_MEMBERS = 100;
    private static final Set<String> OK_RESULTS = Set.of("CHECK_IN", "CHECK_OUT", "TRIP_START", "TRIP_END");

    private final LabAccessService access;
    private final LabTransportAttendSupport support;
    private final LabElderDirectory elders;
    private final MemberRepository memberRepository;
    private final LabTransportHomeRepository homes;
    private final LabTransportVehicleRepository vehicles;
    private final LabTransportVehicleQrRepository vehicleQrs;
    private final LabTransportCheckRepository checks;
    private final LabTransportTripRepository trips;
    private final FileStorageService fileStorage;

    public LabTransportAttendAdminService(LabAccessService access, LabTransportAttendSupport support,
                                          LabElderDirectory elders, MemberRepository memberRepository,
                                          LabTransportHomeRepository homes, LabTransportVehicleRepository vehicles,
                                          LabTransportVehicleQrRepository vehicleQrs,
                                          LabTransportCheckRepository checks, LabTransportTripRepository trips,
                                          FileStorageService fileStorage) {
        this.access = access;
        this.support = support;
        this.elders = elders;
        this.memberRepository = memberRepository;
        this.homes = homes;
        this.vehicles = vehicles;
        this.vehicleQrs = vehicleQrs;
        this.checks = checks;
        this.trips = trips;
        this.fileStorage = fileStorage;
    }

    // ---- 설정 ----

    @Transactional
    public Settings getSettings() {
        Long companyId = access.requireCompanyId();
        return settingsView(companyId, support.settingsOf(companyId));
    }

    @Transactional
    public Settings updateSettings(SettingsInput input) {
        LabAccessService.Caller caller = access.requireCaller();
        Long companyId = caller.companyId();
        if (input == null) {
            throw LabValidation.bad("설정을 보내 주세요");
        }
        LabTransportAttendSettings s = support.settingsOf(companyId);
        int radius = input.homeRadiusM() == null ? s.getHomeRadiusM() : input.homeRadiusM();
        if (!RADIUS_CHOICES.contains(radius)) {
            throw LabValidation.bad("어르신 댁 반경은 100·150·200·300m 중에서 골라 주세요");
        }
        int areaKm = input.areaKm() == null ? s.getAreaKm() : input.areaKm();
        if (!AREA_KM_CHOICES.contains(areaKm)) {
            throw LabValidation.bad("송영 구역은 3·5·10·20·30km 중에서 골라 주세요");
        }
        List<Long> free = input.freeMemberIds() == null ? List.copyOf(s.freeIds())
                : freeMembers(companyId, input.freeMemberIds());
        s.apply(or(input.homeOn(), s.isHomeOn()), or(input.photoOn(), s.isPhotoOn()),
                or(input.freeOn(), s.isFreeOn()), or(input.vehicleQrOn(), s.isVehicleQrOn()),
                or(input.tripOn(), s.isTripOn()), radius, areaKm,
                or(input.tripAttendance(), s.isTripAttendance()), free, access.displayName(caller),
                support.now());
        return settingsView(companyId, s);
    }

    private static boolean or(Boolean value, boolean current) {
        return value == null ? current : value;
    }

    /** 송영 담당은 우리 기관의 직원이어야 한다 — 중복을 없애고 순서를 지킨다 */
    private List<Long> freeMembers(Long companyId, List<Long> ids) {
        Set<Long> distinct = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null) {
                distinct.add(id);
            }
        }
        if (distinct.size() > MAX_FREE_MEMBERS) {
            throw LabValidation.bad("송영 담당은 " + MAX_FREE_MEMBERS + "명까지 고를 수 있어요");
        }
        Map<Long, Member> found = support.membersByIds(distinct);
        for (Long id : distinct) {
            Member m = found.get(id);
            if (m == null || m.getCompany() == null || !m.getCompany().getId().equals(companyId)) {
                throw LabValidation.bad("송영 담당은 우리 기관 직원만 고를 수 있어요");
            }
        }
        return List.copyOf(distinct);
    }

    private Settings settingsView(Long companyId, LabTransportAttendSettings s) {
        List<MemberLite> members = memberRepository
                .findByCompanyAndStatus(support.companyOf(companyId), Member.MemberStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(m -> m.getName() == null ? "" : m.getName()))
                .map(m -> new MemberLite(m.getId(), m.getName(), MemberTeams.positionName(m)))
                .toList();
        return new Settings(s.isHomeOn(), s.isPhotoOn(), s.isFreeOn(), s.isVehicleQrOn(), s.isTripOn(),
                s.getHomeRadiusM(), s.getAreaKm(), s.isTripAttendance(), List.copyOf(s.freeIds()), members,
                support.centerOf(companyId), DRIVE_URL, QrSvg.render(DRIVE_URL), (int) homes.countByCompanyId(companyId),
                elders.namesInCompany(companyId).size(),
                s.getUpdatedAt() == null ? null : s.getUpdatedAt().toString(), s.getUpdatedByName());
    }

    // ---- 어르신 댁 ----

    /** 기관 어르신 모두를 이름 가나다순으로 — 등록 안 된 사람은 registered=false */
    @Transactional(readOnly = true)
    public List<HomeRow> listHomes() {
        Long companyId = access.requireCompanyId();
        Map<Long, LabTransportHome> byElder = new LinkedHashMap<>();
        homes.findByCompanyId(companyId).forEach(h -> byElder.put(h.getElderlyId(), h));
        return elders.namesInCompany(companyId).entrySet().stream()
                .sorted(Map.Entry.<Long, String>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(e -> LabTransportAttendSupport.homeRow(e.getKey(), e.getValue(), byElder.get(e.getKey())))
                .toList();
    }

    @Transactional
    public HomeRow putHome(Long elderlyId, HomeInput input) {
        LabAccessService.Caller caller = access.requireCaller();
        Long companyId = caller.companyId();
        elders.requireInCompany(elderlyId, companyId);
        if (input == null || !validCoord(input.latitude(), input.longitude())) {
            throw LabValidation.bad("위도·경도를 올바르게 알려 주세요");
        }
        LabTransportHome home = homes.findByCompanyIdAndElderlyId(companyId, elderlyId)
                .orElseGet(() -> new LabTransportHome(companyId, elderlyId));
        home.place(input.latitude(), input.longitude(), null, LabTransportHome.ADMIN, access.displayName(caller),
                support.now());
        homes.save(home);
        return LabTransportAttendSupport.homeRow(elderlyId, elders.nameOf(elderlyId), home);
    }

    @Transactional
    public void deleteHome(Long elderlyId) {
        Long companyId = access.requireCompanyId();
        elders.requireInCompany(elderlyId, companyId);
        homes.deleteByCompanyIdAndElderlyId(companyId, elderlyId);
    }

    // ---- 차량 QR ----

    /** 실험실 차량 전부 — 토큰은 처음 부를 때 만든다 */
    @Transactional
    public List<VehicleQr> listVehicleQrs() {
        Long companyId = access.requireCompanyId();
        Map<Long, LabTransportVehicleQr> byVehicle = new LinkedHashMap<>();
        vehicleQrs.findByCompanyId(companyId).forEach(q -> byVehicle.put(q.getVehicleId(), q));
        return vehicles.findByCompanyIdOrderByActiveDescVehicleNoAscIdAsc(companyId).stream().map(v -> {
            LabTransportVehicleQr qr = byVehicle.get(v.getId());
            if (qr == null) {
                qr = vehicleQrs.save(new LabTransportVehicleQr(companyId, v.getId(),
                        AttendanceQrService.newToken(), support.now()));
            }
            return qrView(v, qr);
        }).toList();
    }

    @Transactional
    public VehicleQr reissueVehicleQr(Long vehicleId) {
        Long companyId = access.requireCompanyId();
        LabTransportVehicle vehicle = vehicles.findByIdAndCompanyId(vehicleId, companyId)
                .orElseThrow(() -> new CustomException("차량을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        LabTransportVehicleQr qr = vehicleQrs.findByVehicleIdAndCompanyId(vehicleId, companyId)
                .orElseGet(() -> new LabTransportVehicleQr(companyId, vehicleId, AttendanceQrService.newToken(),
                        support.now()));
        qr.reissue(AttendanceQrService.newToken(), support.now());
        return qrView(vehicle, vehicleQrs.save(qr));
    }

    private static VehicleQr qrView(LabTransportVehicle v, LabTransportVehicleQr qr) {
        String url = VEHICLE_QR_BASE + qr.getToken();
        return new VehicleQr(v.getId(), v.getVehicleNo(), v.getLabel(), v.isActive(), url, QrSvg.render(url));
    }

    // ---- 하루 보기 ----

    @Transactional
    public Day day(String dateText) {
        Long companyId = access.requireCompanyId();
        LocalDate date = parseDate(dateText);
        List<LabTransportCheck> rows = checks
                .findByCompanyIdAndCheckedAtGreaterThanEqualAndCheckedAtLessThanOrderByCheckedAtAscIdAsc(
                        companyId, date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        List<LabTransportTrip> dayTrips = trips.findByCompanyIdAndRunDateOrderByStartedAtAscIdAsc(companyId, date);

        Set<Long> memberIds = new HashSet<>(LabTransportAttendSupport.idsOf(dayTrips));
        rows.forEach(r -> memberIds.add(r.getMemberId()));
        Map<Long, String> names = support.membersByIds(memberIds).values().stream()
                .collect(Collectors.toMap(Member::getId, m -> m.getName() == null ? "" : m.getName()));

        List<CheckRow> checkRows = rows.stream().map(r -> checkRow(r, names)).toList();
        List<TripSummary> tripRows = dayTrips.stream().map(t -> support.summary(t, names)).toList();

        Map<Long, String> elderNames = elders.namesInCompany(companyId);
        List<HomeRow> homeRows = homes.findByCompanyId(companyId).stream()
                .map(h -> LabTransportAttendSupport.homeRow(h.getElderlyId(),
                        elderNames.getOrDefault(h.getElderlyId(), ""), h))
                .sorted(Comparator.comparing(HomeRow::elderlyName)).toList();
        return new Day(date.toString(), support.centerOf(companyId), checkRows, tripRows, homeRows);
    }

    private static CheckRow checkRow(LabTransportCheck c, Map<Long, String> names) {
        boolean fromPhoto = "PHOTO".equals(c.getLocationSource()) && c.getPhotoLatitude() != null;
        return new CheckRow(c.getId(), c.getMemberId(), names.getOrDefault(c.getMemberId(), ""),
                hhmm(c.getCheckedAt()), c.getMode(), c.getMethod(), c.getResult(), OK_RESULTS.contains(c.getResult()),
                c.getDistanceM(), c.getDetail(), c.getPhotoPath() != null,
                fromPhoto ? c.getPhotoLatitude() : c.getLatitude(),
                fromPhoto ? c.getPhotoLongitude() : c.getLongitude(), c.getLocationSource(), c.getTripId());
    }

    @Transactional(readOnly = true)
    public TripDetail tripDetail(Long id) {
        Long companyId = access.requireCompanyId();
        LabTransportTrip trip = trips.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new CustomException("운행을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        Map<Long, String> names = support.membersByIds(Set.of(trip.getMemberId())).values().stream()
                .collect(Collectors.toMap(Member::getId, m -> m.getName() == null ? "" : m.getName()));
        return support.detail(trip, names, elders.namesInCompany(companyId));
    }

    /** 사진 출근의 사진 — 저장소에서 읽어 data URL로 준다(웹 프록시가 JSON만 넘기기 때문) */
    @Transactional(readOnly = true)
    public PhotoView checkPhoto(Long id) {
        Long companyId = access.requireCompanyId();
        LabTransportCheck check = checks.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new CustomException("기록을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
        if (check.getPhotoPath() == null) {
            throw new CustomException("이 기록에는 사진이 없어요", HttpStatus.NOT_FOUND);
        }
        try {
            byte[] bytes = fileStorage.loadFile(check.getPhotoPath());
            return new PhotoView("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes));
        } catch (IOException e) {
            throw new CustomException("사진을 불러오지 못했어요", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            return support.now().toLocalDate();
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw LabValidation.bad("날짜는 YYYY-MM-DD 형식으로 알려 주세요");
        }
    }
}
