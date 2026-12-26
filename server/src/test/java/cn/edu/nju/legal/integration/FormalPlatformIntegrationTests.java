package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.auth.TestIdentitySeeder;
import cn.edu.nju.legal.formal.FormalAnnotationAccess;
import cn.edu.nju.legal.formal.FormalReview;
import cn.edu.nju.legal.formal.FormalTaskService;
import cn.edu.nju.legal.formal.FormalWorkspaceService;
import cn.edu.nju.legal.team.TeamAccess;
import cn.edu.nju.legal.team.TeamSeeder;
import cn.edu.nju.legal.team.TeamService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("formal-annotation")
@EnabledIfEnvironmentVariable(named = "LEGAL_FORMAL_TEST_DB_URL", matches = ".+")
class FormalPlatformIntegrationTests {
    private static final String OWNER = "u-admin";
    private static final String FIRST = "u-ann1";
    private static final String SECOND = "u-ann2";
    private static final String CURATOR = "u-cur1";
    private static final String REPLACEMENT = "u-owner-b";
    private static final String PASSWORD = "integration-test2026";
    private static final String GUIDE = "v1.2";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestIdentitySeeder identities;
    @Autowired TeamSeeder members;
    @Autowired TeamService teamService;
    @Autowired TeamAccess teamAccess;
    @Autowired FormalTaskService tasks;
    @Autowired FormalWorkspaceService workspace;
    @Autowired PlatformTransactionManager transactionManager;

    private String team;
    private String revision;
    private Cookie ownerCookie;
    private Cookie annotatorCookie;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("LEGAL_FORMAL_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("LEGAL_TEST_DB_USERNAME", "root"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("LEGAL_TEST_DB_PASSWORD", ""));
    }

    @BeforeEach
    void seedTeam() {
        identities.seed(PASSWORD);
        team = teamService.create(OWNER, "联合验收").id();
        Instant now = Instant.now();
        members.ensureMember(team, FIRST, "ANNOTATOR", OWNER, now);
        members.ensureMember(team, SECOND, "ANNOTATOR", OWNER, now);
        members.ensureMember(team, CURATOR, "CURATOR", OWNER, now);
        members.ensureMember(team, REPLACEMENT, "ANNOTATOR", OWNER, now);
        members.ensureMember(team, REPLACEMENT, "CURATOR", OWNER, now);
        String document = id();
        revision = id();
        jdbc.update("""
            INSERT INTO document(id, org_type, org_id, title, case_kind, created_by, created_at, updated_at)
            VALUES (?, 'TEAM', ?, '合成裁判理由', 'TEST', ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
            """, document, team, OWNER);
        jdbc.update("""
            INSERT INTO document_revision(id, document_id, revision_no, text, reason_start, reason_end, created_by, created_at)
            VALUES (?, ?, 1, '甲。', 0, 2, ?, UTC_TIMESTAMP(6))
            """, revision, document, OWNER);
        ownerCookie = login("admin@test.local");
        annotatorCookie = login("ann1@test.local");
    }

    @Test
    void blocksRemovalRetirementAndRoleRevocationUntilHandoff() {
        var task = startTask();
        assertStatus(401, perform(get(teamPath() + "/tasks")));
        assertStatus(403, perform(get(teamPath() + "/members/" + FIRST + "/formal-handoff").cookie(annotatorCookie)));
        var view = perform(get(teamPath() + "/members/" + FIRST + "/formal-handoff").cookie(ownerCookie));
        assertStatus(200, view);
        assertEquals(1, body(view).at("/data/assignments").size());

        assertConflict(revoke(FIRST));
        assertConflict(perform(delete(teamPath() + "/members/" + FIRST).cookie(ownerCookie)));
        assertConflict(perform(delete(teamPath() + "/members/" + FIRST).cookie(annotatorCookie)));
        assertConflict(revoke(CURATOR));
        assertEquals(1, roleCount(FIRST, "ANNOTATOR"));
        assertEquals(1, roleCount(CURATOR, "CURATOR"));
        assertEquals(1, memberActive(FIRST));
        assertEquals(0, membershipAuditCount());

        replaceFirst(task);
        var handoff = new FormalTaskService.CuratorHandoffInput(CURATOR, REPLACEMENT, "联调交接", id());
        assertStatus(200, perform(request(patch(teamPath() + "/tasks/" + task.taskId() + "/curators")
            .cookie(ownerCookie), handoff)));
        assertStatus(200, revoke(CURATOR));
        assertEquals(0, roleCount(CURATOR, "CURATOR"));
        assertStatus(200, perform(delete(teamPath() + "/members/" + FIRST).cookie(ownerCookie)));
        assertEquals(0, memberActive(FIRST));
        assertEquals(2, membershipAuditCount());
    }

