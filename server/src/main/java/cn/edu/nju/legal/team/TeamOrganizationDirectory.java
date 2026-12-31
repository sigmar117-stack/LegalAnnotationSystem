package cn.edu.nju.legal.team;

import cn.edu.nju.legal.auth.OrganizationDirectory;
import cn.edu.nju.legal.auth.SystemDomain;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class TeamOrganizationDirectory implements OrganizationDirectory {
    private final TeamMapper mapper;

    public TeamOrganizationDirectory(TeamMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public SystemDomain domain() {
        return SystemDomain.FORMAL;
    }

    @Override
    public List<Organization> organizations(String accountId, Instant now) {
        List<TeamMapper.MembershipRow> teams = mapper.listActiveTeamsForAccount(accountId);
        Map<String, Set<TeamRole>> rolesByTeam = new HashMap<>();
        for (TeamMapper.RoleRow row : mapper.listActiveRolesForAccount(accountId)) {
            rolesByTeam.computeIfAbsent(row.teamId(), k -> EnumSet.noneOf(TeamRole.class))
                .add(TeamRole.parse(row.role()));
        }
        List<Organization> out = new ArrayList<>();
        for (TeamMapper.MembershipRow team : teams) {
            boolean owner = team.ownerId().equals(accountId);
            Set<TeamRole> explicit = rolesByTeam.getOrDefault(team.teamId(), Set.of());
            out.add(new Organization(team.teamId(), team.teamName(), Roles.display(owner, explicit)));
        }
        return out;
    }
}
