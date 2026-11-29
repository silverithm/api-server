package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.PiiEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.dto.TeamDto;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.EncryptedPiiConverter;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.*;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 팀 만들기 — 지연 시드, 이름 규칙, 여러 팀, 팀 없는 직원, 바꿀 수 있는 사람.
 * 시드는 별도 트랜잭션에서 커밋돼야 하므로 테스트 트랜잭션을 쓰지 않는다.
 */
@DataJpaTest
@Import({QuerydslConfiguration.class, BillingKeyEncryptionConfig.class, PiiEncryptionConfig.class,
        EncryptedPiiConverter.class, TeamDirectory.class, TeamService.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = {
        "spring.profiles.active=test",
        "billing.encryption.key=dGVzdC1vbmx5LWtleS1mb3ItamVwYS1zbGljZS10ZXN0cw==",
        "pii.encryption.key=dGVzdC1vbmx5LXBpaS1rZXktZm9yLWpwYS1zbGljZS10ZXN0",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:teamservice;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class TeamServiceTest {

    @MockBean WorkTaskAccess access;

    @Autowired TeamService service;
    @Autowired TeamDirectory directory;
    @Autowired CompanyTeamRepository teamRepository;
    @Autowired CompanyTeamMemberRepository teamMemberRepository;
    @Autowired CompanyTeamSeedRepository seedRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired PlatformTransactionManager txManager;

    Company company;
    Company other;
    Map<String, Member> m = new HashMap<>();

    @BeforeEach
    void setUp() {
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            teamMemberRepository.deleteAll();
            teamRepository.deleteAll();
            seedRepository.deleteAll();
            memberRepository.deleteAll();
            companyRepository.deleteAll();
            company = companyRepository.save(Company.of("숲속", "진주", null));
            other = companyRepository.save(Company.of("다른곳", "서울", null));
            m.clear();
            add("김사무", "사무원", null, company);
            add("박요양", "요양보호사", null, company);
            add("최팀장", "요양팀장", null, company);
            add("이간호", "간호사", null, company);
            add("정조리", "조리원", null, company);
            add("윤야간", "요양보호사", "야간 조", company); // 부서에 띄어쓰기 — 팀 이름 규칙에 맞게 다듬는다
            add("한대표", "대표", null, company);             // 어디에도 안 맞는다 → 팀 없음
            Member gone = add("떠난사람", "요양보호사", null, company);
            gone.setStatus(Member.MemberStatus.DELETED);
            memberRepository.save(gone);
            add("타기관", "요양보호사", null, other);
        });
        asAdmin();
    }

    private Member add(String name, String position, String department, Company c) {
        Member member = Member.builder().name(name).username(name).password("pw").email(name + "@t.test")
                .role(Member.Role.CAREGIVER).status(Member.MemberStatus.ACTIVE).position(position)
                .department(department).company(c).build();
        ReflectionTestUtils.setField(member, "createdAt", LocalDateTime.now());
        member = memberRepository.save(member);
        m.put(name, member);
        return member;
    }

    private void asAdmin() {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_1", "원장", company, true));
    }

    private void asMember(String name) {
        when(access.requireCaller()).thenReturn(
                new WorkTaskAccess.Caller(String.valueOf(m.get(name).getId()), name, company, false));
    }

    private Long id(String name) {
        return m.get(name).getId();
    }

    private TeamDto.Team team(TeamDto.Teams all, String name) {
        return all.teams().stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private static List<String> names(List<TeamDto.Person> people) {
        return people.stream().map(TeamDto.Person::name).toList();
    }

    // ───────────── 지연 시드 ─────────────

    @Test
    @DisplayName("처음 읽으면 직책·부서로 기본 팀이 채워진다 — 사람 있는 팀만, 사무·간호·요양·지원 순 뒤에 나머지")
    void lazySeed() {
        TeamDto.Teams all = service.list();

        assertThat(all.teams()).extracting(TeamDto.Team::name).containsExactly("사무팀", "간호팀", "요양팀", "지원팀", "야간조");
        assertThat(all.teams()).extracting(TeamDto.Team::sortOrder).containsExactly(0, 1, 2, 3, 4);
        assertThat(names(team(all, "요양팀").members())).containsExactly("박요양", "최팀장");
        assertThat(names(team(all, "사무팀").members())).containsExactly("김사무");
        assertThat(names(team(all, "야간조").members())).containsExactly("윤야간"); // 부서가 직책을 이긴다
        // 팀이 없는 직원: 대표. 탈퇴한 사람과 다른 기관 사람은 보이지 않는다
        assertThat(names(all.unassigned())).containsExactly("한대표");
        assertThat(all.teams().stream().flatMap(t -> t.members().stream()).map(TeamDto.Person::name))
                .doesNotContain("떠난사람", "타기관");
        assertThat(seedRepository.existsById(company.getId())).isTrue();
        assertThat(seedRepository.existsById(other.getId())).isFalse(); // 다른 기관은 건드리지 않았다
    }

    @Test
    @DisplayName("시드는 한 번만 — 여러 번 읽어도 팀이 늘지 않고, 시드 뒤 새 직원은 팀 없음")
    void seedIsIdempotent() {
        service.list();
        directory.ensureSeeded(company.getId());
        directory.snapshot(company.getId());
        assertThat(teamRepository.findByCompanyIdOrderBySortOrderAscIdAsc(company.getId())).hasSize(5);
        assertThat(teamMemberRepository.count()).isEqualTo(6);

        new TransactionTemplate(txManager).executeWithoutResult(s -> add("새직원", "요양보호사", null, company));
        TeamDto.Teams again = service.list();
        assertThat(names(again.unassigned())).containsExactlyInAnyOrder("한대표", "새직원");
        assertThat(names(team(again, "요양팀").members())).doesNotContain("새직원");
    }

    @Test
    @DisplayName("관리자가 팀을 전부 지워도 다시 채우지 않는다")
    void noReseedAfterDeletingAll() {
        TeamDto.Teams all = service.list();
        all.teams().forEach(t -> service.delete(t.id()));

        TeamDto.Teams after = service.list();
        assertThat(after.teams()).isEmpty();
        assertThat(after.unassigned()).hasSize(7); // 활성 직원 전부 팀 없음
        assertThat(directory.snapshot(company.getId()).teams()).isEmpty();
    }

    @Test
    @DisplayName("팀을 만들기 전에 시드가 먼저 — 만든 팀이 기본 팀과 섞여도 기본 팀이 사라지지 않는다")
    void createSeedsFirst() {
        TeamDto.Team created = service.create("신규팀");
        assertThat(created.sortOrder()).isEqualTo(5); // 기본 팀 5개 뒤
        assertThat(service.list().teams()).extracting(TeamDto.Team::name)
                .containsExactly("사무팀", "간호팀", "요양팀", "지원팀", "야간조", "신규팀");
    }

    @Test
    @DisplayName("시드 정리 — 부서에 띄어쓰기·@·쉼표가 있거나 20자를 넘으면 규칙에 맞게 다듬고, 비면 팀 없음")
    void sanitize() {
        assertThat(TeamDirectory.sanitize("야간 조")).isEqualTo("야간조");
        assertThat(TeamDirectory.sanitize("@a,b c")).isEqualTo("ab" + "c");
        assertThat(TeamDirectory.sanitize("가".repeat(30))).hasSize(20);
        assertThat(TeamDirectory.sanitize(" @ ")).isNull();
        assertThat(TeamDirectory.sanitize(null)).isNull();
    }

    // ───────────── 이름 규칙 ─────────────

    @Test
    @DisplayName("이름 규칙 — 앞뒤 공백은 자르고, 비었거나 20자 초과·띄어쓰기·@·쉼표는 400, 같은 이름은 409")
    void nameValidation() {
        assertThat(TeamService.validName("  새벽팀 ")).isEqualTo("새벽팀");
        assertThat(TeamService.validName("가".repeat(20))).hasSize(20);
        for (String bad : new String[]{null, "", "   ", "가".repeat(21), "새벽 팀", "새벽@팀", "새벽,팀", "새\t벽"}) {
            assertThatThrownBy(() -> TeamService.validName(bad)).isInstanceOfSatisfying(CustomException.class,
                    e -> assertThat(e.getHttpStatus().value()).as(String.valueOf(bad)).isEqualTo(400));
        }

        TeamDto.Team first = service.create(" 새벽팀 ");
        assertThat(first.name()).isEqualTo("새벽팀");
        assertThatThrownBy(() -> service.create("새벽팀")).isInstanceOfSatisfying(CustomException.class, e -> {
            assertThat(e.getHttpStatus().value()).isEqualTo(409);
            assertThat(e.getMessage()).isEqualTo("이미 있는 팀 이름이에요");
        });
        assertThatThrownBy(() -> service.create("@새벽팀")).isInstanceOf(CustomException.class);
        // 다른 팀 이름으로 바꾸면 409, 자기 이름 그대로는 괜찮다
        TeamDto.Team second = service.create("저녁팀");
        assertThatThrownBy(() -> service.rename(second.id(), "새벽팀")).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getHttpStatus().value()).isEqualTo(409));
        assertThat(service.rename(second.id(), "저녁팀").name()).isEqualTo("저녁팀");
        assertThat(service.rename(second.id(), "밤팀").name()).isEqualTo("밤팀");
        // 다른 기관에는 같은 이름이 있어도 된다 (기관마다 하나)
        assertThat(teamRepository.existsByCompanyIdAndName(other.getId(), "새벽팀")).isFalse();
    }

    // ───────────── 사람 넣기·빼기 · 여러 팀 ─────────────

    @Test
    @DisplayName("팀의 사람을 통째로 바꾼다 — 넣고 빼고, 한 사람이 여러 팀에 들어가고, 팀 없음 명단이 따라 바뀐다")
    void membersAndMultiTeam() {
        TeamDto.Teams all = service.list();
        Long care = team(all, "요양팀").id();
        Long support = team(all, "지원팀").id();

        // 요양팀: 박요양 유지, 최팀장 빼고, 한대표 넣고, 지원팀 정조리도 겸임
        TeamDto.Team updated = service.setMembers(care, List.of(id("박요양"), id("한대표"), id("정조리")));
        assertThat(names(updated.members())).containsExactly("박요양", "정조리", "한대표");
        assertThat(names(team(service.list(), "지원팀").members())).containsExactly("정조리"); // 지원팀에도 그대로

        TeamDto.Teams after = service.list();
        assertThat(names(after.unassigned())).containsExactly("최팀장"); // 한대표는 이제 팀이 있고, 최팀장은 없다
        assertThat(directory.teamsByMemberId(company.getId(), List.of(id("정조리"))).get(id("정조리")))
                .containsExactly("요양팀", "지원팀"); // 정렬 순서
        assertThat(directory.teamsOfMember(id("정조리"))).containsExactly("요양팀", "지원팀");
        assertThat(directory.teamsOfMember(id("최팀장"))).isEmpty();

        // 한 사람 기준으로 바꾸기 — 최팀장을 요양팀+사무팀에, 반환은 정렬 순서
        Long office = team(all, "사무팀").id();
        TeamDto.MemberTeams mine = service.setMemberTeams(id("최팀장"), List.of(care, office));
        assertThat(mine.memberId()).isEqualTo(id("최팀장"));
        assertThat(mine.teams()).extracting(TeamDto.TeamRef::name).containsExactly("사무팀", "요양팀");
        assertThat(directory.teamsOfMember(id("최팀장"))).containsExactly("사무팀", "요양팀");
        // 빈 목록이면 모든 팀에서 빠진다
        assertThat(service.setMemberTeams(id("최팀장"), List.of()).teams()).isEmpty();
        assertThat(directory.teamsOfMember(id("최팀장"))).isEmpty();
        assertThat(support).isNotNull();
    }

    @Test
    @DisplayName("우리 기관 활성 직원만 — 다른 기관·탈퇴·없는 직원은 400, 다른 기관 팀은 404/400")
    void onlyOwnActiveStaff() {
        TeamDto.Teams all = service.list();
        Long care = team(all, "요양팀").id();

        for (Long bad : new Long[]{id("타기관"), id("떠난사람"), 99999L}) {
            assertThatThrownBy(() -> service.setMembers(care, List.of(id("박요양"), bad)))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getHttpStatus().value()).isEqualTo(400);
                        assertThat(e.getMessage()).isEqualTo("우리 기관 직원만 넣을 수 있어요");
                    });
            assertThatThrownBy(() -> service.setMemberTeams(bad, List.of(care))).isInstanceOf(CustomException.class);
        }
        // 실패하면 아무것도 바뀌지 않는다
        assertThat(names(team(service.list(), "요양팀").members())).containsExactly("박요양", "최팀장");

        // 다른 기관의 팀 id는 우리 기관에서 보이지 않는다
        Long otherTeam = new TransactionTemplate(txManager).execute(s -> {
            teamSeedRepository().save(new com.silverithm.vehicleplacementsystem.entity.CompanyTeamSeed(other.getId()));
            return teamRepository.save(new com.silverithm.vehicleplacementsystem.entity.CompanyTeam(other.getId(), "타팀", 0)).getId();
        });
        assertThatThrownBy(() -> service.rename(otherTeam, "내팀")).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getHttpStatus().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.delete(otherTeam)).isInstanceOf(CustomException.class);
        assertThatThrownBy(() -> service.setMembers(otherTeam, List.of(id("박요양")))).isInstanceOf(CustomException.class);
        assertThatThrownBy(() -> service.setMemberTeams(id("박요양"), List.of(otherTeam)))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getMessage()).isEqualTo("우리 기관 팀만 고를 수 있어요"));
        assertThat(teamRepository.findById(otherTeam)).isPresent();
    }

    private CompanyTeamSeedRepository teamSeedRepository() {
        return seedRepository;
    }

    @Test
    @DisplayName("팀을 지워도 직원은 그대로 — 팀 없음으로 돌아간다")
    void deleteKeepsMembers() {
        TeamDto.Teams all = service.list();
        service.delete(team(all, "요양팀").id());

        TeamDto.Teams after = service.list();
        assertThat(after.teams()).extracting(TeamDto.Team::name).doesNotContain("요양팀");
        assertThat(names(after.unassigned())).contains("박요양", "최팀장");
        assertThat(memberRepository.findById(id("박요양"))).isPresent();
        assertThat(teamMemberRepository.findByMemberId(id("박요양"))).isEmpty();
    }

    @Test
    @DisplayName("순서 — 보낸 목록대로 0부터, 빠진 팀은 뒤에 원래 순서로. 남의 팀 id가 섞이면 400")
    void reorder() {
        TeamDto.Teams all = service.list();
        service.reorder(List.of(team(all, "요양팀").id(), team(all, "사무팀").id()));

        assertThat(service.list().teams()).extracting(TeamDto.Team::name)
                .containsExactly("요양팀", "사무팀", "간호팀", "지원팀", "야간조");
        assertThat(service.list().teams()).extracting(TeamDto.Team::sortOrder).containsExactly(0, 1, 2, 3, 4);
        assertThatThrownBy(() -> service.reorder(List.of(424242L))).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getHttpStatus().value()).isEqualTo(400));
    }

    // ───────────── 바꿀 수 있는 사람 ─────────────

    @Test
    @DisplayName("읽기는 기관 구성원 누구나 — 바꾸기는 관리자와 MEMBER_MANAGE 직원만, 나머지는 403")
    void permission() {
        TeamDto.Teams all = service.list();
        Long care = team(all, "요양팀").id();

        asMember("박요양"); // 일반 직원
        assertThat(service.list().teams()).hasSize(5);
        assertForbidden(() -> service.create("새팀"));
        assertForbidden(() -> service.rename(care, "새이름"));
        assertForbidden(() -> service.delete(care));
        assertForbidden(() -> service.setMembers(care, List.of(id("박요양"))));
        assertForbidden(() -> service.setMemberTeams(id("박요양"), List.of(care)));
        assertForbidden(() -> service.reorder(List.of(care)));
        // 다른 권한만 있는 직원도 안 된다
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Member p = memberRepository.findById(id("박요양")).orElseThrow();
            p.setPermissions(new HashSet<>(List.of("NOTICE_MANAGE", "MEMBER_VIEW")));
            memberRepository.save(p);
        });
        assertForbidden(() -> service.create("새팀"));

        // MEMBER_MANAGE를 받으면 바꿀 수 있다
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Member p = memberRepository.findById(id("박요양")).orElseThrow();
            p.setPermissions(new HashSet<>(List.of("MEMBER_MANAGE")));
            memberRepository.save(p);
        });
        assertThat(service.create("위임팀").name()).isEqualTo("위임팀");

        // 관리자 계정은 언제나
        asAdmin();
        assertThat(service.create("관리자팀").name()).isEqualTo("관리자팀");
        // ADMIN 역할 직원도 관리자
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            Member p = memberRepository.findById(id("김사무")).orElseThrow();
            ReflectionTestUtils.setField(p, "role", Member.Role.ADMIN);
            memberRepository.save(p);
        });
        when(access.requireCaller()).thenReturn(
                new WorkTaskAccess.Caller(String.valueOf(id("김사무")), "김사무", company, true));
        assertThat(service.create("역할관리자팀").name()).isEqualTo("역할관리자팀");
    }

    private static void assertForbidden(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getHttpStatus().value()).isEqualTo(403));
    }

    // ───────────── JSON ─────────────

    @Test
    @DisplayName("GET /teams JSON 모양 — { teams: [{id,name,sortOrder,members:[{memberId,userId,name,position}]}], unassigned: [...] }")
    void jsonShape() throws Exception {
        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(service.list()));
        assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder("teams", "unassigned");
        JsonNode team = json.get("teams").get(0);
        assertThat(team.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "name", "sortOrder", "members");
        assertThat(team.get("members").get(0).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("memberId", "userId", "name", "position");
        assertThat(team.get("members").get(0).get("userId").asText())
                .isEqualTo(String.valueOf(team.get("members").get(0).get("memberId").asLong()));
        assertThat(json.get("unassigned").get(0).get("position").asText()).isEqualTo("대표");

        JsonNode mine = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(
                service.setMemberTeams(id("한대표"), List.of(team.get("id").asLong()))));
        assertThat(mine.fieldNames()).toIterable().containsExactlyInAnyOrder("memberId", "teams");
        assertThat(mine.get("teams").get(0).fieldNames()).toIterable().containsExactlyInAnyOrder("id", "name");
    }
}
