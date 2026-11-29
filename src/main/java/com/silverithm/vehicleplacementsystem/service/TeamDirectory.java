package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.CompanyTeam;
import com.silverithm.vehicleplacementsystem.entity.CompanyTeamMember;
import com.silverithm.vehicleplacementsystem.entity.CompanyTeamSeed;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.repository.CompanyTeamMemberRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyTeamRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyTeamSeedRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 직원이 어느 팀인가 — 기관이 만든 팀({@code company_team})이 정한다.
 *
 * <p>기관의 팀을 처음 읽을 때 한 번만 직책·부서로 기본 팀을 채운다(지연 시드). 그 뒤로는 자동으로
 * 바뀌는 것이 없다 — 새 직원은 관리자가 넣기 전까지 팀이 없다. 시드는 별도 트랜잭션(REQUIRES_NEW)에서
 * 하고, 표시 행(company_team_seed)을 먼저 넣어 동시에 들어온 두 요청 중 하나만 채우게 한다.
 * 읽는 쪽 트랜잭션은 이미 스냅샷이 잡혀 있을 수 있어(MySQL REPEATABLE READ) 방금 채운 행이 안 보이므로,
 * 시드한 쪽에서 곧바로 읽어 돌려준다.
 */
@Service
@Slf4j
public class TeamDirectory {

    static final int NAME_MAX = 20;

    /** 한 기관의 팀 전체 — 정렬 순서대로, 팀마다 직원 id */
    public record Snapshot(List<CompanyTeam> teams, Map<Long, List<Long>> memberIdsByTeam) {

        /** 직원 → 팀 이름들(정렬 순서) */
        public Map<Long, List<String>> teamNamesByMember() {
            Map<Long, List<String>> result = new HashMap<>();
            for (CompanyTeam team : teams) {
                for (Long memberId : memberIdsByTeam.getOrDefault(team.getId(), List.of())) {
                    result.computeIfAbsent(memberId, k -> new ArrayList<>()).add(team.getName());
                }
            }
            return result;
        }
    }

    private final CompanyTeamRepository teams;
    private final CompanyTeamMemberRepository teamMembers;
    private final CompanyTeamSeedRepository seeds;
    private final MemberRepository members;
    private final TransactionTemplate requiresNew;

    public TeamDirectory(CompanyTeamRepository teams, CompanyTeamMemberRepository teamMembers,
                         CompanyTeamSeedRepository seeds, MemberRepository members,
                         PlatformTransactionManager txManager) {
        this.teams = teams;
        this.teamMembers = teamMembers;
        this.seeds = seeds;
        this.members = members;
        this.requiresNew = new TransactionTemplate(txManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 이 직원의 팀 이름들 (정렬 순서). 기관을 모르면 직원에서 찾는다 */
    public List<String> teamsOfMember(Long memberId) {
        if (memberId == null) {
            return List.of();
        }
        Member member = members.findById(memberId).orElse(null);
        if (member == null || member.getCompany() == null) {
            return List.of();
        }
        return teamsByMemberId(member.getCompany().getId(), List.of(memberId)).getOrDefault(memberId, List.of());
    }

    /** 직원 id → 팀 이름들. 팀 없는 직원은 빠진다 */
    public Map<Long, List<String>> teamsByMemberId(Long companyId, Collection<Long> memberIds) {
        if (memberIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<String>> all = snapshot(companyId).teamNamesByMember();
        Map<Long, List<String>> result = new LinkedHashMap<>();
        for (Long id : memberIds) {
            List<String> names = all.get(id);
            if (names != null) {
                result.put(id, names);
            }
        }
        return result;
    }

    /** 기관의 팀 전체. 처음이면 기본 팀을 채운 뒤의 모습 */
    public Snapshot snapshot(Long companyId) {
        if (seeds.existsById(companyId)) {
            return load(companyId);
        }
        return seedAndLoad(companyId);
    }

    /**
     * 시드가 끝났는지 확인하고, 아니면 채운다 — 팀을 바꾸기 전에 부른다(안 그러면 바꾼 뒤에 기본 팀이 섞여 들어온다).
     * 부르는 쪽은 이미 열린 트랜잭션이 없어야 한다(있으면 방금 채운 행이 그 트랜잭션에 안 보일 수 있다).
     */
    public void ensureSeeded(Long companyId) {
        if (!seeds.existsById(companyId)) {
            seedAndLoad(companyId);
        }
    }

    private Snapshot load(Long companyId) {
        List<CompanyTeam> ordered = teams.findByCompanyIdOrderBySortOrderAscIdAsc(companyId);
        Map<Long, List<Long>> byTeam = new HashMap<>();
        if (!ordered.isEmpty()) {
            for (CompanyTeamMember m : teamMembers.findByTeamIdIn(ordered.stream().map(CompanyTeam::getId).toList())) {
                byTeam.computeIfAbsent(m.getTeamId(), k -> new ArrayList<>()).add(m.getMemberId());
            }
        }
        return new Snapshot(ordered, byTeam);
    }

    private Snapshot seedAndLoad(Long companyId) {
        try {
            Snapshot seeded = requiresNew.execute(status -> {
                if (seeds.existsById(companyId)) {
                    return load(companyId); // 방금 다른 요청이 채웠다
                }
                seeds.saveAndFlush(new CompanyTeamSeed(companyId)); // 중복이면 여기서 막힌다
                seed(companyId);
                return load(companyId);
            });
            return seeded;
        } catch (DataIntegrityViolationException e) {
            // 동시에 들어온 다른 요청이 먼저 채웠다 — 그 결과를 읽는다
            log.info("[Team] 기본 팀 시드가 겹쳐 건너뜀: companyId={}", companyId);
            return requiresNew.execute(status -> load(companyId));
        }
    }

    /** 활성 직원을 부서(있으면)·직책 매핑으로 묶어 팀을 만든다. 사람이 한 명도 없는 팀은 만들지 않는다 */
    private void seed(Long companyId) {
        Map<String, List<Long>> byName = new TreeMap<>();
        for (Member m : members.findByCompanyIdAndStatus(companyId, Member.MemberStatus.ACTIVE)) {
            String name = sanitize(MemberTeams.resolve(m.getDepartment(), MemberTeams.positionName(m)));
            if (name != null) {
                byName.computeIfAbsent(name, k -> new ArrayList<>()).add(m.getId());
            }
        }
        List<String> order = new ArrayList<>();
        MemberTeams.PRESETS.stream().filter(byName::containsKey).forEach(order::add);
        byName.keySet().stream().filter(n -> !MemberTeams.PRESETS.contains(n))
                .sorted(Comparator.naturalOrder()).forEach(order::add);

        int sort = 0;
        for (String name : order) {
            CompanyTeam team = teams.save(new CompanyTeam(companyId, name, sort++));
            for (Long memberId : byName.get(name)) {
                teamMembers.save(new CompanyTeamMember(team.getId(), memberId));
            }
        }
        teams.flush();
    }

    /** 옛 부서 값이 팀 이름 규칙(띄어쓰기·@·쉼표 없음, 20자)에 안 맞으면 맞게 다듬는다. 비면 팀 없음 */
    static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("[\\s@,]", "");
        if (cleaned.length() > NAME_MAX) {
            cleaned = cleaned.substring(0, NAME_MAX);
        }
        return cleaned.isEmpty() ? null : cleaned;
    }
}
