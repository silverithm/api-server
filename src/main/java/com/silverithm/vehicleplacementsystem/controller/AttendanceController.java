package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.dto.*;
import com.silverithm.vehicleplacementsystem.dto.AttendanceQrDto;
import com.silverithm.vehicleplacementsystem.service.AttendanceHomeService;
import com.silverithm.vehicleplacementsystem.service.AttendanceQrService;
import com.silverithm.vehicleplacementsystem.service.AttendanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/attendance")
@RequiredArgsConstructor
public class AttendanceController {

    private final AttendanceService attendanceService;
    private final AttendanceQrService attendanceQrService;
    private final AttendanceHomeService attendanceHomeService;

    // ==================== QR 출퇴근 (기관은 토큰에서 정한다) ====================

    @GetMapping("/site")
    public ResponseEntity<AttendanceQrDto.SiteView> getSite() {
        return ResponseEntity.ok(attendanceQrService.getSite());
    }

    @PutMapping("/site")
    public ResponseEntity<AttendanceQrDto.SiteView> updateSite(@RequestBody AttendanceQrDto.SiteInput input) {
        return ResponseEntity.ok(attendanceQrService.updateSite(input));
    }

    @PostMapping("/site/qr/reissue")
    public ResponseEntity<AttendanceQrDto.SiteView> reissueQr() {
        return ResponseEntity.ok(attendanceQrService.reissueQr());
    }

    @PostMapping("/qr-check")
    public ResponseEntity<AttendanceQrDto.QrCheckResponse> qrCheck(@RequestBody AttendanceQrDto.QrCheckRequest request) {
        return ResponseEntity.ok(attendanceQrService.qrCheck(request));
    }

    @GetMapping("/me")
    public ResponseEntity<AttendanceQrDto.MyRecords> myRecords(@RequestParam(required = false) String month) {
        return ResponseEntity.ok(attendanceQrService.myRecords(month));
    }

    @GetMapping("/daily")
    public ResponseEntity<AttendanceQrDto.Daily> daily(@RequestParam(required = false) String date) {
        return ResponseEntity.ok(attendanceQrService.daily(date));
    }

    @GetMapping("/monthly")
    public ResponseEntity<AttendanceQrDto.Monthly> monthly(@RequestParam(required = false) String month) {
        return ResponseEntity.ok(attendanceQrService.monthly(month));
    }

    @PutMapping("/records")
    public ResponseEntity<AttendanceQrDto.RecordView> saveRecord(@RequestBody AttendanceQrDto.RecordInput input) {
        return ResponseEntity.ok(attendanceQrService.saveRecord(input));
    }

    // ==================== 어르신 댁 출퇴근 (2026-12-06, 12/7 모든 직원) ====================

    @PostMapping("/home-check")
    public ResponseEntity<AttendanceQrDto.HomeCheckResponse> homeCheck(
            @RequestBody AttendanceQrDto.HomeCheckRequest request) {
        return ResponseEntity.ok(attendanceHomeService.homeCheck(request));
    }

    @GetMapping("/homes/unregistered")
    public ResponseEntity<List<AttendanceQrDto.ElderRef>> unregisteredHomes() {
        return ResponseEntity.ok(attendanceHomeService.unregistered());
    }

    @PostMapping("/homes/{elderlyId}/here")
    public ResponseEntity<AttendanceQrDto.HomeRow> registerHomeHere(@PathVariable Long elderlyId,
                                                                    @RequestBody AttendanceQrDto.HereInput input) {
        return ResponseEntity.ok(attendanceHomeService.registerHere(elderlyId, input));
    }

    @GetMapping("/homes")
    public ResponseEntity<AttendanceQrDto.Homes> homes() {
        return ResponseEntity.ok(attendanceHomeService.homes());
    }

    @PutMapping("/homes/{elderlyId}")
    public ResponseEntity<AttendanceQrDto.HomeRow> placeHome(@PathVariable Long elderlyId,
                                                             @RequestBody AttendanceQrDto.HomeInput input) {
        return ResponseEntity.ok(attendanceHomeService.placeHome(elderlyId, input));
    }

