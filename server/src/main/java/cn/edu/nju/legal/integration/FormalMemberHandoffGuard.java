package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.formal.FormalPlatformAccess.Role;
import cn.edu.nju.legal.formal.FormalTaskService;
import cn.edu.nju.legal.team.MemberHandoffGuard;
import cn.edu.nju.legal.team.TeamRole;
import java.util.EnumSet;
import java.util.Set;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class FormalMemberHandoffGuard implements MemberHandoffGuard {
    private final FormalTaskService tasks;

    public FormalMemberHandoffGuard(FormalTaskService tasks) {
        this.tasks = tasks;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireHandoffComplete(String teamId, String actorId, String memberId, Set<TeamRole> removedRoles) {
        Set<Role> relevant = EnumSet.noneOf(Role.class);
        if (removedRoles.contains(TeamRole.ANNOTATOR)) relevant.add(Role.ANNOTATOR);
        if (removedRoles.contains(TeamRole.CURATOR)) relevant.add(Role.CURATOR);
        if (!relevant.isEmpty()) tasks.requireMemberHandoffComplete(teamId, actorId, memberId, relevant);
    }
}
