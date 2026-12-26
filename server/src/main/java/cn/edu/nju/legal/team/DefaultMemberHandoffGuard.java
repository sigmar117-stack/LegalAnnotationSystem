package cn.edu.nju.legal.team;

import java.util.Set;

public class DefaultMemberHandoffGuard implements MemberHandoffGuard {
    @Override
    public void requireHandoffComplete(String teamId, String actorId, String memberId, Set<TeamRole> removedRoles) {
    }
}
