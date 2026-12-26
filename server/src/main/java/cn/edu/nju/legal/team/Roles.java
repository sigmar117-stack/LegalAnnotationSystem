package cn.edu.nju.legal.team;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class Roles {
    public static final String OWNER_LABEL = "最高管理";

    private Roles() {
    }

    public static Set<TeamRole> effective(boolean owner, Set<TeamRole> explicit) {
        EnumSet<TeamRole> roles = explicit.isEmpty()
            ? EnumSet.noneOf(TeamRole.class)
            : EnumSet.copyOf(explicit);
        if (owner) {
            roles.add(TeamRole.ADMIN);
        }
        return roles;
    }

    public static List<String> display(boolean owner, Set<TeamRole> explicit) {
        List<String> out = new ArrayList<>();
        if (owner) {
            out.add(OWNER_LABEL);
        }
        for (TeamRole role : List.of(TeamRole.ADMIN, TeamRole.ANNOTATOR, TeamRole.CURATOR)) {
            if (explicit.contains(role) && !(owner && role == TeamRole.ADMIN)) {
                out.add(role.label());
            }
        }
        return out;
    }

    public static boolean isManager(boolean owner, Set<TeamRole> explicit) {
        return owner || explicit.contains(TeamRole.ADMIN);
    }
}