    @DeleteMapping("/homes/{elderlyId}")
    public ResponseEntity<Void> clearHome(@PathVariable Long elderlyId) {
        attendanceHomeService.clearHome(elderlyId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/homes/geocode")
    public ResponseEntity<AttendanceQrDto.GeocodeAll> geocodeHomes() {
        return ResponseEntity.ok(attendanceHomeService.geocodeAll());
    }

    /** 엑셀로 어르신 댁 주소 넣기 — save=false 미리보기, save=true 저장 (최대 500줄) */
    @PostMapping("/homes/import")
    public ResponseEntity<AttendanceQrDto.HomeImport> importHomes(@RequestBody AttendanceQrDto.HomeImportRequest request) {
        return ResponseEntity.ok(attendanceHomeService.importHomes(request));
    }

    @GetMapping("/address-search")
    public ResponseEntity<List<AttendanceQrDto.AddressHit>> addressSearch(@RequestParam(required = false) String q) {
        return ResponseEntity.ok(attendanceHomeService.addressSearch(q));
    }

    @GetMapping("/home-settings")
    public ResponseEntity<AttendanceQrDto.HomeSettings> homeSettings() {
        return ResponseEntity.ok(attendanceHomeService.settings());
    }

    @PutMapping("/home-settings")
    public ResponseEntity<AttendanceQrDto.HomeSettings> updateHomeSettings(
            @RequestBody AttendanceQrDto.HomeSettingsInput input) {
        return ResponseEntity.ok(attendanceHomeService.updateSettings(input));
    }

    // ==================== 직원 출석 ====================

    @GetMapping("/employee/summary")
    public ResponseEntity<AttendanceSummaryDTO> getEmployeeAttendanceSummary(
            @RequestParam Long companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok(attendanceService.getEmployeeAttendanceSummary(companyId, date));
    }

    @GetMapping("/employee")
    public ResponseEntity<Map<String, Object>> getEmployeeAttendanceList(
            @RequestParam Long companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        List<EmployeeAttendanceDTO> list = attendanceService.getEmployeeAttendanceList(companyId, date);
        return ResponseEntity.ok(Map.of("attendances", list));
    }

    @PostMapping("/employee")
    public ResponseEntity<Map<String, Object>> checkEmployeeAttendance(
            @RequestParam Long companyId,
            @RequestBody EmployeeAttendanceRequestDTO request) {
        attendanceService.checkEmployeeAttendance(companyId, request);
        return ResponseEntity.ok(Map.of("saved", true));
    }

    @PostMapping("/employee/bulk")
    public ResponseEntity<Map<String, Object>> bulkCheckEmployeeAttendance(
            @RequestParam Long companyId,
            @RequestBody List<EmployeeAttendanceRequestDTO> requests) {
        attendanceService.bulkCheckEmployeeAttendance(companyId, requests);
        return ResponseEntity.ok(Map.of("saved", true));
    }

    // ==================== 어르신 출석 ====================

    @GetMapping("/elder/summary")
    public ResponseEntity<ElderAttendanceSummaryDTO> getElderAttendanceSummary(
            @RequestParam Long companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok(attendanceService.getElderAttendanceSummary(companyId, date));
    }

    @GetMapping("/elder")
    public ResponseEntity<Map<String, Object>> getElderAttendanceList(
            @RequestParam Long companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        List<ElderAttendanceDTO> list = attendanceService.getElderAttendanceList(companyId, date);
        return ResponseEntity.ok(Map.of("attendances", list));
    }

    @GetMapping("/elder/range")
    public ResponseEntity<Map<String, Object>> getElderAttendanceRange(
            @RequestParam Long companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        List<ElderAttendanceDTO> list = attendanceService.getElderAttendanceRange(companyId, startDate, endDate);
        return ResponseEntity.ok(Map.of("attendances", list));
    }

    @PostMapping("/elder")
    public ResponseEntity<Map<String, Object>> checkElderAttendance(
            @RequestParam Long companyId,
            @RequestBody ElderAttendanceRequestDTO request) {
        attendanceService.checkElderAttendance(companyId, request);
        return ResponseEntity.ok(Map.of("saved", true));
    }

    @PostMapping("/elder/bulk")
    public ResponseEntity<Map<String, Object>> bulkCheckElderAttendance(
            @RequestParam Long companyId,
            @RequestBody List<ElderAttendanceRequestDTO> requests) {
        attendanceService.bulkCheckElderAttendance(companyId, requests);
        return ResponseEntity.ok(Map.of("saved", true));
    }

    // ==================== 공통 ====================

    @PutMapping("/{id}")
    public ResponseEntity<String> updateAttendance(@PathVariable Long id) {
        // 개별 출석 수정은 employee/elder 각각의 체크 API를 재호출하는 방식으로 처리
        return ResponseEntity.ok("Success");
    }
}
