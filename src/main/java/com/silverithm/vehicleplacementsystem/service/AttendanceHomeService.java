package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.AddressHit;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto.ElderRef;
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
import com.silverithm.vehicleplacementsystem.entity.AttendanceSite;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.ElderHomeLocation;
import com.silverithm.vehicleplacementsystem.entity.Elderly;
import com.silverithm.vehicleplacementsystem.entity.EmployeeAttendance;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.AttendanceSiteRepository;
import com.silverithm.vehicleplacementsystem.repository.ElderHomeLocationRepository;
import com.silverithm.vehicleplacementsystem.repository.ElderRepository;
import com.silverithm.vehicleplacementsystem.util.GeoDistance;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 어르신 댁 출퇴근 (2026-12-06 숲속 요청) — "차량 코스는 고정인데 결석하시는 분 때문에 출근 위치가 매일 달라진다".
 * 기관이 켜면 모든 직원·관리자가, 위치가 있는 어르신 댁 중 가장 가까운 곳에서 반경 안이면 출퇴근이 된다.
 * (12/7 송영 담당 지정을 없앴다 — 숲속 송영 배차표가 10/21 뒤로 관리되지 않아, 지정에 묶으면 출퇴근이 막힌다)
 * 어르신 댁 위치는 주소(카카오 로컬)·관리자 지도·직원의 '댁 앞에서 등록' 세 길로 모인다.
 * 센터 안에서 잘못 누르면 AT_CENTER로 QR을 안내하고, 센터 자리를 어르신 댁으로 등록하지 못하게 막는다.
 * 기록은 QR과 같은 employee_attendance 행에 방식 HOME으로 쓴다({@link AttendanceQrService#record}).
 */
@Service
public class AttendanceHomeService {

    public static final Set<Integer> HOME_RADIUS_CHOICES = Set.of(100, 150, 200, 300);
    /** 댁 앞 등록은 위치를 정하는 일이라 출퇴근(150m)보다 엄하게 본다 */
    public static final double MAX_REGISTER_ACCURACY_M = 50;
    /** '주소로 한꺼번에 찾기' 한 번에 카카오에 묻는 최대 인원 — 요청이 너무 길어지지 않게 */
    public static final int GEOCODE_BATCH = 100;
    /** 엑셀로 주소 넣기 한 번에 받는 최대 줄 — 어르신 대량 등록(500명)과 같다 */
    public static final int IMPORT_MAX_ROWS = 500;
    /** elderly.home_address_name 평문 한도(암호문 열 길이 기준) */
    private static final int ADDRESS_MAX = 200;

    private final AttendanceQrService qr;
    private final AttendanceSiteRepository siteRepository;
    private final ElderHomeLocationRepository homeRepository;
    private final ElderRepository elderRepository;
    private final KakaoLocalClient kakao;

    public AttendanceHomeService(AttendanceQrService qr, AttendanceSiteRepository siteRepository,
                                 ElderHomeLocationRepository homeRepository, ElderRepository elderRepository,
                                 KakaoLocalClient kakao) {
        this.qr = qr;
        this.siteRepository = siteRepository;
        this.homeRepository = homeRepository;
        this.elderRepository = elderRepository;
        this.kakao = kakao;
    }

    // ───────────── 직원이 어르신 댁 근처에서 찍는다 ─────────────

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

        if (site == null || !site.isHomeCheckOn()) {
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
        if ((nearest == null || best > radius) && atCenter(site, lat, lng)) {
            // 센터에서 '어르신 댁에서'를 눌렀다 — QR로 안내하고 센터 자리를 댁으로 등록하지 못하게 한다
            return reject(person, now, time, "AT_CENTER", null, radius, null, null, false, lat, lng, accuracy);
        }
        if (nearest == null) {
            return reject(person, now, time, "NO_HOMES", null, radius, null, null, canRegister, lat, lng, accuracy);
        }
        Long elderId = nearest.getElderlyId();
        String name = names.get(elderId);
        if (best > radius) {
            return reject(person, now, time, "OUT_OF_RANGE", best, radius, elderId, name, canRegister, lat, lng,
                    accuracy, nearest);
        }
        boolean wantsCheckOut = request != null && "CHECK_OUT".equalsIgnoreCase(request.mode());
        AttendanceQrService.Recorded recorded = qr.record(person, now, wantsCheckOut, "HOME", best, elderId);
        qr.log(person, now, lat, lng, accuracy, best, recorded.result(), "HOME", elderId);
        EmployeeAttendance row = recorded.row();
        return new HomeCheckResponse(recorded.result(), time, best, radius, elderId, name, placeOf(name),
                AttendanceQrService.currentIn(row), AttendanceQrService.currentOut(row), canRegister,
                nearest.getLatitude(), nearest.getLongitude());
    }

    private HomeCheckResponse reject(AttendanceQrService.Person person, LocalDateTime now, String time, String code,
                                     Integer distance, int radius, Long elderId, String name, boolean canRegister,
                                     Double lat, Double lng, Double accuracy) {
        return reject(person, now, time, code, distance, radius, elderId, name, canRegister, lat, lng, accuracy,
                null);
    }

    private HomeCheckResponse reject(AttendanceQrService.Person person, LocalDateTime now, String time, String code,
                                     Integer distance, int radius, Long elderId, String name, boolean canRegister,
                                     Double lat, Double lng, Double accuracy, ElderHomeLocation nearest) {
        qr.log(person, now, lat, lng, accuracy, distance, code, "HOME", elderId);
        EmployeeAttendance row = qr.rowOf(person, now.toLocalDate());
        return new HomeCheckResponse(code, time, distance, radius, elderId, name, placeOf(name),
                AttendanceQrService.currentIn(row), AttendanceQrService.currentOut(row), canRegister,
                nearest == null ? null : nearest.getLatitude(), nearest == null ? null : nearest.getLongitude());
    }

    // ───────────── 직원이 댁 앞에서 위치를 등록한다 ─────────────

    /** 위치가 없는 어르신(이름순) — 직원이 '여기를 어르신 댁으로 등록'할 때 고른다 */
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
        if (atCenter(siteRepository.findByCompanyId(companyId).orElse(null), input.latitude(), input.longitude())) {
            throw new CustomException("센터 안에서는 어르신 댁으로 등록할 수 없어요", HttpStatus.BAD_REQUEST);
        }
        ElderHomeLocation home = new ElderHomeLocation(elder.getId(), companyId)
                .place(input.latitude(), input.longitude(), ElderHomeLocation.DRIVER, person.name(), qr.now());
        fillPlaceAddress(home);
        return row(elder, homeRepository.save(home));
    }

    private AttendanceQrService.Person requireRegistrar() {
        AttendanceQrService.Person person = qr.requirePerson();
        AttendanceSite site = siteRepository.findByCompanyId(person.company().getId()).orElse(null);
        if (site == null || !site.isHomeCheckOn() || !site.isHomeRegisterOn()) {
            throw new CustomException("기관에서 어르신 댁 위치 등록을 꺼 두었어요", HttpStatus.FORBIDDEN);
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
        fillPlaceAddress(home);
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

    /**
     * 엑셀로 어르신 댁 주소 넣기 (12/8 숲속 — 어르신 82분 모두 주소가 비어 '주소로 한꺼번에 찾기'가 안 먹혔다).
     * 이름으로 어르신을 찾고 주소를 카카오로 좌표로 바꾼다. save=false면 미리보기만, save=true면 OK 줄만 저장하고
     * 어르신 주소가 비어 있으면 올린 주소로 채운다. 동명이인은 누구인지 몰라 저장하지 않는다.
     */
    @Transactional
    public HomeImport importHomes(HomeImportRequest request) {
        WorkTaskAccess.Caller caller = qr.requireAdmin();
        List<HomeImportRow> input = request == null || request.rows() == null ? List.of() : request.rows();
        if (input.isEmpty()) {
            throw new CustomException("올릴 줄이 없어요. 어르신 이름과 주소를 적어 주세요", HttpStatus.BAD_REQUEST);
        }
        if (input.size() > IMPORT_MAX_ROWS) {
            throw new CustomException("한 번에 " + IMPORT_MAX_ROWS + "줄까지 올려 주세요", HttpStatus.BAD_REQUEST);
        }
        requireKakao();
        boolean save = request.save() != null && request.save();
        boolean overwrite = request.overwrite() != null && request.overwrite();
        Long companyId = caller.companyId();
        Map<String, List<Elderly>> byName = new HashMap<>();
        for (Elderly e : elders(companyId)) {
            byName.computeIfAbsent(nameKey(e.getName()), k -> new ArrayList<>()).add(e);
        }
        Map<Long, ElderHomeLocation> located = homeRepository.findByCompanyId(companyId).stream()
                .collect(Collectors.toMap(ElderHomeLocation::getElderlyId, Function.identity()));
        AttendanceSite site = siteRepository.findByCompanyId(companyId).orElse(null);
        Map<String, Optional<KakaoLocalClient.Place>> found = new HashMap<>();
        Set<Long> seen = new HashSet<>();
        List<HomeImportResult> out = new ArrayList<>();
        int ok = 0, skipped = 0, failed = 0, saved = 0;
        for (int i = 0; i < input.size(); i++) {
            HomeImportRow r = input.get(i);
            int rowNo = r == null || r.row() == null ? i + 1 : r.row();
            String name = r == null || r.name() == null ? "" : r.name().trim();
            String address = normalize(r == null ? null : r.address());
            List<Elderly> matches = byName.getOrDefault(nameKey(name), List.of());
            if (name.isEmpty() || matches.isEmpty()) {
                failed++;
                out.add(result(rowNo, name, address, "NO_ELDER", null, null, false, false, 0));
                continue;
            }
            if (matches.size() > 1) {
                failed++;
                out.add(result(rowNo, name, address, "DUPLICATE_NAME", null, null, false, false, matches.size()));
                continue;
            }
            Elderly elder = matches.get(0);
            if (!seen.add(elder.getId())) {
                skipped++;
                out.add(result(rowNo, name, address, "DUPLICATE_ROW", elder, null, false, false, 0));
                continue;
            }
            if (address.isEmpty()) {
                failed++;
                out.add(result(rowNo, name, address, "NO_ADDRESS", elder, null, false, false, 0));
                continue;
            }
            ElderHomeLocation existing = located.get(elder.getId());
            if (existing != null && !overwrite) {
                skipped++;
                out.add(result(rowNo, name, address, "ALREADY", elder, null, false, false, 0));
                continue;
            }
            Optional<KakaoLocalClient.Place> hit = found.computeIfAbsent(address, kakao::geocode);
            if (hit.isEmpty()) {
                failed++;
                out.add(result(rowNo, name, address, "NOT_FOUND", elder, null, false, false, 0));
                continue;
            }
            KakaoLocalClient.Place place = hit.get();
            if (atCenter(site, place.latitude(), place.longitude())) {
                // 센터 주소를 적은 줄 — 센터 자리는 어르신 댁이 될 수 없다(댁 앞 등록과 같은 규칙)
                failed++;
                out.add(result(rowNo, name, address, "AT_CENTER", elder, place, false, false, 0));
                continue;
            }
            ok++;
            boolean replaced = existing != null;
            if (save) {
                ElderHomeLocation home = existing != null ? existing
                        : new ElderHomeLocation(elder.getId(), companyId);
                home.place(place.latitude(), place.longitude(), ElderHomeLocation.ADDRESS, caller.name(), qr.now());
                located.put(elder.getId(), homeRepository.save(home));
                if (address.length() <= ADDRESS_MAX && elder.fillHomeAddressNameIfEmpty(address)) {
                    elderRepository.save(elder);
                }
                saved++;
            }
            out.add(result(rowNo, name, address, "OK", elder, place, replaced, save, 0));
        }
        return new HomeImport(save, input.size(), ok, skipped, failed, saved, out);
    }

    private static HomeImportResult result(int row, String name, String address, String code, Elderly elder,
                                           KakaoLocalClient.Place place, boolean replaced, boolean saved,
                                           int sameName) {
        return new HomeImportResult(row, name, address, code, elder == null ? null : elder.getId(),
                elder == null ? null : elder.getName(), place == null ? null : place.label(),
                place == null ? null : place.latitude(), place == null ? null : place.longitude(), replaced, saved,
                sameName);
    }

    /** 이름 맞추기 — 띄어쓰기와 끝의 '어르신'·'님'은 빼고 본다("김 순자 어르신" = "김순자") */
    static String nameKey(String name) {
        if (name == null) {
            return "";
        }
        String key = name.replaceAll("\\s+", "");
        key = key.replaceAll("(어르신|님)$", "");
        return key;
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

    // ───────────── 관리자: 설정 ─────────────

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
        return settingsView(company, site);
    }

    private HomeSettings settingsView(Company company, AttendanceSite site) {
        return new HomeSettings(site.isHomeCheckOn(), site.getHomeRadiusM(), site.isHomeRegisterOn());
    }

    /** 센터 위치가 정해져 있고 그 반경(QR 출퇴근 반경) 안이면 센터 안으로 본다 */
    static boolean atCenter(AttendanceSite site, Double lat, Double lng) {
        if (site == null || site.getLatitude() == null || site.getLongitude() == null || !validCoord(lat, lng)) {
            return false;
        }
        return GeoDistance.meters(lat, lng, site.getLatitude(), site.getLongitude()) <= site.getRadiusM();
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
                h == null ? null : h.getSetAt(), placeAddressOf(h));
    }

    /** 자리 주소 — 아직 안 찾았거나 못 찾았으면 null */
    private static String placeAddressOf(ElderHomeLocation h) {
        return h == null || h.getPlaceAddress() == null || h.getPlaceAddress().isBlank() ? null : h.getPlaceAddress();
    }

    /** 지도·댁 앞에서 정한 자리의 주소를 카카오로 찾아 적는다. 실패하면 비워 두고 뒤에서 다시 찾는다 */
    private void fillPlaceAddress(ElderHomeLocation home) {
        kakao.reverse(home.getLatitude(), home.getLongitude()).ifPresent(home::withPlaceAddress);
    }

    /**
     * 자리 주소가 아직 없는 댁을 조금씩 채운다(옛 자리·카카오가 잠깐 실패했던 자리). 1분마다 40곳까지.
     * 카카오 호출이 실패하면 이번 차례는 멈춘다.
     */
    @Transactional
    public int backfillPlaceAddresses() {
        if (!kakao.ready()) {
            return 0;
        }
        int filled = 0;
        for (ElderHomeLocation h : homeRepository.findTop40ByPlaceAddressIsNull()) {
            Optional<String> address = kakao.reverse(h.getLatitude(), h.getLongitude());
            if (address.isEmpty()) {
                break;
            }
            homeRepository.save(h.withPlaceAddress(address.get()));
            filled++;
        }
        return filled;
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
