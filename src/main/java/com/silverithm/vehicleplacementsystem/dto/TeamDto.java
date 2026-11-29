package com.silverithm.vehicleplacementsystem.dto;

import java.util.List;

/** 팀 API — 요청·응답 모양 */
public final class TeamDto {

    private TeamDto() {
    }

    /** userId는 채팅 식별자 문자열("12") */
    public record Person(Long memberId, String userId, String name, String position) {
    }

    public record Team(Long id, String name, int sortOrder, List<Person> members) {
    }

    public record Teams(List<Team> teams, List<Person> unassigned) {
    }

    public record TeamRef(Long id, String name) {
    }

    public record MemberTeams(Long memberId, List<TeamRef> teams) {
    }

    public record NameInput(String name) {
    }

    public record MemberIdsInput(List<Long> memberIds) {
    }

    public record TeamIdsInput(List<Long> teamIds) {
    }
}
