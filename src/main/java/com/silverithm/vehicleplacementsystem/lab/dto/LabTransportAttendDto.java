package com.silverithm.vehicleplacementsystem.lab.dto;

import java.util.List;

/**
 * 송영 출퇴근(실험) 요청·응답. 모양은 웹과 맞춘 계약서(.unlazy/transport-attend/CONTRACT.md)를 따른다.
 * 시각은 'HH:mm' 문자열, 좌표 쌍은 [위도, 경도] 배열이다.
 */
public final class LabTransportAttendDto {

    private LabTransportAttendDto() {
    }

    // ---- 설정 ----

    public record Center(double latitude, double longitude, int radiusM, String label) {
    }

    public record MemberLite(Long id, String name, String position) {
    }

    public record Settings(boolean homeOn, boolean photoOn, boolean freeOn, boolean vehicleQrOn, boolean tripOn,
                           int homeRadiusM, int areaKm, boolean tripAttendance, List<Long> freeMemberIds,
                           List<MemberLite> members, Center center, String driveUrl, String driveQrSvg,
                           int homeCount, int elderCount, String updatedAt, String updatedByName) {
    }

    /** 빠진(null) 값은 지금 값을 그대로 둔다 */
    public record SettingsInput(Boolean homeOn, Boolean photoOn, Boolean freeOn, Boolean vehicleQrOn,
                                Boolean tripOn, Integer homeRadiusM, Integer areaKm, Boolean tripAttendance,
                                List<Long> freeMemberIds) {
    }

    // ---- 어르신 댁 · 차량 QR ----

    public record HomeInput(Double latitude, Double longitude) {
    }

    public record HomeRow(Long elderlyId, String elderlyName, boolean registered, Double latitude, Double longitude,
                          Double accuracyM, String source, String setByName, String setAt) {
    }

    public record VehicleQr(Long vehicleId, String vehicleNo, String label, boolean active, String url,
                            String qrSvg) {
    }

    // ---- 하루 보기 ----

    public record CheckRow(Long id, Long memberId, String memberName, String at, String mode, String method,
                           String result, boolean ok, Integer distanceM, String detail, boolean hasPhoto,
                           Double latitude, Double longitude, String locationSource, Long tripId) {
    }

    public record TripSummary(Long id, Long memberId, String memberName, String direction, Long vehicleId,
                              String vehicleNo, String vehicleLabel, String runDate, String startedAt,
                              String endedAt, boolean active, int pointCount, int distanceM, int stopCount,
                              List<Double> start, List<Double> end) {
    }

    public record StopRow(Long id, Long elderlyId, String elderlyName, String kind, String at, Double latitude,
                          Double longitude) {
    }

    /** TripSummary의 모든 칸에 점과 정류를 더한 것 (계약서의 extends를 평평하게 펼쳤다) */
    public record TripDetail(Long id, Long memberId, String memberName, String direction, Long vehicleId,
                             String vehicleNo, String vehicleLabel, String runDate, String startedAt,
                             String endedAt, boolean active, int pointCount, int distanceM, int stopCount,
                             List<Double> start, List<Double> end, List<List<Object>> points,
                             List<StopRow> stops) {
    }

    public record Day(String date, Center center, List<CheckRow> checks, List<TripSummary> trips,
                      List<HomeRow> homes) {
    }

    public record PhotoView(String dataUrl) {
    }

    // ---- 기사 화면 ----

    public record Methods(boolean home, boolean photo, boolean free, boolean vehicleQr, boolean trip) {
    }

    public record VehicleLite(Long id, String vehicleNo, String label) {
    }

    public record ElderLite(Long id, String name, boolean hasHome) {
    }

    public record DriveMe(String name, String today, String checkInTime, String checkInMethod,
                          String checkOutTime, String checkOutMethod, Methods methods, int homeRadiusM,
                          int areaKm, boolean tripAttendance, VehicleLite vehicle, String vehicleError,
                          TripSummary activeTrip, List<StopRow> activeStops, List<TripSummary> todayTrips,
                          List<ElderLite> elders, List<VehicleLite> vehicles) {
    }

    public record PhotoInput(String dataBase64, Double latitude, Double longitude, String takenAt) {
    }

    public record CheckInput(String method, String mode, Double latitude, Double longitude, Double accuracyM,
                             String vehicleToken, PhotoInput photo) {
    }

    public record Nearest(String name, int distanceM) {
    }

    public record CheckResult(String result, String mode, String time, Integer distanceM, String detail,
                              String checkInTime, String checkOutTime, Nearest nearest) {
    }

    public record DriveHomeInput(Long elderlyId, Double latitude, Double longitude, Double accuracyM) {
    }

    public record TripStartInput(String direction, Long vehicleId, Double latitude, Double longitude,
                                 Double accuracyM, Boolean checkIn) {
    }

    public record TripEndInput(Double latitude, Double longitude, Double accuracyM, Boolean checkOut) {
    }

    public record TripResponse(TripSummary trip, CheckResult attendance) {
    }

    public record PointInput(Double latitude, Double longitude, Double accuracyM, Long at) {
    }

    public record PointsInput(List<PointInput> points) {
    }

    public record PointsResult(int accepted) {
    }

    public record StopInput(Long elderlyId, String kind, Double latitude, Double longitude, Double accuracyM) {
    }

    public record StopResult(StopRow stop, boolean homeLearned) {
    }
}
