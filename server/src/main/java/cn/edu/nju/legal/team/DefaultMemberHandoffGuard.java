package cn.edu.nju.legal.team;

import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class DefaultMemberHandoffGuard implements MemberHandoffGuard {
    @Override
    public void requireHandoffComplete(String teamId, String actorId, String memberId, Set<TeamRole> removedRoles) {
    }
}
