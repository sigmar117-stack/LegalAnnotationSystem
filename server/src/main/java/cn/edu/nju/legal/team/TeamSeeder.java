package cn.edu.nju.legal.team;

import cn.edu.nju.legal.auth.TestIdentitySeeder;
import java.time.Instant;
import org.springframework.stereotype.Component;

@Component
public class TeamSeeder implements TestIdentitySeeder.TeamSeeder {
    private final TeamMapper mapper;

    public TeamSeeder(TeamMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public String ensureTeam(String id, String name, String inviteCode, String ownerId, Instant now) {
        TeamMapper.TeamRow existing = mapper.findById(id);
        if (existing != null) {
            return existing.id();
        }
        mapper.insertTeam(new TeamMapper.TeamRow(id, name, inviteCode, ownerId, "ACTIVE", ownerId, now, now, null));
        return id;
    }

    @Override
    public void ensureMember(String teamId, String accountId, String role, String grantedBy, Instant now) {
        TeamMapper.MemberRow member = mapper.findMember(teamId, accountId);
        if (member == null) {
            mapper.insertMember(teamId, accountId, now);
        } else if (!member.active()) {
            mapper.reactivateMember(teamId, accountId, now);
        }
        if (role != null) {
            boolean present = mapper.listRolesOfMember(teamId, accountId).stream()
                .anyMatch(row -> row.role().equals(role));
            if (!present) {
                mapper.insertRole(teamId, accountId, role, grantedBy, now);
            }
        }
    }
}
