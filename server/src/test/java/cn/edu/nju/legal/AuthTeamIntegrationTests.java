package cn.edu.nju.legal;

import cn.edu.nju.legal.auth.RegistrationService;
import cn.edu.nju.legal.auth.SystemDomain;
import cn.edu.nju.legal.auth.TestIdentitySeeder;
import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.team.MemberHandoffGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 MySQL 集成测试。仅在设置环境变量 LEGAL_TEST_DB_URL 时运行；
 * 先把 01-platform.sql 导入独立测试库，再执行 mvnw test。
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "LEGAL_TEST_DB_URL", matches = ".+")
class AuthTeamIntegrationTests {
    private static final String PASSWORD = "test2026";

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("LEGAL_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> env("LEGAL_TEST_DB_USERNAME", "root"));
        registry.add("spring.datasource.password", () -> env("LEGAL_TEST_DB_PASSWORD", ""));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private TestIdentitySeeder seeder;
    @Autowired
    private RegistrationService registrations;
    @MockitoBean
    private MemberHandoffGuard handoffGuard;

    @BeforeEach
    void resetDatabase() {
        for (String table : List.of("audit_log", "team_member_role", "team_join_request", "team_member",
            "document_revision", "document", "team", "account_session", "registration_request", "account")) {
            jdbc.update("DELETE FROM " + table);
        }
        seeder.seed(PASSWORD);
    }

    @Test
    void loginReturnsOrganizationsAndRolesPerTeam() throws Exception {
        MvcResult login = mvc.perform(post("/api/formal/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", "admin@test.local", "password", PASSWORD))))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode body = body(login);
        assertTrue(body.get("ok").asBoolean());
        assertEquals("甲团管理员", body.at("/data/name").asText());
        assertEquals(2, body.at("/data/organizations").size());
        JsonNode teamA = findOrg(body.get("data"), "team-a");
        assertEquals("甲团", teamA.get("name").asText());
        assertEquals(List.of("最高管理"), texts(teamA.get("roles")));
        JsonNode teamB = findOrg(body.get("data"), "team-b");
        assertEquals("乙团", teamB.get("name").asText());
        assertEquals(List.of("标注员"), texts(teamB.get("roles")));

        Cookie cookie = cookie(login, "formal_session");
        MvcResult current = mvc.perform(get("/api/formal/sessions/current").cookie(cookie))
            .andExpect(status().isOk()).andReturn();
        assertEquals("甲团管理员", body(current).at("/data/name").asText());
        assertEquals(2, body(current).at("/data/organizations").size());

