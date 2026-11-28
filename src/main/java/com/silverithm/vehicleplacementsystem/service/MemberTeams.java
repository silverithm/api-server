package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.Member;
import java.util.List;
import java.util.Map;

/**
 * 직원이 어느 팀인가 — members.department가 있으면 그것, 없으면 직책 이름으로 정한다.
 * 숲속은 department가 전부 비어 있어 직책 기준이 결정한다. 어디에도 안 맞으면 팀 없음(null).
 */
public final class MemberTeams {

    public static final List<String> PRESETS = List.of("사무팀", "간호팀", "요양팀", "지원팀");

    private static final Map<String, String> BY_POSITION = Map.ofEntries(
            Map.entry("사무원", "사무팀"), Map.entry("사무국장", "사무팀"), Map.entry("사무팀장", "사무팀"),
            Map.entry("사회복지사", "사무팀"),
            Map.entry("간호사", "간호팀"), Map.entry("간호조무사", "간호팀"), Map.entry("물리치료사", "간호팀"),
            Map.entry("요양팀장", "요양팀"), Map.entry("요양보호사", "요양팀"),
            Map.entry("조리원", "지원팀"), Map.entry("운전원", "지원팀"));

    private MemberTeams() {
    }

    public static String positionName(Member member) {
        if (member.getPosition() != null && !member.getPosition().isBlank()) {
            return member.getPosition().trim();
        }
        return member.getPositionEntity() != null ? member.getPositionEntity().getName() : null;
    }

    public static String teamOf(Member member) {
        return resolve(member.getDepartment(), positionName(member));
    }

    public static String resolve(String department, String position) {
        if (department != null && !department.isBlank()) {
            return department.trim();
        }
        return position == null ? null : BY_POSITION.get(position.trim());
    }
}
