package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.AddressHit;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.ElderRef;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.GeocodeAll;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HereInput;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeCheckRequest;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeCheckResponse;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeInput;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeRow;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeSettings;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.HomeSettingsInput;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.Homes;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.Person;
import com.silverithm.vehicleplacementsystem.entity.AttendanceSite;
import com.silverithm.vehicleplacementsystem.entity.AttendanceTransportStaff;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.ElderHomeLocation;
import com.silverithm.vehicleplacementsystem.entity.Elderly;
import com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.AttendanceSiteRepository;
import com.silverithm.vehicleplacementsystem.repository.AttendanceTransportStaffRepository;
import com.silverithm.vehicleplacementsystem.repository.ElderHomeLocationRepository;
import com.silverithm.vehicleplacementsystem.repository.ElderRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.util.GeoDistance;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 어르신 댁 출퇴근 (2026-12-06 숲속 요청) — "차량 코스는 고정인데 결석하시는 분 때문에 출근 위치가 매일 달라진다".
 * 송영 담당은 위치가 있는 어르신 댁 중 가장 가까운 곳에서 반경 안이면 출퇴근이 된다.
 * 어르신 댁 위치는 주소(카카오 로컬)·관리자 지도·송영 담당의 '댁 앞에서 등록' 세 길로 모인다.
 * 기록은 QR과 같은 employee_attendance 행에 방식 HOME으로 쓴다({@link AttendanceQrService#record}).
 */
@Service
public class AttendanceHomeService {

    public static final Set<Integer> HOME_RADIUS_CHOICES = Set.of(100, 150, 200, 300);
    /** 댁 앞 등록은 위치를 정하는 일이라 출퇴근(150m)보다 엄하게 본다 */
    public static final double MAX_REGISTER_ACCURACY_M = 50;
    /** '주소로 한꺼번에 찾기' 한 번에 카카오에 묻는 최대 인원 — 요청이 너무 길어지지 않게 */
    public static final int GEOCODE_BATCH = 100;

    private final AttendanceQrService qr;
    private final AttendanceSiteRepository siteRepository;
    private final AttendanceTransportStaffRepository staffRepository;
    private final ElderHomeLocationRepository homeRepository;
    private final ElderRepository elderRepository;
    private final MemberRepository memberRepository;
    private final KakaoLocalClient kakao;

    public AttendanceHomeService(AttendanceQrService qr, AttendanceSiteRepository siteRepository,
                                 AttendanceTransportStaffRepository staffRepository,
                                 ElderHomeLocationRepository homeRepository, ElderRepository elderRepository,
                                 MemberRepository memberRepository, KakaoLocalClient kakao) {
        this.qr = qr;
        this.siteRepository = siteRepository;
        this.staffRepository = staffRepository;
        this.homeRepository = homeRepository;
        this.elderRepository = elderRepository;
        this.memberRepository = memberRepository;
        this.kakao = kakao;
    }

    // ───────────── 송영 담당이 댁 근처에서 찍는다 ─────────────

    @Transactional
    public HomeCheckResponse homeCheck(HomeCheckRequest request) {
        AttendanceQrService.Person person = qr.requirePerson();
        Long companyId = person.company().getId();
        LocalDateTime now = qr.now();
        String time = now.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
        AttendanceSite site = siteRepository.findByCompanyId(companyId).orElse(null);
        int radius = site == null ? AttendanceSite.DEFAULT_HOME_RADIUS_M : site.getHomeRadiusM();
        Double lat = request == null ? null : request.latitude();
        Double lng = request == null ? null : request.longitude();
        Double accuracy = request == null ? null : request.accuracyM();

        if (site == null || !site.isHomeCheckOn() || !staffRepository.existsByCompanyIdAndPersonKey(companyId,
                person.key())) {
            return reject(person, now, time, "NOT_ALLOWED", null, radius, null, null, false, lat, lng, accuracy);
        }
        boolean canRegister = site.isHomeRegisterOn() && hasUnregistered(companyId);
        if (!validCoord(lat, lng) || accuracy == null || accuracy > AttendanceQrService.MAX_ACCURACY_M) {
            return reject(person, now, time, "LOW_ACCURACY", null, radius, null, null, canRegister, lat, lng,
                    accuracy);
        }
        Map<Long, String> names = elderNames(companyId);
        ElderHomeLocation nearest = null;
        int best = Integer.MAX_VALUE;
        for (ElderHomeLocation h : homeRepository.findByCompanyId(companyId)) {
            if (!names.containsKey(h.getElderlyId())) {
                continue; // 지워졌거나 다른 기관으로 간 어르신
            }
            int d = GeoDistance.meters(lat, lng, h.getLatitude(), h.getLongitude());
            if (d < best) {
                best = d;
                nearest = h;
            }
        }
        if (nearest == null) {
            return reject(person, now, time, "NO_HOMES", null, radius, null, null, canRegister, lat, lng, accuracy);
        }
        Long elderId = nearest.getElderlyId();
        String name = names.get(elderId);
        if (best > radius) {
            return reject(person, now, time, "OUT_OF_RANGE", best, radius, elderId, name, canRegister, lat, lng,
                    accuracy);
        }
        boolean wantsCheckOut = request != null && "CHECK_OUT".equalsIgnoreCase(request.mode());
        AttendanceQrService.Recorded recorded = qr.record(person, now, wantsCheckOut, "HOME", best, elderId);
        qr.log(person, now, lat, lng, accuracy, best, recorded.result(), "HOME", elderId);
        EmployeeAttendance row = recorded.row();
        return new HomeCheckResponse(recorded.result(), time, best, radius, elderId, name, placeOf(name),
                AttendanceQrService.hhmm(row == null ? null : row.getCheckInTime()),
                AttendanceQrService.hhmm(row == null ? null : row.getCheckOutTime()), canRegister);
    }

    private HomeCheckResponse reject(AttendanceQrService.Person person, LocalDateTime now, String time, String code,
                                     Integer distance, int radius, Long elderId, String name, boolean canRegister,
                                     Double lat, Double lng, Double accuracy) {
        qr.log(person, now, lat, lng, accuracy, distance, code, "HOME", elderId);
        EmployeeAttendance row = qr.rowOf(person, now.toLocalDate());
        return new HomeCheckResponse(code, time, distance, radius, elderId, name, placeOf(name),
                AttendanceQrService.hhmm(row == null ? null : row.getCheckInTime()),
                AttendanceQrService.hhmm(row == null ? null : row.getCheckOutTime()), canRegister);
    }

    // ───────────── 송영 담당이 댁 앞에서 위치를 등록한다 ─────────────

    /** 위치가 없는 어르신(이름순) — 송영 담당이 '여기를 어르신 댁으로 등록'할 때 고른다 */
    @Transactional(readOnly = true)
    public List<ElderRef> unregistered() {
        AttendanceQrService.Person person = requireRegistrar();
        Long companyId = person.company().getId();
        Set<Long> located = homeRepository.findByCompanyId(companyId).stream()
                .map(ElderHomeLocation::getElderlyId).collect(Collectors.toSet());
        return elders(companyId).stream()
                .filter(e -> !located.contains(e.getId()))
                .map(e -> new ElderRef(e.getId(), e.getName()))
                .toList();
    }

    @Transactional
    public HomeRow registerHere(Long elderlyId, HereInput input) {
        AttendanceQrService.Person person = requireRegistrar();
        Long companyId = person.company().getId();
        Elderly elder = elderInCompany(companyId, elderlyId);
        if (input == null || !validCoord(input.latitude(), input.longitude()) || input.accuracyM() == null) {
            throw new CustomException("위치를 받지 못했어요. 다시 눌러 주세요", HttpStatus.BAD_REQUEST);
        }
        if (input.accuracyM() > MAX_REGISTER_ACCURACY_M) {
            throw new CustomException("위치가 정확하지 않아요(±" + Math.round(input.accuracyM())
                    + "m). 건물 밖에서 잠시 기다렸다가 다시 눌러 주세요", HttpStatus.BAD_REQUEST);
        }
        if (homeRepository.existsById(elder.getId())) {
            throw new CustomException("이미 위치가 있어요. 바꾸려면 관리자에게 말씀해 주세요", HttpStatus.CONFLICT);
        }
        ElderHomeLocation home = new ElderHomeLocation(elder.getId(), companyId)
                .place(input.latitude(), input.longitude(), ElderHomeLocation.DRIVER, person.name(), qr.now());
        return row(elder, homeRepository.save(home));
    }

    private AttendanceQrService.Person requireRegistrar() {
        AttendanceQrService.Person person = qr.requirePerson();
        AttendanceSite site = siteRepository.findByCompanyId(person.company().getId()).orElse(null);
        if (site == null || !site.isHomeCheckOn() || !site.isHomeRegisterOn()
                || !staffRepository.existsByCompanyIdAndPersonKey(person.company().getId(), person.key())) {
            throw new CustomException("송영 담당만 어르신 댁 위치를 등록할 수 있어요", HttpStatus.FORBIDDEN);
        }
        return person;
    }

    // ───────────── 관리자: 어르신 댁 위치 ─────────────

    @Transactional(readOnly = true)
    public Homes homes() {
        Company company = qr.requireAdmin().company();
        Long companyId = company.getId();
        Map<Long, ElderHomeLocation> located = homeRepository.findByCompanyId(companyId).stream()
                .collect(Collectors.toMap(ElderHomeLocation::getElderlyId, Function.identity()));
        List<HomeRow> rows = new ArrayList<>();
        int count = 0;
        for (Elderly e : elders(companyId)) {
            ElderHomeLocation h = located.get(e.getId());
            if (h != null) {
                count++;
            }
            rows.add(row(e, h));
        }
        // 위치 없는 분 먼저(채울 일이 먼저 보이게), 그다음 이름순
        rows.sort(Comparator.comparing((HomeRow r) -> r.latitude() != null)
                .thenComparing(r -> r.name() == null ? "" : r.name()));
        int radius = siteRepository.findByCompanyId(companyId).map(AttendanceSite::getHomeRadiusM)
                .orElse(AttendanceSite.DEFAULT_HOME_RADIUS_M);
        return new Homes(radius, rows.size(), count, rows);
    }

    @Transactional
    public HomeRow placeHome(Long elderlyId, HomeInput input) {
        WorkTaskAccess.Caller caller = qr.requireAdmin();
        Elderly elder = elderInCompany(caller.companyId(), elderlyId);
        if (input == null || !validCoord(input.latitude(), input.longitude())) {
            throw new CustomException("위도·경도를 올바르게 입력해 주세요", HttpStatus.BAD_REQUEST);
        }
        ElderHomeLocation home = homeRepository.findById(elder.getId())
                .orElseGet(() -> new ElderHomeLocation(elder.getId(), caller.companyId()));
        home.place(input.latitude(), input.longitude(), ElderHomeLocation.MAP, caller.name(), qr.now());
        return row(elder, homeRepository.save(home));
    }

    @Transactional
    public void clearHome(Long elderlyId) {
        WorkTaskAccess.Caller caller = qr.requireAdmin();
        Elderly elder = elderInCompany(caller.companyId(), elderlyId);
        homeRepository.findById(elder.getId()).ifPresent(homeRepository::delete);
    }

    /** 주소는 있는데 위치가 없는 분을 한꺼번에 찾는다 */
    @Transactional
    public GeocodeAll geocodeAll() {
        WorkTaskAccess.Caller caller = qr.requireAdmin();
        requireKakao();
        Long companyId = caller.companyId();
        Set<Long> located = homeRepository.findByCompanyId(companyId).stream()
                .map(ElderHomeLocation::getElderlyId).collect(Collectors.toSet());
        int found = 0, failed = 0, skipped = 0, remaining = 0;
        for (Elderly e : elders(companyId)) {
            String address = e.getHomeAddressName();
            if (located.contains(e.getId()) || address == null || address.isBlank()) {
                skipped++;
                continue;
            }
            if (found + failed >= GEOCODE_BATCH) {
                remaining++;
                continue;
            }
            var hit = kakao.geocode(address);
            if (hit.isEmpty()) {
                failed++;
                continue;
            }
            homeRepository.save(new ElderHomeLocation(e.getId(), companyId)
                    .place(hit.get().latitude(), hit.get().longitude(), ElderHomeLocation.ADDRESS, caller.name(),
                            qr.now()));
            found++;
        }
        return new GeocodeAll(found, failed, skipped, remaining);
    }

    @Transactional(readOnly = true)
    public List<AddressHit> addressSearch(String q) {
        qr.requireAdmin();
        requireKakao();
        if (KakaoLocalClient.cleanQuery(q) == null) {
            throw new CustomException("찾을 주소나 장소 이름을 2자 이상 100자 이하로 적어 주세요", HttpStatus.BAD_REQUEST);
        }
        try {
            return kakao.search(q).stream()
                    .map(p -> new AddressHit(p.label(), p.address(), p.latitude(), p.longitude())).toList();
        } catch (RuntimeException e) {
            throw new CustomException("주소를 찾지 못했어요. 잠시 뒤에 다시 해 주세요", HttpStatus.BAD_GATEWAY);
        }
    }

    private void requireKakao() {
        if (!kakao.ready()) {
            throw new CustomException("주소 찾기를 아직 쓸 수 없어요", HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    /**
     * 어르신 주소가 저장된 뒤 — 새로 생기거나 바뀌었으면 좌표를 찾아 ADDRESS로 넣는다.
     * 바뀌었는데 못 찾으면 옛 위치를 지운다(이사 뒤 옛 집에서 출근이 되면 안 된다). 그대로면 건드리지 않는다.
     */
    @Transactional
    public void onAddressSaved(Elderly elder, String before, String after, String by) {
        if (elder == null || elder.getId() == null) {
            return;
        }
        String was = normalize(before);
        String now = normalize(after);
        if (was.equals(now)) {
            return;
        }
        Long companyId = companyIdOf(elder);
        if (companyId == null) {
            return;
        }
        if (now.isEmpty()) {
            homeRepository.findById(elder.getId())
                    .filter(h -> ElderHomeLocation.ADDRESS.equals(h.getSource()))
                    .ifPresent(homeRepository::delete);
            return;
        }
        var hit = kakao.geocode(after);
        if (hit.isEmpty()) {
            homeRepository.findById(elder.getId()).ifPresent(homeRepository::delete);
            return;
        }
        ElderHomeLocation home = homeRepository.findById(elder.getId())
                .orElseGet(() -> new ElderHomeLocation(elder.getId(), companyId));
        homeRepository.save(home.place(hit.get().latitude(), hit.get().longitude(), ElderHomeLocation.ADDRESS, by,
                qr.now()));
    }

    // ───────────── 관리자: 설정·송영 담당 ─────────────

    @Transactional
    public HomeSettings settings() {
        Company company = qr.requireAdmin().company();
        return settingsView(company, qr.siteOf(company));
    }

    @Transactional
    public HomeSettings updateSettings(HomeSettingsInput input) {
        WorkTaskAccess.Caller caller = qr.requireAdmin();
        Company company = caller.company();
        AttendanceSite site = qr.siteOf(company);
        if (input == null) {
            throw new CustomException("설정을 알려 주세요", HttpStatus.BAD_REQUEST);
        }
        int radius = input.homeRadiusM() == null ? site.getHomeRadiusM() : input.homeRadiusM();
        if (!HOME_RADIUS_CHOICES.contains(radius)) {
            throw new CustomException("반경은 100·150·200·300m 중에서 골라 주세요", HttpStatus.BAD_REQUEST);
        }
        site.updateHomeCheck(input.homeCheckOn() == null ? site.isHomeCheckOn() : input.homeCheckOn(), radius,
                input.homeRegisterOn() == null ? site.isHomeRegisterOn() : input.homeRegisterOn(), caller.name());
        siteRepository.save(site);
        if (input.staff() != null) {
            Set<String> allowed = qr.peopleOf(company, activeMembers(company)).stream()
                    .map(AttendanceQrService.Person::key).collect(Collectors.toSet());
            Set<String> wanted = new LinkedHashSet<>();
            for (String key : input.staff()) {
                if (key == null || !allowed.contains(key.trim())) {
                    throw new CustomException("송영 담당으로 고를 수 없는 사람이 있어요", HttpStatus.BAD_REQUEST);
                }
                wanted.add(key.trim());
            }
            staffRepository.deleteAllInCompany(company.getId());
            LocalDateTime now = qr.now();
            wanted.forEach(k -> staffRepository.save(new AttendanceTransportStaff(company.getId(), k, now)));
        }
        return settingsView(company, site);
    }

    private HomeSettings settingsView(Company company, AttendanceSite site) {
        List<Person> people = qr.peopleOf(company, activeMembers(company)).stream()
                .map(p -> new Person(p.key(), p.name(), p.position(), p.admin())).toList();
        Set<String> present = people.stream().map(Person::personId).collect(Collectors.toSet());
        // 그만둔 직원은 송영 담당 목록에서도 빠져 보인다(행은 다음 저장 때 지워진다)
        List<String> staff = staffRepository.findByCompanyIdOrderByIdAsc(company.getId()).stream()
                .map(AttendanceTransportStaff::getPersonKey).filter(present::contains).toList();
        return new HomeSettings(site.isHomeCheckOn(), site.getHomeRadiusM(), site.isHomeRegisterOn(), staff, people);
    }

    private List<Member> activeMembers(Company company) {
        return memberRepository.findByCompanyAndStatus(company, Member.MemberStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(m -> m.getName() == null ? "" : m.getName())).toList();
    }

    // ───────────── 도우미 ─────────────

    /** 기관 어르신(레거시 user 연결 포함), 이름순 — 이름은 암호화 열이라 읽은 뒤 정렬한다 */
    private List<Elderly> elders(Long companyId) {
        return elderRepository.findAllInCompanyScope(companyId).stream()
                .sorted(Comparator.comparing(e -> e.getName() == null ? "" : e.getName()))
                .toList();
    }

    private Map<Long, String> elderNames(Long companyId) {
        Map<Long, String> out = new java.util.LinkedHashMap<>();
        elders(companyId).forEach(e -> out.put(e.getId(), e.getName()));
        return out;
    }

    private boolean hasUnregistered(Long companyId) {
        Set<Long> located = homeRepository.findByCompanyId(companyId).stream()
                .map(ElderHomeLocation::getElderlyId).collect(Collectors.toSet());
        return elders(companyId).stream().anyMatch(e -> !located.contains(e.getId()));
    }

    private Elderly elderInCompany(Long companyId, Long elderlyId) {
        if (elderlyId == null) {
            throw new CustomException("어르신을 알려 주세요", HttpStatus.BAD_REQUEST);
        }
        return elderRepository.findById(elderlyId)
                .filter(e -> companyId.equals(companyIdOf(e)))
                .orElseThrow(() -> new CustomException("어르신을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
    }

    private static Long companyIdOf(Elderly e) {
        if (e.getCompany() != null) {
            return e.getCompany().getId();
        }
        return e.getUser() != null && e.getUser().getCompany() != null ? e.getUser().getCompany().getId() : null;
    }

    private static HomeRow row(Elderly e, ElderHomeLocation h) {
        return new HomeRow(e.getId(), e.getName(), e.getHomeAddressName(),
                h == null ? null : h.getLatitude(), h == null ? null : h.getLongitude(),
                h == null ? null : h.getSource(), h == null ? null : h.getSetByName(),
                h == null ? null : h.getSetAt());
    }

    private static String placeOf(String name) {
        return name == null || name.isBlank() ? null : name + " 어르신 댁";
    }

    private static boolean validCoord(Double lat, Double lng) {
        return lat != null && lng != null && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180
                && !(lat == 0 && lng == 0);
    }

    private static String normalize(String address) {
        return address == null ? "" : address.replaceAll("\\s+", " ").trim();
    }
}