    @Test
    void ordinaryMemberCanLeaveAndAdminOnlyRoleCanBeRevoked() {
        members.ensureMember(team, FIRST, "ADMIN", OWNER, Instant.now());
        assertStatus(200, perform(request(patch(teamPath() + "/members/" + FIRST + "/roles").cookie(ownerCookie),
            Map.of("roles", List.of("ANNOTATOR")))));
        assertEquals(0, roleCount(FIRST, "ADMIN"));
        assertEquals(1, roleCount(FIRST, "ANNOTATOR"));
        members.ensureMember(team, "u-owner-b", null, OWNER, Instant.now());
        assertStatus(200, revoke(REPLACEMENT));
        Cookie ordinary = login("owner-b@test.local");
        assertStatus(200, perform(delete(teamPath() + "/members/" + REPLACEMENT).cookie(ordinary)));
        assertEquals(0, memberActive(REPLACEMENT));
    }

    @Test
    void submissionFirstRetainsDutyAndBlocksConcurrentRevocation() throws Exception {
        var task = startTask();
        long draft = prepareSubmission(task);
        var statuses = race(() -> submit(task, draft), () -> revoke(FIRST));
        assertStatus(201, statuses.first());
        assertConflict(statuses.second());
        assertEquals(1, roleCount(FIRST, "ANNOTATOR"));
        assertEquals(1, submissionCount(task));
        assertEquals(0, membershipAuditCount());
    }

    @Test
    void committedRevocationRejectsWaitingSubmission() throws Exception {
        var task = startTask();
        long draft = prepareSubmission(task);
        var statuses = race(() -> {
            teamAccess.lockMembershipScope(team, false);
            replaceFirst(task);
            return revoke(FIRST);
        }, () -> submit(task, draft));
        assertStatus(200, statuses.first());
        assertStatus(403, statuses.second());
        assertEquals("FORBIDDEN", body(statuses.second()).path("code").asText());
        assertEquals(0, roleCount(FIRST, "ANNOTATOR"));
        assertEquals(0, submissionCount(task));
        assertEquals(1, membershipAuditCount());
    }

    private record Task(String taskId, String itemId, String firstAssignment, String secondAssignment) { }
    private record Requests(MvcResult first, MvcResult second) { }

    private Task startTask() {
        var input = new FormalTaskService.CreateInput("合成任务", GUIDE, Instant.now().plusSeconds(1800), CURATOR,
            List.of(CURATOR), List.of(new FormalTaskService.ItemInput(revision, null, null, List.of(FIRST, SECOND))), id());
        var created = perform(request(post(teamPath() + "/tasks").cookie(ownerCookie), input));
        assertStatus(201, created);
        JsonNode data = body(created).path("data");
        String taskId = data.path("taskId").asText();
        JsonNode item = data.path("items").get(0);
        String first = null;
        String second = null;
        for (JsonNode assignment : item.path("assignments")) {
            if (FIRST.equals(assignment.path("userId").asText())) first = assignment.path("assignmentId").asText();
            if (SECOND.equals(assignment.path("userId").asText())) second = assignment.path("assignmentId").asText();
        }
        assertNotNull(first);
        assertNotNull(second);
        assertStatus(200, perform(request(post(teamPath() + "/tasks/" + taskId + "/start").cookie(ownerCookie),
            Map.of("requestId", id()))));
        return new Task(taskId, item.path("taskItemId").asText(), first, second);
    }

    private void replaceFirst(Task task) {
        tasks.adjust(team, OWNER, task.itemId(), new FormalTaskService.AdjustInput(
            List.of(new FormalTaskService.AddAssignment(REPLACEMENT, null, task.firstAssignment())),
            List.of(task.firstAssignment()), List.of(), id()));
    }

    private long prepareSubmission(Task task) {
        for (Phase phase : List.of(Phase.CUT, Phase.ELEMENT)) {
            String code = phase == Phase.CUT ? null : "SF";
            submitPhase(FIRST, task.firstAssignment(), phase, code);
            submitPhase(SECOND, task.secondAssignment(), phase, code);
            Round round = workspace.review(team, CURATOR, task.itemId(), phase).round();
            workspace.decide(team, CURATOR, task.itemId(), new FormalWorkspaceService.DecisionInput(
                phase, round.roundNo(), round.phaseSourceRev(), Decision.PASS, null, snapshot(task.itemId(), code), id()));
        }
        return save(FIRST, task.firstAssignment(), "SF");
    }

    private void submitPhase(String actor, String assignment, Phase phase, String code) {
        long draft = save(actor, assignment, code);
        workspace.submitPhase(team, actor, assignment, new FormalWorkspaceService.PhaseInput(phase, draft, id()));
    }

    private long save(String actor, String assignment, String code) {
        var view = workspace.workspace(team, actor, assignment);
        return workspace.save(team, actor, assignment, new FormalWorkspaceService.SaveInput(view.draftRev(),
            view.phaseContext(), id(), snapshot(assignment, code), Map.of())).receipt().draftRev();
    }

