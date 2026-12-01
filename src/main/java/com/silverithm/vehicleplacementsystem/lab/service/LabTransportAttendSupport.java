package com.silverithm.vehicleplacementsystem.lab.service;

import com.silverithm.vehicleplacementsystem.entity.AttendanceSite;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.Center;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.HomeRow;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.StopRow;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.TripDetail;
import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.TripSummary;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportAttendSettings;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportHome;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTrip;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTripPoint;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportTripStop;
import com.silverithm.vehicleplacementsystem.lab.entity.LabTransportVehicle;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportAttendSettingsRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportTripPointRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportTripStopRepository;
import com.silverithm.vehicleplacementsystem.lab.repository.LabTransportVehicleRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.service.AttendanceQrService;
import com.silverithm.vehicleplacementsystem.util.GeoDistance;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 송영 출퇴근의 관리자 화면과 기사 화면이 함께 쓰는 도우미 — 시계, 설정, 센터 위치, 운행·정류·댁 모양 만들기.
 * 시계는 테스트에서 고정할 수 있다(AttendanceQrService와 같은 방식).
 */
@Component
public class LabTransportAttendSupport {

    static final ZoneId SEOUL = AttendanceQrService.SEOUL;
    static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    static final DateTimeFormatter HHMMSS = DateTimeFormatter.ofPattern("HH:mm:ss");
    /** 휴대폰 위치 정확도 한도 — 사무실 QR과 같다 */
    static final double MAX_ACCURACY_M = AttendanceQrService.MAX_ACCURACY_M;
    /** 운행 점·댁 등록처럼 오래 남는 좌표에 요구하는 정확도 */
    static final double MAX_TRACK_ACCURACY_M = 100;

    private final LabTransportAttendSettingsRepository settingsRepository;
    private final LabTransportTripPointRepository pointRepository;
    private final LabTransportTripStopRepository stopRepository;
    private final LabTransportVehicleRepository vehicleRepository;
    private final CompanyRepository companyRepository;
    private final MemberRepository memberRepository;
    private final AttendanceQrService attendanceQrService;
    private Clock clock = Clock.system(SEOUL);

    public LabTransportAttendSupport(LabTransportAttendSettingsRepository settingsRepository,
                                     LabTransportTripPointRepository pointRepository,
                                     LabTransportTripStopRepository stopRepository,
                                     LabTransportVehicleRepository vehicleRepository,
                                     CompanyRepository companyRepository, MemberRepository memberRepository,
                                     AttendanceQrService attendanceQrService) {
        this.settingsRepository = settingsRepository;
        this.pointRepository = pointRepository;
        this.stopRepository = stopRepository;
        this.vehicleRepository = vehicleRepository;
        this.companyRepository = companyRepository;
        this.memberRepository = memberRepository;
        this.attendanceQrService = attendanceQrService;
    }

    /** 테스트에서 시각을 고정한다 */
    void useClock(Clock clock) {
        this.clock = clock;
    }

    LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /** 처음 부르면 기본값으로 만든다 */
    LabTransportAttendSettings settingsOf(Long companyId) {
        return settingsRepository.findByCompanyId(companyId)
                .orElseGet(() -> settingsRepository.save(new LabTransportAttendSettings(companyId)));
    }

    Company companyOf(Long companyId) {
        return companyRepository.findById(companyId)
                .orElseThrow(() -> new CustomException("기관을 찾을 수 없습니다", HttpStatus.NOT_FOUND));
    }

    /** 출퇴근 장소(센터). 좌표가 아직 없으면 null */
    Center centerOf(Long companyId) {
        AttendanceSite site = attendanceQrService.siteOf(companyOf(companyId));
        if (!site.isConfigured()) {
            return null;
        }
        return new Center(site.getLatitude(), site.getLongitude(), site.getRadiusM(), site.getAddressLabel());
    }

    Map<Long, Member> membersByIds(Set<Long> ids) {
        Map<Long, Member> map = new HashMap<>();
        if (!ids.isEmpty()) {
            memberRepository.findAllById(ids).forEach(m -> map.put(m.getId(), m));
        }
        return map;
    }

    static String hhmm(LocalDateTime time) {
        return time == null ? null : time.format(HHMM);
    }

    static String hhmm(java.time.LocalTime time) {
        return time == null ? null : time.format(HHMM);
    }

    static boolean validCoord(Double lat, Double lng) {
        return lat != null && lng != null && !lat.isNaN() && !lng.isNaN()
                && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180;
    }

