package com.silverithm.vehicleplacementsystem.lab.controller;

import com.silverithm.vehicleplacementsystem.lab.dto.LabTransportAttendDto.*;
import com.silverithm.vehicleplacementsystem.lab.service.LabTransportDriveService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 송영 기사 API(휴대폰 /drive 화면). 관리자 가드(LabGuardInterceptor) 밖에 있고 서비스가 직접 판정한다 —
 * 실험실이 열린 기관의 직원 계정만. 기관은 요청 본문이 아니라 로그인 정보에서 정한다.
 */
@RestController
@RequestMapping("/api/v1/lab/drive")
@RequiredArgsConstructor
public class LabTransportDriveController {

    private final LabTransportDriveService service;

    @GetMapping("/me")
    public DriveMe me(@RequestParam(name = "v", required = false) String vehicleToken) {
        return service.me(vehicleToken);
    }

    @PostMapping("/check")
    public CheckResult check(@RequestBody CheckInput input) {
        return service.check(input);
    }

    @PostMapping("/homes")
    public HomeRow registerHome(@RequestBody DriveHomeInput input) {
        return service.registerHome(input);
    }

    @PostMapping("/trips")
    public TripResponse start(@RequestBody TripStartInput input) {
        return service.startTrip(input);
    }

    @PostMapping("/trips/{id}/points")
    public PointsResult points(@PathVariable Long id, @RequestBody PointsInput input) {
        return service.addPoints(id, input);
    }

    @PostMapping("/trips/{id}/stops")
    public StopResult addStop(@PathVariable Long id, @RequestBody StopInput input) {
        return service.addStop(id, input);
    }

    @DeleteMapping("/trips/{id}/stops/{stopId}")
    public ResponseEntity<Void> deleteStop(@PathVariable Long id, @PathVariable Long stopId) {
        service.deleteStop(id, stopId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/trips/{id}/end")
    public TripResponse end(@PathVariable Long id, @RequestBody TripEndInput input) {
        return service.endTrip(id, input);
    }
}
