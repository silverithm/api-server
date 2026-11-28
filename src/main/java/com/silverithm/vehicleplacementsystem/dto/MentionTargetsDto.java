package com.silverithm.vehicleplacementsystem.dto;

import java.util.List;

/** 채팅 '@' 선택창 — 이 방에 있는 팀과 기관의 어르신 */
public record MentionTargetsDto(List<Team> teams, List<Elder> elders) {

    public record Team(String name, List<Member> members) {
    }

    public record Member(String userId, String name, String position) {
    }

    public record Elder(Long id, String name) {
    }
}
