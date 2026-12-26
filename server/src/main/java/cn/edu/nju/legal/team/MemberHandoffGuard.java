package cn.edu.nju.legal.team;

import java.util.Set;

/**
 * 成员被移除或撤销身份前的交接检查。正式标注模块合入后以真实
 * FormalTaskService.requireMemberHandoffComplete 实现替换默认空实现。
 */
public interface MemberHandoffGuard {
    void requireHandoffComplete(String teamId, String actorId, String memberId, Set<TeamRole> removedRoles);
}
