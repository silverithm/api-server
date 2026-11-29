package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.TeamDto;
import com.silverithm.vehicleplacementsystem.entity.CompanyTeam;
import com.silverithm.vehicleplacementsystem.entity.CompanyTeamMember;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.CompanyTeamMemberRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyTeamRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 팀 만들기·이름 바꾸기·지우기·사람 넣고 빼기·순서. 읽기는 기관 구성원 누구나, 바꾸기는 관리자 또는
 * MEMBER_MANAGE 권한 직원만. 팀을 바꾸기 전에 기본 팀 시드를 먼저 끝낸다({@link TeamDirectory#ensureSeeded}).
 *
 * <p>메서드마다 트랜잭션을 직접 연다 — 시드가 별도 트랜잭션에서 커밋된 뒤에 이쪽 트랜잭션이 시작돼야
 * 방금 채운 행이 보인다.
 */
@Service
public class TeamService {

    static final String MEMBER_MANAGE = "MEMBER_MANAGE";

    private final WorkTaskAccess access;
    private final TeamDirectory directory;
    private final CompanyTeamRepository teams;
    private final CompanyTeamMemberRepository teamMembers;
    private final MemberRepository members;
    private final TransactionTemplate tx;

    public TeamService(WorkTaskAccess access, TeamDirectory directory, CompanyTeamRepository teams,
                       CompanyTeamMemberRepository teamMembers, MemberRepository members,
                       PlatformTransactionManager txManager) {
        this.access = access;
        this.directory = directory;
        this.teams = teams;
        this.teamMembers = teamMembers;
        this.members = members;
        this.tx = new TransactionTemplate(txManager);
    }

    // ───────────── 읽기 ─────────────

    public TeamDto.Teams list() {
        WorkTaskAccess.Caller caller = access.requireCaller();
        directory.ensureSeeded(caller.companyId());
        return tx.execute(s -> view(caller.companyId()));
    }

    // ───────────── 바꾸기 ─────────────

    public TeamDto.Team create(String rawName) {
        WorkTaskAccess.Caller caller = requireManager();
        String name = validName(rawName);
        directory.ensureSeeded(caller.companyId());
        return write(() -> {
            requireNameFree(caller.companyId(), name, null);
            int next = teams.findByCompanyIdOrderBySortOrderAscIdAsc(caller.companyId()).stream()
                    .mapToInt(CompanyTeam::getSortOrder).max().orElse(-1) + 1;
            CompanyTeam saved = teams.saveAndFlush(new CompanyTeam(caller.companyId(), name, next));
            return teamView(saved);
        });
    }

    public TeamDto.Team rename(Long id, String rawName) {
        WorkTaskAccess.Caller caller = requireManager();
        String name = validName(rawName);
        directory.ensureSeeded(caller.companyId());
        return write(() -> {
            CompanyTeam team = findTeam(id, caller.companyId());
            if (!team.getName().equals(name)) {
                requireNameFree(caller.companyId(), name, id);
                team.rename(name);
                teams.saveAndFlush(team);
            }
            return teamView(team);
        });
    }

    public void delete(Long id) {
        WorkTaskAccess.Caller caller = requireManager();
        directory.ensureSeeded(caller.companyId());
        write(() -> {
            CompanyTeam team = findTeam(id, caller.companyId());
            teamMembers.deleteByTeamId(team.getId()); // H2 등 FK 캐스케이드가 없는 곳에서도 같게
            teams.delete(team);
            teams.flush();
            return null;
        });
    }

    /** 팀의 사람을 통째로 바꾼다 */
    public TeamDto.Team setMembers(Long id, List<Long> memberIds) {
        WorkTaskAccess.Caller caller = requireManager();
        directory.ensureSeeded(caller.companyId());
        return write(() -> {
            CompanyTeam team = findTeam(id, caller.companyId());
            Set<Long> wanted = requireActiveStaff(memberIds, caller.companyId());
            Map<Long, CompanyTeamMember> current = new HashMap<>();
            teamMembers.findByTeamId(id).forEach(m -> current.put(m.getMemberId(), m));
            current.forEach((memberId, row) -> {
                if (!wanted.contains(memberId)) {
                    teamMembers.delete(row);
                }
            });
            teamMembers.flush();
            for (Long memberId : wanted) {
                if (!current.containsKey(memberId)) {
                    teamMembers.save(new CompanyTeamMember(id, memberId));
                }
            }
            teamMembers.flush();
            return teamView(team);
        });
    }

    /** 한 사람의 팀을 통째로 바꾼다 */
    public TeamDto.MemberTeams setMemberTeams(Long memberId, List<Long> teamIds) {
        WorkTaskAccess.Caller caller = requireManager();
        directory.ensureSeeded(caller.companyId());
        return write(() -> {
            requireActiveStaff(List.of(memberId), caller.companyId());
            List<CompanyTeam> all = teams.findByCompanyIdOrderBySortOrderAscIdAsc(caller.companyId());
            Map<Long, CompanyTeam> byId = all.stream().collect(Collectors.toMap(CompanyTeam::getId, t -> t));
            Set<Long> wanted = new LinkedHashSet<>(teamIds == null ? List.<Long>of() : teamIds);
            if (!byId.keySet().containsAll(wanted)) {
                throw bad("우리 기관 팀만 고를 수 있어요");
            }
            Map<Long, CompanyTeamMember> current = new HashMap<>();
            teamMembers.findByMemberId(memberId).stream().filter(r -> byId.containsKey(r.getTeamId()))
                    .forEach(r -> current.put(r.getTeamId(), r));
            current.forEach((teamId, row) -> {
                if (!wanted.contains(teamId)) {
                    teamMembers.delete(row);
                }
            });
            teamMembers.flush();
            for (Long teamId : wanted) {
                if (!current.containsKey(teamId)) {
                    teamMembers.save(new CompanyTeamMember(teamId, memberId));
                }
            }
            teamMembers.flush();
            List<TeamDto.TeamRef> refs = all.stream().filter(t -> wanted.contains(t.getId()))
                    .map(t -> new TeamDto.TeamRef(t.getId(), t.getName())).toList();
            return new TeamDto.MemberTeams(memberId, refs);
        });
    }

    /** 순서 — 보낸 목록 순서대로 0부터. 목록에 없는 팀은 그 뒤에 원래 순서대로 */
    public void reorder(List<Long> teamIds) {
        WorkTaskAccess.Caller caller = requireManager();
        directory.ensureSeeded(caller.companyId());
        write(() -> {
            List<CompanyTeam> all = teams.findByCompanyIdOrderBySortOrderAscIdAsc(caller.companyId());
            Map<Long, CompanyTeam> byId = all.stream().collect(Collectors.toMap(CompanyTeam::getId, t -> t));
            List<Long> ordered = new ArrayList<>(new LinkedHashSet<>(teamIds == null ? List.<Long>of() : teamIds));
            if (!byId.keySet().containsAll(ordered)) {
                throw bad("우리 기관 팀만 정렬할 수 있어요");
            }
            all.stream().map(CompanyTeam::getId).filter(i -> !ordered.contains(i)).forEach(ordered::add);
            for (int i = 0; i < ordered.size(); i++) {
                byId.get(ordered.get(i)).moveTo(i);
            }
            teams.saveAll(all);
            teams.flush();
            return null;
        });
    }

    // ───────────── 규칙 ─────────────

    /** 이름 규칙 — 앞뒤 공백을 자르고 1~20자, 띄어쓰기·@·쉼표가 없어야 한다(@팀 토큰과 쉼표로 이은 저장 값을 깨뜨린다) */
    public static String validName(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty()) {
            throw bad("팀 이름을 적어 주세요");
        }
        if (name.length() > TeamDirectory.NAME_MAX) {
            throw bad("팀 이름은 " + TeamDirectory.NAME_MAX + "자까지예요");
        }
        if (name.matches(".*[\\s@,].*")) {
            throw bad("팀 이름에는 띄어쓰기, @, 쉼표를 쓸 수 없어요");
        }
        return name;
    }

    private void requireNameFree(Long companyId, String name, Long exceptId) {
        boolean taken = teams.findByCompanyIdOrderBySortOrderAscIdAsc(companyId).stream()
                .anyMatch(t -> t.getName().equals(name) && !t.getId().equals(exceptId));
        if (taken) {
            throw new CustomException("이미 있는 팀 이름이에요", HttpStatus.CONFLICT);
        }
    }

    private Set<Long> requireActiveStaff(Collection<Long> memberIds, Long companyId) {
        Set<Long> wanted = new LinkedHashSet<>(memberIds == null ? List.<Long>of() : memberIds);
        Set<Long> valid = new HashSet<>();
        for (Member m : members.findAllById(wanted)) {
            if (m.getCompany() != null && companyId.equals(m.getCompany().getId())
                    && m.getStatus() == Member.MemberStatus.ACTIVE) {
                valid.add(m.getId());
            }
        }
        if (!valid.containsAll(wanted)) {
            throw bad("우리 기관 직원만 넣을 수 있어요");
        }
        return wanted;
    }

    private CompanyTeam findTeam(Long id, Long companyId) {
        return teams.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new CustomException("팀을 찾을 수 없어요", HttpStatus.NOT_FOUND));
    }

    /** 관리자 또는 MEMBER_MANAGE 직원 */
    private WorkTaskAccess.Caller requireManager() {
        WorkTaskAccess.Caller caller = access.requireCaller();
        if (caller.admin()) {
            return caller;
        }
        Long memberId = com.silverithm.vehicleplacementsystem.entity.ChatPersonRef.of(caller.personId()).memberId();
        boolean allowed = memberId != null && Boolean.TRUE.equals(tx.execute(s -> members.findById(memberId)
                .map(m -> m.getPermissions() != null && m.getPermissions().contains(MEMBER_MANAGE)).orElse(false)));
        if (!allowed) {
            throw new CustomException("팀은 관리자나 직원 관리 권한이 있는 직원만 바꿀 수 있어요", HttpStatus.FORBIDDEN);
        }
        return caller;
    }

    /** 쓰기 트랜잭션 — 동시에 같은 이름을 만든 경우(유니크 제약)는 409로 */
    private <T> T write(Supplier<T> body) {
        try {
            return tx.execute(s -> body.get());
        } catch (DataIntegrityViolationException e) {
            throw new CustomException("이미 있는 팀 이름이에요", HttpStatus.CONFLICT);
        }
    }

    // ───────────── 보기 ─────────────

    private TeamDto.Teams view(Long companyId) {
        TeamDirectory.Snapshot snap = directory.snapshot(companyId);
        List<Member> active = members.findByCompanyIdAndStatus(companyId, Member.MemberStatus.ACTIVE);
        Map<Long, Member> byId = active.stream().collect(Collectors.toMap(Member::getId, m -> m));
        Set<Long> inAnyTeam = new HashSet<>();

        List<TeamDto.Team> result = new ArrayList<>();
        for (CompanyTeam team : snap.teams()) {
            List<TeamDto.Person> people = new ArrayList<>();
            for (Long memberId : snap.memberIdsByTeam().getOrDefault(team.getId(), List.of())) {
                Member m = byId.get(memberId);
                if (m != null) { // 탈퇴·비활성 직원은 보이지 않는다
                    people.add(person(m));
                    inAnyTeam.add(memberId);
                }
            }
            people.sort(PERSON_ORDER);
            result.add(new TeamDto.Team(team.getId(), team.getName(), team.getSortOrder(), people));
        }
        List<TeamDto.Person> unassigned = active.stream().filter(m -> !inAnyTeam.contains(m.getId()))
                .map(TeamService::person).sorted(PERSON_ORDER).toList();
        return new TeamDto.Teams(result, unassigned);
    }

    private TeamDto.Team teamView(CompanyTeam team) {
        List<Long> ids = teamMembers.findByTeamId(team.getId()).stream().map(CompanyTeamMember::getMemberId).toList();
        List<TeamDto.Person> people = members.findAllById(ids).stream()
                .filter(m -> m.getStatus() == Member.MemberStatus.ACTIVE)
                .map(TeamService::person).sorted(PERSON_ORDER).toList();
        return new TeamDto.Team(team.getId(), team.getName(), team.getSortOrder(), people);
    }

    private static final java.util.Comparator<TeamDto.Person> PERSON_ORDER = java.util.Comparator
            .comparing((TeamDto.Person p) -> p.name() == null ? "" : p.name())
            .thenComparing(TeamDto.Person::memberId);

    private static TeamDto.Person person(Member m) {
        return new TeamDto.Person(m.getId(), String.valueOf(m.getId()), m.getName(), MemberTeams.positionName(m));
    }

    private static CustomException bad(String message) {
        return new CustomException(message, HttpStatus.BAD_REQUEST);
    }
}
