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

    /**
     * 하루 안의 근무 구간 하나(2026-12-11, 하루 두 번 출퇴근). in·out은 "HH:mm", minutes는 둘 다 있을 때 일한 분.
     * Place·ElderName은 HOME일 때만 찬다.
     */
    public record PeriodView(String in, String out, String inMethod, String outMethod, String inPlace,
                             String outPlace, String inElderName, String outElderName, Integer minutes) {
    }

    /** 관리자가 넣는 구간 하나 — "HH:mm" */
    public record PeriodInput(String checkInTime, String checkOutTime) {
    }

    /** 하루 기록. Place는 "김순자 어르신 댁"(그대로 보여 줄 문장), ElderName은 "김순자" — HOME일 때만 찬다 */
    /**
     * checkIn*·checkOut*는 하루 요약(첫 출근 · 마지막 퇴근, 근무 중이면 퇴근 비움) — 옛 앱이 그대로 읽는다.
     * periods는 구간 전부, workedMinutes는 다 찍힌 구간들의 합.
     */
    public record DayRecord(String date, String checkInTime, String checkOutTime, String checkInMethod,
                            String checkOutMethod, String checkInPlace, String checkOutPlace,
                            String checkInElderName, String checkOutElderName, List<PeriodView> periods,
                            Integer workedMinutes) {
    }

    public record TodayRecord(String date, String checkInTime, String checkOutTime, String checkInMethod,
                              String checkOutMethod, String checkInPlace, String checkOutPlace,
                              String checkInElderName, String checkOutElderName, List<PeriodView> periods,
                              Integer workedMinutes) {
    }

    /** 이 사람이 쓸 수 있는 출퇴근 방식 — home은 기관이 어르신 댁 출퇴근을 켰을 때(모든 직원·관리자) */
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
                           String personId, boolean admin,
                           String checkInPlace, String checkOutPlace,
                           String checkInElderName, String checkOutElderName,
                           List<PeriodView> periods, Integer workedMinutes) {
    }

    /** method: QR | HOME. HOME이면 elderName·place는 가장 가까운 어르신. personId는 직원 "12" / 관리자 "admin_3"(모르면 null) */
    public record Rejected(String memberName, String time, String result, Integer distanceM, String method,
                           String elderName, String place, String personId) {
    }

    public record Daily(String date, int radiusM, Counts counts, List<DailyRow> rows, List<Rejected> rejected) {
    }

    /** vacation은 그날 승인된 휴무("연차"·"반차"·"휴무") — 휴무만 있는 날도 들어간다(in·out null). note는 고친 이유 */
    public record MonthDay(String in, String out, String inMethod, String outMethod, String inPlace,
                           String outPlace, String inElderName, String outElderName, List<PeriodView> periods,
                           Integer workedMinutes, String vacation, String note) {
    }

    /** workedMinutes는 그달 다 찍힌 구간들의 합 */
    public record MonthMember(Long memberId, String name, String position, int workedDays,
                              Map<String, MonthDay> days, String personId, boolean admin, int workedMinutes,
                              String team, List<String> teams) {
    }

    public record Monthly(String month, List<MonthMember> members) {
    }

    /**
     * memberId 또는 personId("admin_3")로 사람을 정한다.
     * periods가 오면 그날 구간을 통째로 그것으로 바꾸고(빈 목록이면 다 지운다), 없으면 옛 방식대로
     * checkInTime은 첫 출근, checkOutTime은 마지막 퇴근을 고친다.
     */
    public record RecordInput(Long memberId, String date, String checkInTime, String checkOutTime, String note,
                              String personId, List<PeriodInput> periods) {
        public RecordInput(Long memberId, String date, String checkInTime, String checkOutTime, String note,
                           String personId) {
            this(memberId, date, checkInTime, checkOutTime, note, personId, null);
        }
    }

    public record RecordView(Long memberId, String date, String checkInTime, String checkOutTime,
                             String checkInMethod, String checkOutMethod, String note, String personId,
                             List<PeriodView> periods, Integer workedMinutes) {
    }

    // ───────────── 어르신 댁 출퇴근 ─────────────

    public record HomeCheckRequest(Double latitude, Double longitude, Double accuracyM, String mode) {
    }

    /**
     * result: CHECK_IN · NEED_CONFIRM_CHECK_OUT · CHECK_OUT · OUT_OF_RANGE · LOW_ACCURACY · NO_HOMES · AT_CENTER ·
     * NOT_ALLOWED. AT_CENTER는 센터 반경 안에서 눌렀을 때(QR로 안내).
     * 실패여도 가장 가까운 어르신(elderlyId·elderName·place)과 거리가 들어갈 수 있다.
     */
    /** elderLatitude·elderLongitude는 elderlyId(가장 가까운 어르신 댁)의 좌표 — 앱이 지도에 내 위치와 함께 그린다 */
    public record HomeCheckResponse(String result, String time, Integer distanceM, int radiusM, Long elderlyId,
                                    String elderName, String place, String checkInTime, String checkOutTime,
                                    boolean canRegister, Double elderLatitude, Double elderLongitude) {
    }

    public record ElderRef(Long elderlyId, String name) {
    }

    public record HereInput(Double latitude, Double longitude, Double accuracyM) {
    }

    /** source: ADDRESS · MAP · DRIVER, 위치가 없으면 좌표·source가 null */
    /** address는 어르신 주소, placeAddress는 지도에 찍힌 자리의 주소(카카오 좌표→주소, 모르면 null) */
    public record HomeRow(Long elderlyId, String name, String address, Double latitude, Double longitude,
                          String source, String setBy, LocalDateTime setAt, String placeAddress) {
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

    /** 엑셀 한 줄 — row는 엑셀 줄 번호(화면에 그대로 보여 준다) */
    public record HomeImportRow(Integer row, String name, String address) {
    }

    /** save=false면 미리보기(아무것도 저장하지 않음), overwrite=true면 위치가 이미 있는 분도 주소로 바꾼다 */
    public record HomeImportRequest(List<HomeImportRow> rows, Boolean save, Boolean overwrite) {
    }

    /**
     * result: OK · NO_ELDER · DUPLICATE_NAME · NO_ADDRESS · NOT_FOUND · ALREADY · DUPLICATE_ROW · AT_CENTER.
     * OK일 때 elderlyId·elderName·label(카카오가 찾은 주소)·좌표가 있다. replaced는 있던 위치를 바꾸는 줄,
     * saved는 이번 요청에서 실제로 저장한 줄. sameName은 DUPLICATE_NAME일 때 같은 이름 어르신 수.
     */
    public record HomeImportResult(int row, String name, String address, String result, Long elderlyId,
                                   String elderName, String label, Double latitude, Double longitude,
                                   boolean replaced, boolean saved, int sameName) {
    }

    /** ok: 저장할 수 있는 줄, skipped: 이미 있음·중복 줄, failed: 나머지, saved: 실제로 저장한 줄 */
    public record HomeImport(boolean save, int total, int ok, int skipped, int failed, int saved,
                             List<HomeImportResult> rows) {
    }

    /** 켜면 모든 직원·관리자가 어르신 댁 출퇴근을 쓴다(12/7 송영 담당 지정 없앰) */
    public record HomeSettings(boolean homeCheckOn, int homeRadiusM, boolean homeRegisterOn) {
    }

    public record HomeSettingsInput(Boolean homeCheckOn, Integer homeRadiusM, Boolean homeRegisterOn) {
    }
}