    static HomeRow homeRow(Long elderlyId, String name, LabTransportHome home) {
        if (home == null) {
            return new HomeRow(elderlyId, name, false, null, null, null, null, null, null);
        }
        return new HomeRow(elderlyId, name, true, home.getLatitude(), home.getLongitude(), home.getAccuracyM(),
                home.getSource(), home.getSetByName(), home.getSetAt() == null ? null : home.getSetAt().toString());
    }

    StopRow stopRow(LabTransportTripStop stop, Map<Long, String> elderNames) {
        return new StopRow(stop.getId(), stop.getElderlyId(), elderNames.getOrDefault(stop.getElderlyId(), ""),
                stop.getKind(), hhmm(stop.getStopAt()), stop.getLatitude(), stop.getLongitude());
    }

    /** 운행 한 건의 요약 — 점·정류·차량·기사 이름을 읽어 만든다 */
    TripSummary summary(LabTransportTrip trip, Map<Long, String> memberNames) {
        List<LabTransportTripPoint> points = pointRepository.findByTripIdOrderByRecordedAtAscIdAsc(trip.getId());
        int stops = stopRepository.findByTripIdOrderByStopAtAscIdAsc(trip.getId()).size();
        return summaryOf(trip, points, stops, memberNames);
    }

    TripSummary summaryOf(LabTransportTrip trip, List<LabTransportTripPoint> points, int stopCount,
                          Map<Long, String> memberNames) {
        LabTransportVehicle vehicle = trip.getVehicleId() == null ? null
                : vehicleRepository.findById(trip.getVehicleId()).orElse(null);
        return new TripSummary(trip.getId(), trip.getMemberId(), memberNames.getOrDefault(trip.getMemberId(), ""),
                trip.getDirection(), trip.getVehicleId(), vehicle == null ? null : vehicle.getVehicleNo(),
                vehicle == null ? null : vehicle.getLabel(), trip.getRunDate().toString(),
                hhmm(trip.getStartedAt()), hhmm(trip.getEndedAt()), trip.isActive(), points.size(),
                distanceOf(trip, points), stopCount, pair(trip.getStartLat(), trip.getStartLng()),
                pair(trip.getEndLat(), trip.getEndLng()));
    }

    TripDetail detail(LabTransportTrip trip, Map<Long, String> memberNames, Map<Long, String> elderNames) {
        List<LabTransportTripPoint> points = pointRepository.findByTripIdOrderByRecordedAtAscIdAsc(trip.getId());
        List<LabTransportTripStop> stops = stopRepository.findByTripIdOrderByStopAtAscIdAsc(trip.getId());
        TripSummary s = summaryOf(trip, points, stops.size(), memberNames);
        List<List<Object>> line = new ArrayList<>();
        for (LabTransportTripPoint p : points) {
            line.add(List.of(p.getLatitude(), p.getLongitude(), p.getRecordedAt().format(HHMMSS)));
        }
        return new TripDetail(s.id(), s.memberId(), s.memberName(), s.direction(), s.vehicleId(), s.vehicleNo(),
                s.vehicleLabel(), s.runDate(), s.startedAt(), s.endedAt(), s.active(), s.pointCount(),
                s.distanceM(), s.stopCount(), s.start(), s.end(), line,
                stops.stream().map(st -> stopRow(st, elderNames)).toList());
    }

    private static List<Double> pair(Double lat, Double lng) {
        return lat == null || lng == null ? null : List.of(lat, lng);
    }

    /** 시작·점들·끝을 이은 거리의 합(m) */
    static int distanceOf(LabTransportTrip trip, List<LabTransportTripPoint> points) {
        List<double[]> line = new ArrayList<>();
        if (trip.getStartLat() != null && trip.getStartLng() != null) {
            line.add(new double[] {trip.getStartLat(), trip.getStartLng()});
        }
        for (LabTransportTripPoint p : points) {
            line.add(new double[] {p.getLatitude(), p.getLongitude()});
        }
        if (trip.getEndLat() != null && trip.getEndLng() != null) {
            line.add(new double[] {trip.getEndLat(), trip.getEndLng()});
        }
        long sum = 0;
        for (int i = 1; i < line.size(); i++) {
            sum += GeoDistance.meters(line.get(i - 1)[0], line.get(i - 1)[1], line.get(i)[0], line.get(i)[1]);
        }
        return (int) sum;
    }

    static Set<Long> idsOf(List<LabTransportTrip> trips) {
        Set<Long> ids = new HashSet<>();
        trips.forEach(t -> ids.add(t.getMemberId()));
        return ids;
    }
}
