package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MemberTeamsTest {

    @ParameterizedTest
    @CsvSource({"사무원,사무팀", "사무국장,사무팀", "사무팀장,사무팀", "사회복지사,사무팀",
            "간호사,간호팀", "간호조무사,간호팀", "물리치료사,간호팀",
            "요양팀장,요양팀", "요양보호사,요양팀", "조리원,지원팀", "운전원,지원팀"})
    @DisplayName("부서가 비어 있으면 직책 이름으로 팀이 정해진다")
    void positionDecidesTeam(String position, String team) {
        assertThat(MemberTeams.resolve(null, position)).isEqualTo(team);
        assertThat(MemberTeams.resolve("  ", position)).isEqualTo(team);
    }

    @ParameterizedTest
    @CsvSource({"대표", "이사장", "시설장", "실습생", "없는직책"})
    @DisplayName("팀이 없는 직책은 null")
    void noTeam(String position) {
        assertThat(MemberTeams.resolve(null, position)).isNull();
    }

    @Test
    @DisplayName("부서가 있으면 직책보다 우선하고, 직책이 없어도 부서만으로 팀이 된다")
    void departmentWins() {
        assertThat(MemberTeams.resolve("지원팀", "요양보호사")).isEqualTo("지원팀");
        assertThat(MemberTeams.resolve("야간팀", null)).isEqualTo("야간팀");
        assertThat(MemberTeams.resolve(null, null)).isNull();
    }
}
