package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.Member;
import java.util.List;
import java.util.Map;

/**
 * 기본 팀을 처음 채울 때(지연 시드)만 쓰는 규칙 — members.department가 있으면 그것, 없으면 직책 이름.
 * 어디에도 안 맞으면 팀 없음(null). 시드 뒤의 팀은 {@link TeamDirectory}가 company_team에서 읽는다.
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

    public static String resolve(String department, String position) {
        if (department != null && !department.isBlank()) {
            return department.trim();
        }
        return position == null ? null : BY_POSITION.get(position.trim());
    }
}