        MvcResult bad = mvc.perform(post("/api/formal/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", "admin@test.local", "password", "wrong-pass"))))
            .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("UNAUTHENTICATED", body(bad).get("code").asText());
        assertEquals("邮箱或密码错误", body(bad).get("message").asText());

        MvcResult teaching = mvc.perform(post("/api/teaching/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", "teacher@test.local", "password", PASSWORD))))
            .andExpect(status().isOk()).andReturn();
        assertEquals("测试教师", body(teaching).at("/data/name").asText());
        assertEquals(0, body(teaching).at("/data/organizations").size());
        assertEquals("teaching_session", cookie(teaching, "teaching_session").getName());
    }

    @Test
    void lockoutAfterFiveFailuresAndResetOnSuccess() throws Exception {
        for (int i = 0; i < 4; i++) {
            failLogin("ann1@test.local");
        }
        login("formal", "ann1@test.local", PASSWORD);
        assertEquals(0, jdbc.queryForObject(
            "SELECT failed_login_count FROM account WHERE id = 'u-ann1'", Integer.class));

        for (int i = 0; i < 5; i++) {
            failLogin("ann1@test.local");
        }
        MvcResult locked = mvc.perform(post("/api/formal/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", "ann1@test.local", "password", PASSWORD))))
            .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("登录失败次数过多，请稍后再试", body(locked).get("message").asText());
        assertNotNull(jdbc.queryForObject(
            "SELECT locked_until FROM account WHERE id = 'u-ann1'", Timestamp.class));

        jdbc.update("UPDATE account SET locked_until = ? WHERE id = 'u-ann1'",
            Timestamp.from(Instant.now().minusSeconds(60)));
        login("formal", "ann1@test.local", PASSWORD);
        assertEquals(0, jdbc.queryForObject(
            "SELECT failed_login_count FROM account WHERE id = 'u-ann1'", Integer.class));
    }

    @Test
    void logoutInvalidatesSession() throws Exception {
        Cookie cookie = login("formal", "ann1@test.local", PASSWORD);
        mvc.perform(get("/api/formal/sessions/current").cookie(cookie)).andExpect(status().isOk());
        mvc.perform(delete("/api/formal/sessions/current").cookie(cookie))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/formal/sessions/current").cookie(cookie))
            .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/formal/sessions/current")).andExpect(status().isNoContent());
    }

    @Test
    void logoutIsScopedToTheSessionDomain() throws Exception {
        Cookie teaching = login("teaching", "teacher@test.local", PASSWORD);
        Cookie formal = login("formal", "ann1@test.local", PASSWORD);

        mvc.perform(delete("/api/formal/sessions/current")
                .cookie(new Cookie("formal_session", teaching.getValue())))
            .andExpect(status().isNoContent());
        mvc.perform(delete("/api/teaching/sessions/current")
                .cookie(new Cookie("teaching_session", formal.getValue())))
            .andExpect(status().isNoContent());

        mvc.perform(get("/api/teaching/sessions/current").cookie(teaching)).andExpect(status().isOk());
        mvc.perform(get("/api/formal/sessions/current").cookie(formal)).andExpect(status().isOk());
        mvc.perform(delete("/api/teaching/sessions/current").cookie(teaching)).andExpect(status().isNoContent());
        mvc.perform(get("/api/teaching/sessions/current").cookie(teaching)).andExpect(status().isUnauthorized());
    }

    @Test
    void domainsAreIsolatedForSameEmail() throws Exception {
        registrations.createAccount(SystemDomain.TEACHING, "admin@test.local", "教学同名", "测试课程", "teach2026");
        MvcResult teaching = mvc.perform(post("/api/teaching/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", "admin@test.local", "password", "teach2026"))))
            .andExpect(status().isOk()).andReturn();
        assertEquals("教学同名", body(teaching).at("/data/name").asText());
        failLogin("admin@test.local");
        Cookie formalCookie = login("formal", "admin@test.local", PASSWORD);
        mvc.perform(get("/api/formal/sessions/current").cookie(formalCookie))
            .andExpect(status().isOk());
    }

    @Test
    void registrationSubmitApproveAndReject() throws Exception {
        MvcResult submitted = mvc.perform(post("/api/formal/registrations")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("name", "新申请人", "email", "New@Test.Local", "unit", "某大学"))))
            .andExpect(status().isCreated()).andReturn();
        String receipt = body(submitted).at("/data/receiptNo").asText();
        assertEquals("PENDING", body(submitted).at("/data/status").asText());
        assertTrue(receipt.startsWith("REG-"));

        MvcResult duplicate = mvc.perform(post("/api/formal/registrations")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("name", "新申请人", "email", "new@test.local", "unit", "某大学"))))
            .andExpect(status().isConflict()).andReturn();
        assertEquals("INVALID_STATE", body(duplicate).get("code").asText());

        mvc.perform(post("/api/formal/registrations")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("name", "新申请人", "email", "bad-email", "unit", "某大学"))))
            .andExpect(status().isUnprocessableEntity());

        registrations.approve(receipt, "initpass1");
        login("formal", "new@test.local", "initpass1");

        MvcResult existing = mvc.perform(post("/api/formal/registrations")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("name", "新申请人", "email", "new@test.local", "unit", "某大学"))))
            .andExpect(status().isConflict()).andReturn();
        assertTrue(body(existing).get("message").asText().contains("已有账号"));

        MvcResult second = mvc.perform(post("/api/formal/registrations")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("name", "被拒申请人", "email", "rejected@test.local", "unit", "某大学"))))
            .andExpect(status().isCreated()).andReturn();
        String rejectedReceipt = body(second).at("/data/receiptNo").asText();
        registrations.reject(rejectedReceipt, "单位信息不完整");
        ApiException again = assertThrows(ApiException.class,
            () -> registrations.approve(rejectedReceipt, "initpass2"));
        assertEquals(409, again.getStatus());

        mvc.perform(post("/api/formal/registrations")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("name", "被拒申请人", "email", "rejected@test.local", "unit", "某大学法学院"))))
            .andExpect(status().isCreated());
    }

    @Test
    void teamJoinApprovalRolesTransferAndDissolve() throws Exception {
        Cookie ann1 = login("formal", "ann1@test.local", PASSWORD);
        Cookie ann2 = login("formal", "ann2@test.local", PASSWORD);

        MvcResult created = mvc.perform(post("/api/formal/teams").cookie(ann1)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("name", "测试团队"))))
            .andExpect(status().isCreated()).andReturn();
        String teamId = body(created).at("/data/id").asText();
        String code = body(created).at("/data/inviteCode").asText();
        assertEquals(List.of("最高管理"), texts(body(created).at("/data/roles")));
        assertTrue(code.matches("[A-Z]{4}-[0-9]{4}"));

        MvcResult lookup = mvc.perform(post("/api/formal/teams/lookup").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("inviteCode", code))))
            .andExpect(status().isOk()).andReturn();
        assertEquals("NONE", body(lookup).at("/data/state").asText());

        MvcResult applied = mvc.perform(post("/api/formal/teams/join-requests").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("inviteCode", code, "note", "申请加入"))))
            .andExpect(status().isCreated()).andReturn();
        String requestId = body(applied).at("/data/requestId").asText();

        mvc.perform(post("/api/formal/teams/join-requests").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("inviteCode", code))))
            .andExpect(status().isConflict());
        MvcResult pendingLookup = mvc.perform(post("/api/formal/teams/lookup").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("inviteCode", code))))
            .andExpect(status().isOk()).andReturn();
        assertEquals("PENDING", body(pendingLookup).at("/data/state").asText());

        MvcResult requests = mvc.perform(get("/api/formal/teams/" + teamId + "/join-requests?status=PENDING")
                .cookie(ann1))
            .andExpect(status().isOk()).andReturn();
        assertEquals(1, body(requests).get("data").size());
        assertEquals("u-ann2", body(requests).at("/data/0/accountId").asText());

        mvc.perform(post("/api/formal/teams/" + teamId + "/join-requests/" + requestId + "/decision")
                .cookie(ann1).contentType(MediaType.APPLICATION_JSON).content(json(Map.of("approve", true))))
            .andExpect(status().isOk());

        JsonNode joined = findOrg(current("formal", ann2), teamId);
        assertNotNull(joined);
        assertEquals(0, joined.get("roles").size());

        mvc.perform(get("/api/formal/teams/" + teamId + "/members").cookie(ann2))
            .andExpect(status().isForbidden());

        mvc.perform(patch("/api/formal/teams/" + teamId + "/members/u-ann2/roles").cookie(ann1)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("roles", List.of("ANNOTATOR")))))
            .andExpect(status().isOk());
        assertEquals(List.of("标注员"), texts(findOrg(current("formal", ann2), teamId).get("roles")));

        MvcResult reset = mvc.perform(post("/api/formal/teams/" + teamId + "/invite-code/reset")
                .cookie(ann1))
            .andExpect(status().isOk()).andReturn();
        String newCode = body(reset).at("/data/inviteCode").asText();
        assertNotEquals(code, newCode);
        mvc.perform(post("/api/formal/teams/lookup").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("inviteCode", code))))
            .andExpect(status().isUnprocessableEntity());

        mvc.perform(post("/api/formal/teams/" + teamId + "/transfer-owner").cookie(ann1)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("newOwnerId", "u-ann2"))))
            .andExpect(status().isOk());
        assertEquals(List.of("最高管理", "标注员"), texts(findOrg(current("formal", ann2), teamId).get("roles")));
        assertEquals(0, findOrg(current("formal", ann1), teamId).get("roles").size());
        mvc.perform(post("/api/formal/teams/" + teamId + "/invite-code/reset").cookie(ann1))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/formal/teams/" + teamId + "/dissolve").cookie(ann2))
            .andExpect(status().isOk());
        assertNull(findOrg(current("formal", ann2), teamId));
        mvc.perform(get("/api/formal/teams/" + teamId).cookie(ann2))
            .andExpect(status().isForbidden());
    }

    @Test
    void crossTeamIsolationAndRoleBoundaries() throws Exception {
        Cookie admin = login("formal", "admin@test.local", PASSWORD);
        Cookie ann1 = login("formal", "ann1@test.local", PASSWORD);

        mvc.perform(get("/api/formal/teams/team-a/members").cookie(admin))
            .andExpect(status().isOk());
        mvc.perform(get("/api/formal/teams/team-b/members").cookie(admin))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/formal/teams/team-a/members").cookie(ann1))
            .andExpect(status().isForbidden());

        MvcResult teamB = mvc.perform(get("/api/formal/teams/team-b").cookie(admin))
            .andExpect(status().isOk()).andReturn();
        assertEquals(List.of("标注员"), texts(body(teamB).at("/data/roles")));
        assertTrue(body(teamB).at("/data/inviteCode").isNull());

        mvc.perform(patch("/api/formal/teams/team-a/members/u-ann2/roles").cookie(admin)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("roles", List.of("ADMIN")))))
            .andExpect(status().isOk());
        Cookie ann2 = login("formal", "ann2@test.local", PASSWORD);
        mvc.perform(patch("/api/formal/teams/team-a/members/u-ann1/roles").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("roles", List.of()))))
            .andExpect(status().isOk());
        mvc.perform(patch("/api/formal/teams/team-a/members/u-admin/roles").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("roles", List.of()))))
            .andExpect(status().isForbidden());
        mvc.perform(patch("/api/formal/teams/team-a/members/u-ann2/roles").cookie(ann2)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("roles", List.of("ANNOTATOR")))))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/formal/teams/team-a/invite-code/reset").cookie(ann2))
            .andExpect(status().isForbidden());
        mvc.perform(delete("/api/formal/teams/team-a/members/u-admin").cookie(ann2))
            .andExpect(status().isConflict());
    }

    @Test
    void handoffGuardBlocksRoleRevokeAndMemberRemoval() throws Exception {
        Cookie admin = login("formal", "admin@test.local", PASSWORD);
        doThrow(new ApiException(409, "INVALID_STATE", "成员仍有未交接的正式标注或裁定责任"))
            .when(handoffGuard).requireHandoffComplete(eq("team-a"), eq("u-admin"), eq("u-ann1"), anySet());

        mvc.perform(patch("/api/formal/teams/team-a/members/u-ann1/roles").cookie(admin)
                .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("roles", List.of()))))
            .andExpect(status().isConflict());
        assertEquals(1, jdbc.queryForObject(
            "SELECT COUNT(*) FROM team_member_role WHERE team_id='team-a' AND account_id='u-ann1' AND role='ANNOTATOR'",
            Integer.class));

        mvc.perform(delete("/api/formal/teams/team-a/members/u-ann1").cookie(admin))
            .andExpect(status().isConflict());
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
            "SELECT active FROM team_member WHERE team_id='team-a' AND account_id='u-ann1'", Boolean.class));

        doNothing().when(handoffGuard).requireHandoffComplete(any(), any(), any(), any());
        mvc.perform(delete("/api/formal/teams/team-a/members/u-ann1").cookie(admin))
            .andExpect(status().isOk());
        assertEquals(Boolean.FALSE, jdbc.queryForObject(
            "SELECT active FROM team_member WHERE team_id='team-a' AND account_id='u-ann1'", Boolean.class));
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM team_member_role WHERE team_id='team-a' AND account_id='u-ann1'", Integer.class));
        Cookie ann1 = login("formal", "ann1@test.local", PASSWORD);
        assertNull(findOrg(current("formal", ann1), "team-a"));
        assertFalse(jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_log WHERE org_id='team-a' AND object_id='u-ann1' AND action='MEMBER_REMOVED'",
            Integer.class) == 0);
    }

    private void failLogin(String email) throws Exception {
        mvc.perform(post("/api/formal/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", email, "password", "wrong-pass"))))
            .andExpect(status().isUnauthorized());
    }

    private Cookie login(String system, String email, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/" + system + "/sessions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", email, "password", password))))
            .andExpect(status().isOk()).andReturn();
        return cookie(result, system + "_session");
    }

    private JsonNode current(String system, Cookie cookie) throws Exception {
        MvcResult result = mvc.perform(get("/api/" + system + "/sessions/current").cookie(cookie))
            .andExpect(status().isOk()).andReturn();
        return body(result).get("data");
    }

    private static JsonNode findOrg(JsonNode accountData, String teamId) {
        for (JsonNode org : accountData.get("organizations")) {
            if (teamId.equals(org.get("id").asText())) {
                return org;
            }
        }
        return null;
    }

    private static Cookie cookie(MvcResult result, String expectedName) {
        String header = result.getResponse().getHeader("Set-Cookie");
        assertNotNull(header);
        String pair = header.split(";", 2)[0];
        int eq = pair.indexOf('=');
        String name = pair.substring(0, eq);
        assertEquals(expectedName, name);
        return new Cookie(name, pair.substring(eq + 1));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.asText()));
        return out;
    }
}
