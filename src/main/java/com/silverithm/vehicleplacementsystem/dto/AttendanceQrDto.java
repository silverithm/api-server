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

    public record DayRecord(String date, String checkInTime, String checkOutTime, String checkInMethod,
                            String checkOutMethod) {
    }

    public record TodayRecord(String date, String checkInTime, String checkOutTime) {
    }

    public record MyRecords(TodayRecord today, List<DayRecord> records) {
    }

    public record Counts(int total, int checkedIn, int checkedOut, int notYet, int onVacation) {
    }

    public record DailyRow(Long memberId, String name, String position, String team, List<String> teams,
                           String checkInTime,
                           String checkInMethod, Integer checkInDistanceM, String checkOutTime,
                           String checkOutMethod, Integer checkOutDistanceM, String vacation, String note) {
    }

    public record Rejected(String memberName, String time, String result, Integer distanceM) {
    }

    public record Daily(String date, int radiusM, Counts counts, List<DailyRow> rows, List<Rejected> rejected) {
    }

    public record MonthDay(String in, String out, String inMethod, String outMethod) {
    }

    public record MonthMember(Long memberId, String name, String position, int workedDays,
                              Map<String, MonthDay> days) {
    }

    public record Monthly(String month, List<MonthMember> members) {
    }

    public record RecordInput(Long memberId, String date, String checkInTime, String checkOutTime, String note) {
    }

    public record RecordView(Long memberId, String date, String checkInTime, String checkOutTime,
                             String checkInMethod, String checkOutMethod, String note) {
    }
}
