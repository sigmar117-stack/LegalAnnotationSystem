package cn.edu.nju.legal.team;

import cn.edu.nju.legal.common.ApiException;
import java.util.Set;

public final class RolePolicy {
    private RolePolicy() {
    }

    public static void checkRoleChange(boolean actorOwner, boolean actorIsTarget, boolean targetOwner,
                                       Set<TeamRole> targetOldExplicit, Set<TeamRole> desiredExplicit) {
        if (actorOwner) {
            return;
        }
        if (!actorIsTarget && (targetOwner || targetOldExplicit.contains(TeamRole.ADMIN))) {
            throw ApiException.forbidden("无权修改管理员或最高管理的身份");
        }
        boolean oldAdmin = targetOldExplicit.contains(TeamRole.ADMIN);
        boolean newAdmin = desiredExplicit.contains(TeamRole.ADMIN);
        if (oldAdmin != newAdmin) {
            throw ApiException.forbidden("只有最高管理可以授予或撤销管理员身份");
        }
    }

    public static void checkRemove(boolean actorOwner, boolean actorIsTarget, boolean targetOwner,
                                   Set<TeamRole> targetOldExplicit) {
        if (targetOwner) {
            throw new ApiException(409, "INVALID_STATE", "移除最高管理前须先转交最高管理");
        }
        if (!actorOwner && !actorIsTarget && targetOldExplicit.contains(TeamRole.ADMIN)) {
            throw ApiException.forbidden("无权移除管理员");
        }
    }
}
