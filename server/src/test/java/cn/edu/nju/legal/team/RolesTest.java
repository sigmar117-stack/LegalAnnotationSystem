package cn.edu.nju.legal.team;

import cn.edu.nju.legal.common.ApiException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RolesTest {
    @Test
    void displaysOwnerAndExplicitRoles() {
        assertEquals(List.of("最高管理"), Roles.display(true, Set.of()));
        assertEquals(List.of("最高管理", "标注员"),
            Roles.display(true, EnumSet.of(TeamRole.ANNOTATOR)));
        assertEquals(List.of("管理员", "标注员"),
            Roles.display(false, EnumSet.of(TeamRole.ADMIN, TeamRole.ANNOTATOR)));
        assertEquals(Set.of(TeamRole.ADMIN), Roles.effective(true, Set.of()));
        assertEquals(Set.of(TeamRole.ANNOTATOR), Roles.effective(false, Set.of(TeamRole.ANNOTATOR)));
    }

    @Test
    void plainAdminCannotTouchAdminsOrGrantAdmin() {
        assertEquals(403, assertThrows(ApiException.class, () -> RolePolicy.checkRoleChange(
            false, false, false, EnumSet.of(TeamRole.ADMIN), EnumSet.of(TeamRole.ANNOTATOR))).getStatus());
        assertEquals(403, assertThrows(ApiException.class, () -> RolePolicy.checkRoleChange(
            false, false, true, Set.of(), EnumSet.of(TeamRole.ANNOTATOR))).getStatus());
        assertEquals(403, assertThrows(ApiException.class, () -> RolePolicy.checkRoleChange(
            false, false, false, Set.of(), EnumSet.of(TeamRole.ADMIN))).getStatus());
        assertDoesNotThrow(() -> RolePolicy.checkRoleChange(
            false, false, false, Set.of(), EnumSet.of(TeamRole.ANNOTATOR)));
    }

    @Test
    void plainAdminKeepsOwnAdminRoleWhenGrantingSelfOtherRoles() {
        assertEquals(403, assertThrows(ApiException.class, () -> RolePolicy.checkRoleChange(
            false, true, false, EnumSet.of(TeamRole.ADMIN), EnumSet.of(TeamRole.ANNOTATOR))).getStatus());
        assertDoesNotThrow(() -> RolePolicy.checkRoleChange(
            false, true, false, EnumSet.of(TeamRole.ADMIN), EnumSet.of(TeamRole.ADMIN, TeamRole.ANNOTATOR)));
    }

    @Test
    void ownerCannotBeRemovedAndAdminRemovalIsOwnerOnly() {
        assertEquals(409, assertThrows(ApiException.class, () -> RolePolicy.checkRemove(
            true, false, true, Set.of())).getStatus());
        assertEquals(403, assertThrows(ApiException.class, () -> RolePolicy.checkRemove(
            false, false, false, EnumSet.of(TeamRole.ADMIN))).getStatus());
        assertDoesNotThrow(() -> RolePolicy.checkRemove(true, false, false, EnumSet.of(TeamRole.ADMIN)));
        assertDoesNotThrow(() -> RolePolicy.checkRemove(false, true, false, EnumSet.of(TeamRole.ADMIN)));
    }
}
