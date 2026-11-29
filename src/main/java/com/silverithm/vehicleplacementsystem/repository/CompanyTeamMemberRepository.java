package com.silverithm.vehicleplacementsystem.repository;

import com.silverithm.vehicleplacementsystem.entity.CompanyTeamMember;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CompanyTeamMemberRepository extends JpaRepository<CompanyTeamMember, Long> {

    List<CompanyTeamMember> findByTeamIdIn(Collection<Long> teamIds);

    List<CompanyTeamMember> findByTeamId(Long teamId);

    List<CompanyTeamMember> findByMemberId(Long memberId);

    void deleteByTeamId(Long teamId);
}
