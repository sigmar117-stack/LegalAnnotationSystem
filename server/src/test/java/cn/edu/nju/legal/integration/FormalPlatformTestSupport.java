package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.LegalApplication;
import cn.edu.nju.legal.auth.TestIdentitySeeder;
import cn.edu.nju.legal.formal.FormalAnnotationAccess;
import cn.edu.nju.legal.formal.FormalReview;
import cn.edu.nju.legal.formal.FormalTaskService;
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
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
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

@SpringBootTest(classes = {LegalApplication.class, FormalPlatformTestSupport.TestRules.class})
@AutoConfigureMockMvc
@ActiveProfiles("formal-annotation")
abstract class FormalPlatformTestSupport {
    static final String OWNER = "u-admin";
    static final String FIRST = "u-ann1";
    static final String SECOND = "u-ann2";
    static final String CURATOR = "u-cur1";
    static final String REPLACEMENT = "u-owner-b";
    static final String PASSWORD = "integration-test2026";
    static final String GUIDE = "v1.2";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestIdentitySeeder identities;
    @Autowired TeamSeeder members;
    @Autowired TeamService teamService;
    @Autowired FormalTaskService tasks;
    @Autowired PlatformTransactionManager transactionManager;

    String team;
    String revision;
    Cookie ownerCookie;
    Cookie annotatorCookie;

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
        revision = insertDocument("合成裁判理由", "甲。");
        ownerCookie = login("admin@test.local");
        annotatorCookie = login("ann1@test.local");
    }

    String insertDocument(String title, String text) {
        String documentId = id();
        String revisionId = id();
        jdbc.update("""
            INSERT INTO document(id, org_type, org_id, title, case_kind, created_by, created_at, updated_at)
            VALUES (?, 'TEAM', ?, ?, 'TEST', ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
            """, documentId, team, title, OWNER);
        jdbc.update("""
            INSERT INTO document_revision(id, document_id, revision_no, text, reason_start, reason_end, created_by, created_at)
            VALUES (?, ?, 1, ?, 0, ?, ?, UTC_TIMESTAMP(6))
            """, revisionId, documentId, text, text.length(), OWNER);
        return revisionId;
    }

    <T> T inTransaction(Supplier<T> work) {
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return transaction.execute(status -> work.get());
    }

    static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(12, TimeUnit.SECONDS), "The competing transaction did not reach its barrier");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    MvcResult revoke(String member) {
        return perform(request(patch(teamPath() + "/members/" + member + "/roles").cookie(ownerCookie),
            Map.of("roles", List.of())));
    }

    Cookie login(String email) {
        var result = perform(request(post("/api/formal/sessions"), Map.of("email", email, "password", PASSWORD)));
        assertStatus(200, result);
        Cookie cookie = result.getResponse().getCookie("formal_session");
        assertNotNull(cookie);
        return cookie;
    }

    String teamPath() { return "/api/formal/teams/" + team; }
    static String id() { return UUID.randomUUID().toString(); }

    int roleCount(String member, String role) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM team_member_role WHERE team_id=? AND account_id=? AND role=?",
            Integer.class, team, member, role);
    }

    int memberActive(String member) {
        return jdbc.queryForObject("SELECT active FROM team_member WHERE team_id=? AND account_id=?", Integer.class, team, member);
    }

    int membershipAuditCount() {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM audit_log WHERE org_id=? AND action IN ('ROLES_UPDATED','MEMBER_REMOVED','MEMBER_LEFT')
            """, Integer.class, team);
    }

    MockHttpServletRequestBuilder request(MockHttpServletRequestBuilder builder, Object payload) {
        return builder.contentType("application/json").content(assertDoesNotThrow(() -> json.writeValueAsString(payload)));
    }

    MvcResult perform(MockHttpServletRequestBuilder builder) {
        return assertDoesNotThrow(() -> mvc.perform(builder).andReturn());
    }

    JsonNode body(MvcResult result) {
        return assertDoesNotThrow(() -> json.readTree(result.getResponse().getContentAsByteArray()));
    }

    static void assertStatus(int expected, MvcResult result) {
        assertEquals(expected, result.getResponse().getStatus(), () ->
            new String(result.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8));
    }

    void assertConflict(MvcResult result) {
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
                    return new FormalReview.DifferenceReport("integration-fixture", List.of());
                }
                @Override public Map<String, Object> compile(Document d, Snapshot s) { return Map.of(); }
                @Override public List<Group> exchangeGroups(Document d, Snapshot s, Map<String, Object> graph) { return List.of(); }
            };
        }
    }
}
