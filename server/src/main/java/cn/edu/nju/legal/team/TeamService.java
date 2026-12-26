package cn.edu.nju.legal.team;

import cn.edu.nju.legal.auth.AccountRules;
import cn.edu.nju.legal.auth.OrganizationDirectory;
import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.common.AuditService;
import cn.edu.nju.legal.common.Ids;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeamService {
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String DIGITS = "0123456789";
    private static final Set<String> REQUEST_STATUSES = Set.of("PENDING", "APPROVED", "REJECTED");

    public record CreatedTeam(String id, String name, String ownerId, String inviteCode, List<String> roles) {
    }

    public record TeamSummary(String id, String name, String ownerId, String ownerName, List<String> roles,
                              String inviteCode) {
    }

    public record LookupResult(String teamId, String teamName, String state) {
    }

    public record JoinRequestCreated(String requestId, String teamId, String teamName, String status) {
    }

    public record MemberInfo(String accountId, String name, String email, boolean owner, List<String> roles,
                             Instant joinedAt) {
    }

    public record JoinRequestInfo(String id, String accountId, String accountName, String accountEmail,
                                  String note, String status, Instant createdAt, Instant reviewedAt) {
    }

    public record RoleResult(String accountId, List<String> roles) {
    }

    public record RemovedMember(String accountId, boolean removed) {
    }

    public record InviteCodeResult(String inviteCode) {
    }

    public record TransferResult(String id, String ownerId, String ownerName) {
    }

    public record DissolveResult(String id, String status) {
    }

    private final TeamMapper mapper;
    private final TeamOrganizationDirectory directory;
    private final MemberHandoffGuard handoff;
    private final AuditService audit;
    private final Clock clock;

    public TeamService(TeamMapper mapper, TeamOrganizationDirectory directory, ObjectProvider<MemberHandoffGuard> handoff,
                       AuditService audit, Clock clock) {
        this.mapper = mapper;
        this.directory = directory;
        this.handoff = handoff.getIfAvailable(DefaultMemberHandoffGuard::new);
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<OrganizationDirectory.Organization> listMyTeams(String actorId) {
        return directory.organizations(actorId, Instant.now(clock));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CreatedTeam create(String actorId, String name) {
        String teamName = AccountRules.requireText(name, "团体名称", 200);
        Instant now = Instant.now(clock);
        String teamId = Ids.newId();
        String inviteCode = newInviteCode();
        mapper.insertTeam(new TeamMapper.TeamRow(
            teamId, teamName, inviteCode, actorId, "ACTIVE", actorId, now, now, null));
        mapper.insertMember(teamId, actorId, now);
        audit.success(actorId, "TEAM", teamId, teamId, "TEAM_CREATED");
        return new CreatedTeam(teamId, teamName, actorId, inviteCode, List.of(Roles.OWNER_LABEL));
    }

    @Transactional(readOnly = true)
    public TeamSummary getTeam(String actorId, String teamId) {
        TeamMapper.TeamRow team = requireActiveTeam(teamId);
        TeamMapper.MemberRow member = mapper.findMember(teamId, actorId);
        if (member == null || !member.active()) {
            throw ApiException.forbidden("无权访问该团体");
        }
        boolean owner = team.ownerId().equals(actorId);
        Set<TeamRole> explicit = explicitRoles(teamId, actorId);
        boolean manager = Roles.isManager(owner, explicit);
        return new TeamSummary(team.id(), team.name(), team.ownerId(), mapper.findAccountName(team.ownerId()),
            Roles.display(owner, explicit), manager ? team.inviteCode() : null);
    }

    @Transactional(readOnly = true)
    public LookupResult lookup(String actorId, String inviteCode) {
        String code = normalizeCode(inviteCode);
        TeamMapper.TeamRow team = mapper.findByInviteCode(code);
        if (team == null || !"ACTIVE".equals(team.status())) {
            throw ApiException.invalid("身份码无效");
        }
        TeamMapper.MemberRow member = mapper.findMember(team.id(), actorId);
        if (member != null && member.active()) {
            return new LookupResult(team.id(), team.name(), "MEMBER");
        }
        if (mapper.findPendingJoinRequest(team.id(), actorId) != null) {
            return new LookupResult(team.id(), team.name(), "PENDING");
        }
        return new LookupResult(team.id(), team.name(), "NONE");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JoinRequestCreated applyJoin(String actorId, String inviteCode, String note) {
        String code = normalizeCode(inviteCode);
        TeamMapper.TeamRow found = mapper.findByInviteCode(code);
        if (found == null) {
            throw ApiException.invalid("身份码无效");
        }
        TeamMapper.TeamRow team = mapper.lockById(found.id());
        if (team == null || !"ACTIVE".equals(team.status()) || !team.inviteCode().equalsIgnoreCase(code)) {
            throw ApiException.invalid("身份码无效");
        }
        TeamMapper.MemberRow member = mapper.lockMember(team.id(), actorId);
        if (member != null && member.active()) {
            throw new ApiException(409, "INVALID_STATE", "你已在该团体中",
                Map.of("state", "MEMBER", "teamId", team.id(), "teamName", team.name()));
        }
        TeamMapper.JoinRequestRow pending = mapper.findPendingJoinRequest(team.id(), actorId);
        if (pending != null) {
            throw new ApiException(409, "INVALID_STATE", "已提交申请，等待管理员审核",
                Map.of("state", "PENDING", "teamId", team.id(), "teamName", team.name(), "requestId", pending.id()));
        }
        String noteText = AccountRules.optionalText(note, "申请说明", 500);
        Instant now = Instant.now(clock);
        String requestId = Ids.newId();
        mapper.insertJoinRequest(new TeamMapper.JoinRequestRow(
            requestId, team.id(), actorId, noteText, "PENDING", null, null, now, null, null));
        audit.success(actorId, "TEAM", team.id(), requestId, "JOIN_REQUESTED");
        return new JoinRequestCreated(requestId, team.id(), team.name(), "PENDING");
    }

    @Transactional(readOnly = true)
    public List<JoinRequestInfo> listJoinRequests(String actorId, String teamId, String status) {
        TeamMapper.TeamRow team = requireActiveTeam(teamId);
        requireManager(actorId, team);
        String filter = null;
        if (status != null && !status.isBlank()) {
            filter = status.trim().toUpperCase(Locale.ROOT);
            if (!REQUEST_STATUSES.contains(filter)) {
                throw ApiException.invalid("未知申请状态");
            }
        }
        List<JoinRequestInfo> out = new ArrayList<>();
        for (TeamMapper.JoinRequestRow row : mapper.listJoinRequests(teamId, filter)) {
            out.add(toInfo(row.id(), row.accountId(), row.accountName(), row.accountEmail(), row.note(),
                row.status(), row.createdAt(), row.reviewedAt()));
        }
        return out;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JoinRequestInfo decideJoinRequest(String actorId, String teamId, String requestId, Boolean approve) {
        if (approve == null) {
            throw ApiException.invalid("请选择通过或拒绝");
        }
        TeamMapper.TeamRow team = lockActiveTeam(teamId);
        requireManager(actorId, team);
        TeamMapper.JoinRequestRow request = mapper.lockJoinRequest(requestId);
        if (request == null || !request.teamId().equals(teamId)) {
            throw ApiException.notFound("申请不存在");
        }
        if (!"PENDING".equals(request.status())) {
            throw new ApiException(409, "INVALID_STATE", "申请已处理", Map.of("status", request.status()));
        }
        Instant now = Instant.now(clock);
        String nextStatus = approve ? "APPROVED" : "REJECTED";
        if (approve) {
            TeamMapper.MemberRow member = mapper.lockMember(teamId, request.accountId());
            if (member != null && member.active()) {
                throw new ApiException(409, "INVALID_STATE", "申请人已是成员");
            }
            if (member == null) {
                mapper.insertMember(teamId, request.accountId(), now);
            } else {
                mapper.reactivateMember(teamId, request.accountId(), now);
            }
            mapper.updateJoinRequestStatus(requestId, nextStatus, actorId, now);
            audit.success(actorId, "TEAM", teamId, requestId, "JOIN_APPROVED");
        } else {
            mapper.updateJoinRequestStatus(requestId, nextStatus, actorId, now);
            audit.success(actorId, "TEAM", teamId, requestId, "JOIN_REJECTED");
        }
        return toInfo(request.id(), request.accountId(), request.accountName(), request.accountEmail(),
            request.note(), nextStatus, request.createdAt(), now);
    }

    @Transactional(readOnly = true)
    public List<MemberInfo> listMembers(String actorId, String teamId) {
        TeamMapper.TeamRow team = requireActiveTeam(teamId);
        requireManager(actorId, team);
        Map<String, Set<TeamRole>> rolesByAccount = new HashMap<>();
        for (TeamMapper.RoleRow row : mapper.listActiveRolesByTeam(teamId)) {
            rolesByAccount.computeIfAbsent(row.accountId(), k -> EnumSet.noneOf(TeamRole.class))
                .add(TeamRole.parse(row.role()));
        }
        List<MemberInfo> out = new ArrayList<>();
        for (TeamMapper.MemberView row : mapper.listActiveMembers(teamId)) {
            boolean owner = team.ownerId().equals(row.accountId());
            Set<TeamRole> explicit = rolesByAccount.getOrDefault(row.accountId(), Set.of());
            out.add(new MemberInfo(row.accountId(), row.name(), row.email(), owner,
                Roles.display(owner, explicit), row.joinedAt()));
        }
        return out;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RoleResult updateRoles(String actorId, String teamId, String targetId, List<String> rolesRaw) {
        if (rolesRaw == null) {
            throw ApiException.invalid("请提供身份列表");
        }
        TeamMapper.TeamRow team = lockActiveTeam(teamId);
        requireManager(actorId, team);
        TeamMapper.MemberRow target = mapper.lockMember(teamId, targetId);
        if (target == null || !target.active()) {
            throw ApiException.notFound("成员不存在");
        }
        Set<TeamRole> desired = TeamRole.parseAll(rolesRaw);
        boolean actorOwner = team.ownerId().equals(actorId);
        boolean targetOwner = team.ownerId().equals(targetId);
        Set<TeamRole> oldExplicit = explicitRoles(teamId, targetId);
        RolePolicy.checkRoleChange(actorOwner, actorId.equals(targetId), targetOwner, oldExplicit, desired);
        if (targetOwner) {
            desired.remove(TeamRole.ADMIN);
        }
        Set<TeamRole> oldEffective = Roles.effective(targetOwner, oldExplicit);
        Set<TeamRole> newEffective = Roles.effective(targetOwner, desired);
        Set<TeamRole> removed = EnumSet.noneOf(TeamRole.class);
        removed.addAll(oldEffective);
        removed.removeAll(newEffective);
        if (!removed.isEmpty()) {
            handoff.requireHandoffComplete(teamId, actorId, targetId, Set.copyOf(removed));
        }
        mapper.deleteRolesOfMember(teamId, targetId);
        Instant now = Instant.now(clock);
        for (TeamRole role : desired) {
            mapper.insertRole(teamId, targetId, role.name(), actorId, now);
        }
        audit.success(actorId, "TEAM", teamId, targetId, "ROLES_UPDATED");
        return new RoleResult(targetId, Roles.display(targetOwner, desired));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RemovedMember removeMember(String actorId, String teamId, String targetId) {
        TeamMapper.TeamRow team = lockActiveTeam(teamId);
        boolean actorOwner = team.ownerId().equals(actorId);
        boolean actorIsTarget = actorId.equals(targetId);
        if (!actorIsTarget) {
            requireManager(actorId, team);
        } else {
            TeamMapper.MemberRow self = mapper.findMember(teamId, actorId);
            if (self == null || !self.active()) {
                throw ApiException.forbidden("无权访问该团体");
            }
        }
        TeamMapper.MemberRow target = mapper.lockMember(teamId, targetId);
        if (target == null || !target.active()) {
            throw ApiException.notFound("成员不存在");
        }
        boolean targetOwner = team.ownerId().equals(targetId);
        Set<TeamRole> oldExplicit = explicitRoles(teamId, targetId);
        RolePolicy.checkRemove(actorOwner, actorIsTarget, targetOwner, oldExplicit);
        handoff.requireHandoffComplete(teamId, actorId, targetId, Roles.effective(targetOwner, oldExplicit));
        Instant now = Instant.now(clock);
        mapper.deleteRolesOfMember(teamId, targetId);
        mapper.deactivateMember(teamId, targetId, now);
        audit.success(actorId, "TEAM", teamId, targetId, actorIsTarget ? "MEMBER_LEFT" : "MEMBER_REMOVED");
        return new RemovedMember(targetId, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InviteCodeResult resetInviteCode(String actorId, String teamId) {
        TeamMapper.TeamRow team = lockActiveTeam(teamId);
        if (!team.ownerId().equals(actorId)) {
            throw ApiException.forbidden("只有最高管理可以重置身份码");
        }
        String inviteCode = newInviteCode();
        mapper.updateInviteCode(teamId, inviteCode, Instant.now(clock));
        audit.success(actorId, "TEAM", teamId, teamId, "INVITE_CODE_RESET");
        return new InviteCodeResult(inviteCode);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransferResult transferOwner(String actorId, String teamId, String newOwnerId) {
        TeamMapper.TeamRow team = lockActiveTeam(teamId);
        if (!team.ownerId().equals(actorId)) {
            throw ApiException.forbidden("只有最高管理可以转交管理权限");
        }
        if (newOwnerId == null || newOwnerId.isBlank()) {
            throw ApiException.invalid("请选择接收成员");
        }
        if (newOwnerId.equals(actorId)) {
            throw ApiException.invalid("不能转交给本人");
        }
        TeamMapper.MemberRow target = mapper.lockMember(teamId, newOwnerId);
        if (target == null || !target.active()) {
            throw ApiException.invalid("接收成员不在本团体");
        }
        mapper.updateOwner(teamId, newOwnerId, Instant.now(clock));
        audit.success(actorId, "TEAM", teamId, newOwnerId, "OWNER_TRANSFERRED");
        return new TransferResult(teamId, newOwnerId, mapper.findAccountName(newOwnerId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DissolveResult dissolve(String actorId, String teamId) {
        if (teamId == null || teamId.isBlank()) {
            throw ApiException.invalid("缺少团体标识");
        }
        TeamMapper.TeamRow team = mapper.lockById(teamId);
        if (team == null) {
            throw ApiException.forbidden("无权访问该团体");
        }
        if (!team.ownerId().equals(actorId)) {
            throw ApiException.forbidden("只有最高管理可以解散团体");
        }
        if ("DISSOLVED".equals(team.status())) {
            return new DissolveResult(teamId, "DISSOLVED");
        }
        Instant now = Instant.now(clock);
        mapper.dissolve(teamId, now, now);
        audit.success(actorId, "TEAM", teamId, teamId, "TEAM_DISSOLVED");
        return new DissolveResult(teamId, "DISSOLVED");
    }

    private TeamMapper.TeamRow requireActiveTeam(String teamId) {
        if (teamId == null || teamId.isBlank()) {
            throw ApiException.invalid("缺少团体标识");
        }
        TeamMapper.TeamRow team = mapper.findById(teamId);
        if (team == null || !"ACTIVE".equals(team.status())) {
            throw ApiException.forbidden("无权访问该团体");
        }
        return team;
    }

    private TeamMapper.TeamRow lockActiveTeam(String teamId) {
        if (teamId == null || teamId.isBlank()) {
            throw ApiException.invalid("缺少团体标识");
        }
        TeamMapper.TeamRow team = mapper.lockById(teamId);
        if (team == null) {
            throw ApiException.forbidden("无权访问该团体");
        }
        if (!"ACTIVE".equals(team.status())) {
            throw new ApiException(409, "INVALID_STATE", "团体已解散");
        }
        return team;
    }

    private void requireManager(String actorId, TeamMapper.TeamRow team) {
        TeamMapper.MemberRow actor = mapper.findMember(team.id(), actorId);
        if (actor == null || !actor.active()) {
            throw ApiException.forbidden("无权访问该团体");
        }
        if (!Roles.isManager(team.ownerId().equals(actorId), explicitRoles(team.id(), actorId))) {
            throw ApiException.forbidden("需要管理员权限");
        }
    }

    private Set<TeamRole> explicitRoles(String teamId, String accountId) {
        return TeamRole.fromRows(mapper.listRolesOfMember(teamId, accountId).stream()
            .map(TeamMapper.RoleRow::role).toList());
    }

    private String newInviteCode() {
        for (int i = 0; i < 20; i++) {
            String code = Ids.randomChars(LETTERS, 4) + "-" + Ids.randomChars(DIGITS, 4);
            if (mapper.findByInviteCode(code) == null) {
                return code;
            }
        }
        throw new IllegalStateException("无法生成唯一身份码");
    }

    private static String normalizeCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.invalid("请输入身份码");
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static JoinRequestInfo toInfo(String id, String accountId, String accountName, String accountEmail,
                                          String note, String status, Instant createdAt, Instant reviewedAt) {
        return new JoinRequestInfo(id, accountId, accountName, accountEmail, note, status, createdAt, reviewedAt);
    }
}
