package cn.edu.nju.legal.team;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TeamMapper {
    record TeamRow(String id, String name, String inviteCode, String ownerId, String status,
                   String createdBy, Instant createdAt, Instant updatedAt, Instant dissolvedAt) {
    }

    record MembershipRow(String teamId, String teamName, String ownerId) {
    }

    record RoleRow(String teamId, String accountId, String role) {
    }

    record MemberRow(String teamId, String accountId, boolean active, Instant joinedAt, Instant removedAt) {
    }

    record MemberView(String accountId, String name, String email, Instant joinedAt) {
    }

    record JoinRequestRow(String id, String teamId, String accountId, String note, String status,
                          String reviewedBy, Instant reviewedAt, Instant createdAt,
                          String accountName, String accountEmail) {
    }

    TeamRow findById(@Param("id") String id);

    TeamRow lockById(@Param("id") String id);

    TeamRow lockByIdShared(@Param("id") String id);

    TeamRow findByInviteCode(@Param("inviteCode") String inviteCode);

    int insertTeam(TeamRow row);

    int updateInviteCode(@Param("id") String id, @Param("inviteCode") String inviteCode,
                         @Param("updatedAt") Instant updatedAt);

    int updateOwner(@Param("id") String id, @Param("ownerId") String ownerId, @Param("updatedAt") Instant updatedAt);

    int dissolve(@Param("id") String id, @Param("dissolvedAt") Instant dissolvedAt,
                 @Param("updatedAt") Instant updatedAt);

    String findAccountName(@Param("accountId") String accountId);

    List<MembershipRow> listActiveTeamsForAccount(@Param("accountId") String accountId);

    List<RoleRow> listActiveRolesForAccount(@Param("accountId") String accountId);

    List<MemberView> listActiveMembers(@Param("teamId") String teamId);

    List<RoleRow> listActiveRolesByTeam(@Param("teamId") String teamId);

    MemberRow findMember(@Param("teamId") String teamId, @Param("accountId") String accountId);

    MemberRow lockMember(@Param("teamId") String teamId, @Param("accountId") String accountId);

    int insertMember(@Param("teamId") String teamId, @Param("accountId") String accountId,
                     @Param("joinedAt") Instant joinedAt);

    int reactivateMember(@Param("teamId") String teamId, @Param("accountId") String accountId,
                         @Param("joinedAt") Instant joinedAt);

    int deactivateMember(@Param("teamId") String teamId, @Param("accountId") String accountId,
                         @Param("removedAt") Instant removedAt);

    List<RoleRow> listRolesOfMember(@Param("teamId") String teamId, @Param("accountId") String accountId);

    int deleteRolesOfMember(@Param("teamId") String teamId, @Param("accountId") String accountId);

    int insertRole(@Param("teamId") String teamId, @Param("accountId") String accountId,
                   @Param("role") String role, @Param("grantedBy") String grantedBy,
                   @Param("grantedAt") Instant grantedAt);

    int insertJoinRequest(JoinRequestRow row);

    JoinRequestRow lockJoinRequest(@Param("id") String id);

    JoinRequestRow findPendingJoinRequest(@Param("teamId") String teamId, @Param("accountId") String accountId);

    List<JoinRequestRow> listJoinRequests(@Param("teamId") String teamId, @Param("status") String status);

    int updateJoinRequestStatus(@Param("id") String id, @Param("status") String status,
                                @Param("reviewedBy") String reviewedBy, @Param("reviewedAt") Instant reviewedAt);
}