    private Snapshot snapshot(String scope, String code) {
        return new Snapshot(scope, revision, GUIDE, List.of(new Element("e1", 1, 0, 2, code, null)), List.of());
    }

    private Requests race(Supplier<MvcResult> first, Supplier<MvcResult> second) throws Exception {
        var transactionHeld = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var locked = executor.submit(() -> inTransaction(() -> {
                MvcResult response = first.get();
                transactionHeld.countDown();
                await(release);
                return response;
            }));
            await(transactionHeld);
            var competing = executor.submit(() -> {
                secondStarted.countDown();
                return second.get();
            });
            await(secondStarted);
            assertThrows(TimeoutException.class, () -> competing.get(350, TimeUnit.MILLISECONDS));
            release.countDown();
            return new Requests(locked.get(12, TimeUnit.SECONDS), competing.get(12, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private <T> T inTransaction(Supplier<T> work) {
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return transaction.execute(status -> work.get());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(12, TimeUnit.SECONDS), "The competing transaction did not reach its barrier");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private MvcResult submit(Task task, long draft) {
        return perform(request(post(teamPath() + "/assignments/" + task.firstAssignment() + "/submissions")
            .cookie(annotatorCookie), new FormalWorkspaceService.SubmitInput(draft, id())));
    }

    private MvcResult revoke(String member) {
        return perform(request(patch(teamPath() + "/members/" + member + "/roles").cookie(ownerCookie),
            Map.of("roles", List.of())));
    }

    private Cookie login(String email) {
        var result = perform(request(post("/api/formal/sessions"), Map.of("email", email, "password", PASSWORD)));
        assertStatus(200, result);
        Cookie cookie = result.getResponse().getCookie("formal_session");
        assertNotNull(cookie);
        return cookie;
    }

    private String teamPath() { return "/api/formal/teams/" + team; }
    private static String id() { return UUID.randomUUID().toString(); }

    private int roleCount(String member, String role) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM team_member_role WHERE team_id=? AND account_id=? AND role=?",
            Integer.class, team, member, role);
    }

    private int memberActive(String member) {
        return jdbc.queryForObject("SELECT active FROM team_member WHERE team_id=? AND account_id=?", Integer.class, team, member);
    }

    private int submissionCount(Task task) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM formal_submission WHERE assignment_id=?",
            Integer.class, task.firstAssignment());
    }

    private int membershipAuditCount() {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM audit_log WHERE org_id=? AND action IN ('ROLES_UPDATED','MEMBER_REMOVED','MEMBER_LEFT')
            """, Integer.class, team);
    }

    private MockHttpServletRequestBuilder request(MockHttpServletRequestBuilder builder, Object payload) {
        return builder.contentType("application/json").content(assertDoesNotThrow(() -> json.writeValueAsString(payload)));
    }

    private MvcResult perform(MockHttpServletRequestBuilder builder) {
        return assertDoesNotThrow(() -> mvc.perform(builder).andReturn());
    }

    private JsonNode body(MvcResult result) {
        return assertDoesNotThrow(() -> json.readTree(result.getResponse().getContentAsByteArray()));
    }

    private static void assertStatus(int expected, MvcResult result) {
        assertEquals(expected, result.getResponse().getStatus(), () ->
            new String(result.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8));
    }

    private void assertConflict(MvcResult result) {
        assertStatus(409, result);
        assertEquals("INVALID_STATE", body(result).path("code").asText());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestRules {
        @Bean
        FormalAnnotationAccess testAnnotationAccess(JdbcTemplate jdbc) {
            return new FormalAnnotationAccess() {
                @Override public Optional<Document> document(String team, String revision) {
                    return jdbc.query("""
                        SELECT r.id, r.text, r.reason_start, r.reason_end FROM document_revision r
                        JOIN document d ON d.id=r.document_id
                        WHERE d.org_type='TEAM' AND d.org_id=? AND r.id=?
                        """, (row, index) -> new Document(row.getString(1), row.getString(2),
                        new Range(row.getInt(3), row.getInt(4))), team, revision).stream().findFirst();
                }
                @Override public List<Issue> validate(Document d, Snapshot s, Phase p, boolean complete) { return List.of(); }
                @Override public Metric compare(Document d, Phase p, String guide, List<Snapshot> candidates) {
                    return new Metric("integration-fixture", p == Phase.CUT ? BigDecimal.ZERO : BigDecimal.valueOf(100));
                }
                @Override public FormalReview.DifferenceReport differences(Document d, List<Submission> candidates) {
                    throw new UnsupportedOperationException("This fixture tests membership and submission");
                }
                @Override public Map<String, Object> compile(Document d, Snapshot s) { return Map.of(); }
                @Override public List<Group> exchangeGroups(Document d, Snapshot s, Map<String, Object> graph) { return List.of(); }
            };
        }
    }
}
