package cn.edu.nju.legal.formal;

import cn.edu.nju.legal.common.AuditService;
import cn.edu.nju.legal.team.TeamAccess;
import cn.edu.nju.legal.team.TeamRole;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public record PlatformAdapter(TeamAccess access, AuditService audit, JdbcTemplate db) implements FormalPlatformAccess {
    public void lockMembershipScope(String team, MembershipLock mode) {
        if (!"ACTIVE".equals(access.lockMembershipScope(team, mode == MembershipLock.SHARED).status()))
            throw FormalProblem.forbidden();
    }

    public static Set<Role> convert(Set<TeamRole> roles) {
        return roles.stream().map(r -> Role.valueOf(r.name())).collect(Collectors.toSet());
    }
    public Set<Role> roles(String team, String actor) { return convert(access.effectiveRoles(team, actor)); }

    public Optional<Revision> revision(String team, String revision) {
        return db.query("""
            SELECT r.id, d.title, r.confirmed, d.status, d.id
              FROM document_revision r JOIN document d ON d.id=r.document_id
             WHERE d.org_type='TEAM' AND d.org_id=? AND r.id=? FOR SHARE
            """, (rs,i) -> new Revision(rs.getString(1), rs.getString(2), rs.getBoolean(3),
                "ARCHIVED".equals(rs.getString(4)), rs.getString(5)), team, revision).stream().findFirst();
    }
    public boolean guideAvailable(String team, String version) { return "v1.2".equals(version); }
    public void audit(String actor, String team, String object, String action, Instant at) {
        audit.success(actor, "TEAM", team, object, action);
    }
}
