package com.silverithm.vehicleplacementsystem.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** QR 출퇴근 API의 요청·응답 모양 (CONTRACT F1). 시각은 모두 "HH:mm" 문자열. */
public final class AttendanceQrDto {

    private AttendanceQrDto() {
    }

    public record SiteView(String qrUrl, String qrSvg, Double latitude, Double longitude, int radiusM,
                           String addressLabel, LocalDateTime updatedAt, boolean configured) {
    }

    public record SiteInput(Double latitude, Double longitude, Integer radiusM, String addressLabel) {
    }

    public record QrCheckRequest(String qrUrl, Double latitude, Double longitude, Double accuracyM, String mode) {
    }

    public record QrCheckResponse(String result, String time, Integer distanceM, int radiusM, String siteLabel,
                                  String checkInTime, String checkOutTime) {
    }

    /** 하루 기록. Place는 "김순자 어르신 댁"(그대로 보여 줄 문장), ElderName은 "김순자" — HOME일 때만 찬다 */
    public record DayRecord(String date, String checkInTime, String checkOutTime, String checkInMethod,
                            String checkOutMethod, String checkInPlace, String checkOutPlace,
                            String checkInElderName, String checkOutElderName) {
    }

    public record TodayRecord(String date, String checkInTime, String checkOutTime, String checkInMethod,
                              String checkOutMethod, String checkInPlace, String checkOutPlace,
                              String checkInElderName, String checkOutElderName) {
    }

    /** 이 사람이 쓸 수 있는 출퇴근 방식 — home은 어르신 댁 출퇴근이 켜져 있고 송영 담당일 때 */
    public record Ways(boolean qr, boolean home, int homeRadiusM, boolean homeRegister) {
    }

    public record MyRecords(TodayRecord today, List<DayRecord> records, Ways ways, boolean admin) {
    }

    public record Counts(int total, int checkedIn, int checkedOut, int notYet, int onVacation) {
    }

    /** memberId는 직원일 때만, 관리자 줄은 null. personId는 직원 "12" / 관리자 "admin_3" */
    public record DailyRow(Long memberId, String name, String position, String team, List<String> teams,
                           String checkInTime,
                           String checkInMethod, Integer checkInDistanceM, String checkOutTime,
                           String checkOutMethod, Integer checkOutDistanceM, String vacation, String note,
                           String personId, boolean admin, boolean transportStaff,
                           String checkInPlace, String checkOutPlace,
                           String checkInElderName, String checkOutElderName) {
    }

    /** method: QR | HOME. HOME이면 elderName·place는 가장 가까운 어르신 */
    public record Rejected(String memberName, String time, String result, Integer distanceM, String method,
                           String elderName, String place) {
    }

    public record Daily(String date, int radiusM, Counts counts, List<DailyRow> rows, List<Rejected> rejected) {
    }

    public record MonthDay(String in, String out, String inMethod, String outMethod, String inPlace,
                           String outPlace, String inElderName, String outElderName) {
    }

    public record MonthMember(Long memberId, String name, String position, int workedDays,
                              Map<String, MonthDay> days, String personId, boolean admin) {
    }

    public record Monthly(String month, List<MonthMember> members) {
    }

    /** memberId 또는 personId("admin_3")로 사람을 정한다 */
    public record RecordInput(Long memberId, String date, String checkInTime, String checkOutTime, String note,
                              String personId) {
    }

    public record RecordView(Long memberId, String date, String checkInTime, String checkOutTime,
                             String checkInMethod, String checkOutMethod, String note, String personId) {
    }

    // ───────────── 어르신 댁 출퇴근 ─────────────

    public record HomeCheckRequest(Double latitude, Double longitude, Double accuracyM, String mode) {
    }

    /**
     * result: CHECK_IN · NEED_CONFIRM_CHECK_OUT · CHECK_OUT · OUT_OF_RANGE · LOW_ACCURACY · NO_HOMES · NOT_ALLOWED.
     * 실패여도 가장 가까운 어르신(elderlyId·elderName·place)과 거리가 들어갈 수 있다.
     */
    public record HomeCheckResponse(String result, String time, Integer distanceM, int radiusM, Long elderlyId,
                                    String elderName, String place, String checkInTime, String checkOutTime,
                                    boolean canRegister) {
    }

    public record ElderRef(Long elderlyId, String name) {
    }

    public record HereInput(Double latitude, Double longitude, Double accuracyM) {
    }

    /** source: ADDRESS · MAP · DRIVER, 위치가 없으면 좌표·source가 null */
    public record HomeRow(Long elderlyId, String name, String address, Double latitude, Double longitude,
                          String source, String setBy, LocalDateTime setAt) {
    }

    public record Homes(int radiusM, int total, int located, List<HomeRow> rows) {
    }

    public record HomeInput(Double latitude, Double longitude) {
    }

    /** remaining: 한 번에 다 못 찾아 남은 인원(다시 누르면 이어서 찾는다) */
    public record GeocodeAll(int found, int failed, int skipped, int remaining) {
    }

    public record AddressHit(String label, String address, double latitude, double longitude) {
    }

    public record Person(String personId, String name, String position, boolean admin) {
    }

    public record HomeSettings(boolean homeCheckOn, int homeRadiusM, boolean homeRegisterOn, List<String> staff,
                               List<Person> people) {
    }

    public record HomeSettingsInput(Boolean homeCheckOn, Integer homeRadiusM, Boolean homeRegisterOn,
                                    List<String> staff) {
    }
}
