package com.silverithm.vehicleplacementsystem.lab.controller;

import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.*;
import com.silverithm.vehicleplacementsystem.lab.service.LabTransportAttendAdminService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 송영 출퇴근(실험) 관리자 API — 설정·어르신 댁·차량 QR·하루 보기. 기관은 서버가 로그인 정보로 구한다. */
@RestController
@RequestMapping("/api/v1/lab/transport-attend")
@RequiredArgsConstructor
public class LabTransportAttendController {

    private final LabTransportAttendAdminService service;

    @GetMapping("/settings")
    public Settings settings() {
        return service.getSettings();
    }

    @PutMapping("/settings")
    public Settings updateSettings(@RequestBody SettingsInput input) {
        return service.updateSettings(input);
    }

    @GetMapping("/homes")
    public List<HomeRow> homes() {
        return service.listHomes();
    }

    @PutMapping("/homes/{elderlyId}")
    public HomeRow putHome(@PathVariable Long elderlyId, @RequestBody HomeInput input) {
        return service.putHome(elderlyId, input);
    }

    @DeleteMapping("/homes/{elderlyId}")
    public ResponseEntity<Void> deleteHome(@PathVariable Long elderlyId) {
        service.deleteHome(elderlyId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/vehicle-qrs")
    public List<VehicleQr> vehicleQrs() {
        return service.listVehicleQrs();
    }

    @PostMapping("/vehicle-qrs/{vehicleId}/reissue")
    public VehicleQr reissue(@PathVariable Long vehicleId) {
        return service.reissueVehicleQr(vehicleId);
    }

    @GetMapping("/day")
    public Day day(@RequestParam(required = false) String date) {
        return service.day(date);
    }

    @GetMapping("/trips/{id}")
    public TripDetail trip(@PathVariable Long id) {
        return service.tripDetail(id);
    }

    @GetMapping("/checks/{id}/photo")
    public PhotoView photo(@PathVariable Long id) {
        return service.checkPhoto(id);
    }
}
