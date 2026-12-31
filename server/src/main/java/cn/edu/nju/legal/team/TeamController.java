package cn.edu.nju.legal.team;

import cn.edu.nju.legal.auth.AuthService;
import cn.edu.nju.legal.auth.OrganizationDirectory;
import cn.edu.nju.legal.auth.SystemDomain;
import cn.edu.nju.legal.common.ApiResponse;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/formal")
public class TeamController {
    private final AuthService auth;
    private final TeamService teams;

    public TeamController(AuthService auth, TeamService teams) {
        this.auth = auth;
        this.teams = teams;
    }

    public record CreateTeamInput(String name) {
    }

    public record LookupInput(String inviteCode) {
    }

    public record ApplyJoinInput(String inviteCode, String note) {
    }

    public record DecisionInput(Boolean approve) {
    }

    public record RolesInput(List<String> roles) {
    }

    public record TransferInput(String newOwnerId) {
    }

    @GetMapping("/teams")
    public ApiResponse.Success<List<OrganizationDirectory.Organization>> myTeams(
        @CookieValue(name = "formal_session", required = false) String token) {
        return ApiResponse.Success.of(teams.listMyTeams(actor(token)));
    }

    @PostMapping("/teams")
    public ResponseEntity<ApiResponse.Success<TeamService.CreatedTeam>> create(
        @CookieValue(name = "formal_session", required = false) String token,
        @RequestBody CreateTeamInput input) {
        TeamService.CreatedTeam created = teams.create(actor(token), input == null ? null : input.name());
        return ResponseEntity.status(201).body(ApiResponse.Success.of(created));
    }

    @PostMapping("/teams/lookup")
    public ApiResponse.Success<TeamService.LookupResult> lookup(
        @CookieValue(name = "formal_session", required = false) String token,
        @RequestBody LookupInput input) {
        return ApiResponse.Success.of(teams.lookup(actor(token), input == null ? null : input.inviteCode()));
    }

    @PostMapping("/teams/join-requests")
    public ResponseEntity<ApiResponse.Success<TeamService.JoinRequestCreated>> applyJoin(
        @CookieValue(name = "formal_session", required = false) String token,
        @RequestBody ApplyJoinInput input) {
        TeamService.JoinRequestCreated created = teams.applyJoin(actor(token),
            input == null ? null : input.inviteCode(), input == null ? null : input.note());
        return ResponseEntity.status(201).body(ApiResponse.Success.of(created));
    }

    @GetMapping("/teams/{teamId}")
    public ApiResponse.Success<TeamService.TeamSummary> detail(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId) {
        return ApiResponse.Success.of(teams.getTeam(actor(token), teamId));
    }

    @GetMapping("/teams/{teamId}/members")
    public ApiResponse.Success<List<TeamService.MemberInfo>> members(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId) {
        return ApiResponse.Success.of(teams.listMembers(actor(token), teamId));
    }

    @GetMapping("/teams/{teamId}/join-requests")
    public ApiResponse.Success<List<TeamService.JoinRequestInfo>> joinRequests(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId,
        @RequestParam(required = false) String status) {
        return ApiResponse.Success.of(teams.listJoinRequests(actor(token), teamId, status));
    }

    @PostMapping("/teams/{teamId}/join-requests/{requestId}/decision")
    public ApiResponse.Success<TeamService.JoinRequestInfo> decide(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId,
        @PathVariable String requestId, @RequestBody DecisionInput input) {
        return ApiResponse.Success.of(teams.decideJoinRequest(actor(token), teamId, requestId,
            input == null ? null : input.approve()));
    }

    @PatchMapping("/teams/{teamId}/members/{accountId}/roles")
    public ApiResponse.Success<TeamService.RoleResult> updateRoles(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId,
        @PathVariable String accountId, @RequestBody RolesInput input) {
        return ApiResponse.Success.of(teams.updateRoles(actor(token), teamId, accountId,
            input == null ? null : input.roles()));
    }

    @DeleteMapping("/teams/{teamId}/members/{accountId}")
    public ApiResponse.Success<TeamService.RemovedMember> removeMember(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId,
        @PathVariable String accountId) {
        return ApiResponse.Success.of(teams.removeMember(actor(token), teamId, accountId));
    }

    @PostMapping("/teams/{teamId}/invite-code/reset")
    public ApiResponse.Success<TeamService.InviteCodeResult> resetInviteCode(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId) {
        return ApiResponse.Success.of(teams.resetInviteCode(actor(token), teamId));
    }

    @PostMapping("/teams/{teamId}/transfer-owner")
    public ApiResponse.Success<TeamService.TransferResult> transferOwner(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId,
        @RequestBody TransferInput input) {
        return ApiResponse.Success.of(teams.transferOwner(actor(token), teamId,
            input == null ? null : input.newOwnerId()));
    }

    @PostMapping("/teams/{teamId}/dissolve")
    public ApiResponse.Success<TeamService.DissolveResult> dissolve(
        @CookieValue(name = "formal_session", required = false) String token, @PathVariable String teamId) {
        return ApiResponse.Success.of(teams.dissolve(actor(token), teamId));
    }

    private String actor(String token) {
        return auth.authenticate(SystemDomain.FORMAL, token).id();
    }
}
