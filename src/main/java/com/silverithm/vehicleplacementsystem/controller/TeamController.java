package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.dto.TeamDto;
import com.silverithm.vehicleplacementsystem.service.TeamService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 팀 API — 기관은 토큰으로 정한다. 읽기는 누구나, 바꾸기는 관리자·MEMBER_MANAGE 직원 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TeamController {

    private final TeamService service;

    @GetMapping("/teams")
    public TeamDto.Teams list() {
        return service.list();
    }

    @PostMapping("/teams")
    public TeamDto.Team create(@RequestBody TeamDto.NameInput input) {
        return service.create(input == null ? null : input.name());
    }

    @PatchMapping("/teams/{id}")
    public TeamDto.Team rename(@PathVariable Long id, @RequestBody TeamDto.NameInput input) {
        return service.rename(id, input == null ? null : input.name());
    }

    @DeleteMapping("/teams/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/teams/{id}/members")
    public TeamDto.Team setMembers(@PathVariable Long id, @RequestBody TeamDto.MemberIdsInput input) {
        return service.setMembers(id, input == null ? null : input.memberIds());
    }

    @PutMapping("/members/{memberId}/teams")
    public TeamDto.MemberTeams setMemberTeams(@PathVariable Long memberId, @RequestBody TeamDto.TeamIdsInput input) {
        return service.setMemberTeams(memberId, input == null ? null : input.teamIds());
    }

    @PutMapping("/teams/order")
    public ResponseEntity<Void> reorder(@RequestBody TeamDto.TeamIdsInput input) {
        service.reorder(input == null ? null : input.teamIds());
        return ResponseEntity.noContent().build();
    }
}
