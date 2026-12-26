package cn.edu.nju.legal.formal;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/** Boundary to the platform and annotation modules; implementations must use real shared data. */
public interface FormalPlatformAccess {
    enum Role { ADMIN, ANNOTATOR, CURATOR }
    enum MembershipLock { SHARED, EXCLUSIVE }

    /** Lock the stable team membership gate in the calling database transaction. */
    void lockMembershipScope(String teamId, MembershipLock mode);

    default Set<Role> lockedRoles(String teamId, String actorId, MembershipLock mode) {
        if (actorId == null || actorId.isBlank())
            throw new FormalProblem(401, "UNAUTHENTICATED", "请先登录");
        lockMembershipScope(teamId, mode);
        return roles(teamId, actorId);
    }

    Set<Role> roles(String teamId, String actorId);

    Optional<Revision> revision(String teamId, String revisionId);

    boolean guideAvailable(String teamId, String guideVersion);

    void audit(String actorId, String teamId, String objectId, String action, Instant at);

    record Revision(String id, String title, boolean confirmed, boolean archived, String documentId) {
        public Revision(String id, String title, boolean confirmed, boolean archived) {
            this(id, title, confirmed, archived, null);
        }
    }
}
