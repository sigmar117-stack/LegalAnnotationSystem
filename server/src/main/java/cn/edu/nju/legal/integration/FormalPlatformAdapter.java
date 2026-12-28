package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.annotation.Guide;
import cn.edu.nju.legal.common.AuditService;
import cn.edu.nju.legal.formal.FormalPlatformAccess;
import cn.edu.nju.legal.formal.FormalProblem;
import cn.edu.nju.legal.team.TeamAccess;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

final class FormalPlatformAdapter implements FormalPlatformAccess {
    private final TeamAccess teams;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    FormalPlatformAdapter(TeamAccess teams, JdbcTemplate jdbc, AuditService audit) {
        this.teams = teams;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Override
    public void lockMembershipScope(String teamId, MembershipLock mode) {
        if (!"ACTIVE".equals(teams.lockMembershipScope(teamId, mode == MembershipLock.SHARED).status()))
            throw FormalProblem.forbidden();
    }

    @Override
    public Set<Role> roles(String teamId, String actorId) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (var role : teams.effectiveRoles(teamId, actorId)) {
            roles.add(switch (role) {
                case ADMIN -> Role.ADMIN;
                case ANNOTATOR -> Role.ANNOTATOR;
                case CURATOR -> Role.CURATOR;
            });
        }
        return roles;
    }

    @Override
    public Optional<Revision> revision(String teamId, String revisionId) {
        return jdbc.query("""
            SELECT r.id, d.title, r.confirmed, d.status, d.id AS document_id
            FROM document_revision r JOIN document d ON d.id = r.document_id
            WHERE r.id = ? AND d.org_type = 'TEAM' AND d.org_id = ?
            FOR SHARE
            """, (row, index) -> new Revision(row.getString("id"), row.getString("title"),
                row.getBoolean("confirmed"), "ARCHIVED".equals(row.getString("status")),
                row.getString("document_id")), revisionId, teamId).stream().findFirst();
    }

    @Override
    public boolean guideAvailable(String teamId, String guideVersion) {
        return Guide.VERSION.equals(guideVersion);
    }

    @Override
    public void audit(String actorId, String teamId, String objectId, String action, Instant at) {
        audit.success(actorId, "TEAM", teamId, objectId, action, at);
    }
}
