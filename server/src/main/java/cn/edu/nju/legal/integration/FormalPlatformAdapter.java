package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.annotation.GuideRegistry;
import cn.edu.nju.legal.common.AuditService;
import cn.edu.nju.legal.document.DocumentService;
import cn.edu.nju.legal.formal.FormalPlatformAccess;
import cn.edu.nju.legal.formal.FormalProblem;
import cn.edu.nju.legal.team.TeamAccess;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

final class FormalPlatformAdapter implements FormalPlatformAccess {
    private final GuideRegistry guides;
    private final TeamAccess teams;
    private final DocumentService documents;
    private final AuditService audit;

    FormalPlatformAdapter(TeamAccess teams, DocumentService documents, AuditService audit,GuideRegistry guides) {
        this.guides=guides;
        this.teams = teams;
        this.documents = documents;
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
        return documents.lockFormalRevision(teamId, revisionId)
            .map(value -> new Revision(value.revisionId(), value.title(), value.confirmed(),
                value.archived(), value.documentId()));
    }

    @Override
    public boolean guideAvailable(String teamId, String guideVersion) {
        return guides.available(teamId,guideVersion);
    }

    @Override
    public void audit(String actorId, String teamId, String objectId, String action, Instant at) {
        audit.success(actorId, "TEAM", teamId, objectId, action, at);
    }
}
