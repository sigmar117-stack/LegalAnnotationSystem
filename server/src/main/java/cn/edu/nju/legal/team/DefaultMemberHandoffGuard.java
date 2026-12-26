package cn.edu.nju.legal.team;

import cn.edu.nju.legal.formal.FormalTaskService;
import cn.edu.nju.legal.formal.PlatformAdapter;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public record DefaultMemberHandoffGuard(FormalTaskService tasks) implements MemberHandoffGuard {
    @Override
    public void requireHandoffComplete(String teamId, String actorId, String memberId, Set<TeamRole> removedRoles) {
        if (removedRoles.contains(TeamRole.ANNOTATOR) || removedRoles.contains(TeamRole.CURATOR))
            tasks.requireMemberHandoffComplete(teamId, actorId, memberId, PlatformAdapter.convert(removedRoles));
    }
}
