package cn.edu.nju.legal.team;

import cn.edu.nju.legal.common.ApiException;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeamAccess {
    private final TeamMapper mapper;

    public TeamAccess(TeamMapper mapper) {
        this.mapper = mapper;
    }

    /** 供正式标注模块在自身事务内调用，按 SHARED/EXCLUSIVE 锁定团体行。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TeamMapper.TeamRow lockMembershipScope(String teamId, boolean shared) {
        if (teamId == null || teamId.isBlank()) {
            throw ApiException.invalid("缺少团体标识");
        }
        TeamMapper.TeamRow row = shared ? mapper.lockByIdShared(teamId) : mapper.lockById(teamId);
        if (row == null) {
            throw ApiException.forbidden("无权访问该团体");
        }
        return row;
    }

    @Transactional(readOnly = true)
    public Set<TeamRole> effectiveRoles(String teamId, String accountId) {
        TeamMapper.TeamRow team = mapper.findById(teamId);
        if (team == null || !"ACTIVE".equals(team.status())) {
            return Set.of();
        }
        TeamMapper.MemberRow member = mapper.findMember(teamId, accountId);
        if (member == null || !member.active()) {
            return Set.of();
        }
        return Roles.effective(team.ownerId().equals(accountId), explicitRoles(teamId, accountId));
    }

    @Transactional(readOnly = true)
    public boolean activeMember(String teamId, String accountId) {
        TeamMapper.MemberRow member = mapper.findMember(teamId, accountId);
        return member != null && member.active();
    }

    Set<TeamRole> explicitRoles(String teamId, String accountId) {
        return TeamRole.fromRows(mapper.listRolesOfMember(teamId, accountId).stream()
            .map(TeamMapper.RoleRow::role).toList());
    }
}
