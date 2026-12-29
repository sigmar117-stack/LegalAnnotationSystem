package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.document.DocumentService;
import cn.edu.nju.legal.formal.FormalTask;
import cn.edu.nju.legal.formal.FormalTaskService;
import cn.edu.nju.legal.formal.FormalTaskStore;
import cn.edu.nju.legal.formal.FormalWorkspaceService;
import cn.edu.nju.legal.team.TeamAccess;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@EnabledIfEnvironmentVariable(named = "LEGAL_FORMAL_TEST_DB_URL", matches = ".+")
class FormalPlatformIntegrationTests extends FormalPlatformTestSupport {
    @Autowired TeamAccess teamAccess;
    @Autowired FormalWorkspaceService workspace;
    @Autowired FormalTaskStore taskStore;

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
    void selectsUnfinishedDutiesByTeamAndRoleWithNoDuplicateTasks() {
        members.ensureMember(team, FIRST, "CURATOR", OWNER, Instant.now());
        var firstAndSecond = List.of(FIRST, SECOND);
        var otherAnnotators = List.of(SECOND, REPLACEMENT);
        var curatorOnly = List.of(CURATOR);
        var withCollaboratingCurator = List.of(CURATOR, FIRST);
        String annotationTask = createDraft(curatorOnly, List.of(item(revision, firstAndSecond))).id();
        String curationTask = createDraft(withCollaboratingCurator, List.of(item(revision, otherAnnotators))).id();
        String anotherRevision = insertDocument("第二篇合成理由", "乙。");
        String bothTask = createDraft(withCollaboratingCurator,
            List.of(item(revision, firstAndSecond), item(anotherRevision, firstAndSecond))).id();
        var inactive = startTask();
        replaceFirst(inactive);
        var completed = createDraft(withCollaboratingCurator, List.of(item(revision, firstAndSecond)));
        var partlyFinalized = createDraft(curatorOnly,
            List.of(item(revision, firstAndSecond), item(anotherRevision, otherAnnotators)));

        inTransaction(() -> {
            teamAccess.lockMembershipScope(team, false);
            // Seed historical task metadata with an active assignment on an already-finalized item.
            FormalTask done = taskStore.lockTask(team, completed.id()).orElseThrow();
            taskStore.update(done, done.withItem(done.items().get(0).finalizeItem()).withStage(FormalTask.Stage.OUTPUT));
            FormalTask partial = taskStore.lockTask(team, partlyFinalized.id()).orElseThrow();
            var finishedItem = partial.items().stream().filter(i -> i.revisionId().equals(revision)).findFirst().orElseThrow();
            taskStore.update(partial, partial.withItem(finishedItem.finalizeItem()).withStage(FormalTask.Stage.REVIEWING));

            var annotation = taskStore.findHandoffTaskIds(new FormalTaskStore.HandoffScope(team, FIRST, true, false));
            assertEquals(2, annotation.size());
            assertEquals(Set.of(annotationTask, bothTask), Set.copyOf(annotation));
            var curation = taskStore.findHandoffTaskIds(new FormalTaskStore.HandoffScope(team, FIRST, false, true));
            assertEquals(2, curation.size());
            assertEquals(Set.of(curationTask, bothTask), Set.copyOf(curation));
            var both = taskStore.findHandoffTaskIds(new FormalTaskStore.HandoffScope(team, FIRST, true, true));
            assertEquals(3, both.size());
            assertEquals(Set.of(annotationTask, curationTask, bothTask), Set.copyOf(both));
            return null;
        });
        inTransaction(() -> {
            teamAccess.lockMembershipScope("team-b", false);
            assertTrue(taskStore.findHandoffTaskIds(new FormalTaskStore.HandoffScope("team-b", FIRST, true, true)).isEmpty());
            return null;
        });
        assertConflict(revoke(FIRST));
    }

    @Test
    void revokingOneRoleDoesNotCheckDutiesOfTheRetainedRole() {
        startTask();
        members.ensureMember(team, FIRST, "CURATOR", OWNER, Instant.now());
        members.ensureMember(team, CURATOR, "ANNOTATOR", OWNER, Instant.now());

        assertStatus(200, perform(request(patch(teamPath() + "/members/" + FIRST + "/roles").cookie(ownerCookie),
            Map.of("roles", List.of("ANNOTATOR")))));
        assertStatus(200, perform(request(patch(teamPath() + "/members/" + CURATOR + "/roles").cookie(ownerCookie),
            Map.of("roles", List.of("CURATOR")))));
        assertEquals(0, roleCount(FIRST, "CURATOR"));
        assertEquals(0, roleCount(CURATOR, "ANNOTATOR"));
        assertConflict(revoke(FIRST));
        assertConflict(revoke(CURATOR));
        assertEquals(2, membershipAuditCount());
    }

    @Test
    void documentRemovalArchivesARevisionReferencedWhileWaitingForTheLock() throws Exception {
        String path = documentPath();
        var input = new FormalTaskService.CreateInput("冻结文书", GUIDE, Instant.now().plusSeconds(1800),
            CURATOR, List.of(CURATOR), List.of(item(revision, List.of(FIRST, SECOND))), id());
        var responses = race(() -> perform(request(post(teamPath() + "/tasks").cookie(ownerCookie), input)),
            () -> perform(delete(path).cookie(ownerCookie)));

        assertStatus(201, responses.first());
        assertStatus(200, responses.second());
        assertEquals("ARCHIVED", body(responses.second()).at("/data/status").asText());
        assertEquals("甲。", jdbc.queryForObject("SELECT text FROM document_revision WHERE id=?", String.class, revision));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM formal_task_item WHERE revision_id=?", Integer.class, revision));
    }

    @Test
    void concurrentDocumentRevisionReportsStaleVersion() throws Exception {
        String path = documentPath();
        var responses = race(() -> perform(request(put(path).cookie(ownerCookie), reviseTo("甲、乙。"))),
            () -> perform(request(put(path).cookie(ownerCookie), reviseTo("甲、丙。"))));

        assertStatus(200, responses.first());
        assertStatus(409, responses.second());
        assertEquals("VERSION_CONFLICT", body(responses.second()).path("code").asText());
        JsonNode current = body(perform(get(path).cookie(ownerCookie))).path("data");
        assertEquals("甲、乙。", current.path("text").asText());
        assertEquals(2, current.path("revisionNo").asInt());
    }

    @Test
    void documentRevisionRechecksTheRoleAfterConcurrentRevocation() throws Exception {
        members.ensureMember(team, FIRST, "ADMIN", OWNER, Instant.now());
        String path = documentPath();
        var responses = race(() -> perform(request(patch(teamPath() + "/members/" + FIRST + "/roles").cookie(ownerCookie),
                Map.of("roles", List.of("ANNOTATOR")))),
            () -> perform(request(put(path).cookie(annotatorCookie), reviseTo("甲、乙。"))));

        assertStatus(200, responses.first());
        assertStatus(403, responses.second());
        assertEquals(0, roleCount(FIRST, "ADMIN"));
        assertEquals(1, body(perform(get(path).cookie(ownerCookie))).at("/data/revisionNo").asInt());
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

    private FormalTask createDraft(List<String> curators, List<FormalTaskService.ItemInput> items) {
        var input = new FormalTaskService.CreateInput("候选任务验收", GUIDE, Instant.now().plusSeconds(1800),
            CURATOR, curators, items, id());
        return tasks.create(team, OWNER, input).task();
    }

    private static FormalTaskService.ItemInput item(String revisionId, List<String> annotators) {
        return new FormalTaskService.ItemInput(revisionId, null, null, annotators);
    }

    private String documentPath() {
        String id = jdbc.queryForObject("SELECT document_id FROM document_revision WHERE id=?", String.class, revision);
        return teamPath() + "/documents/" + id;
    }

    private DocumentService.Input reviseTo(String text) {
        return new DocumentService.Input(revision, null, "修订的合成裁判理由", "判决书", text, 0, text.length(), Map.of());
    }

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
        return new Snapshot(scope, revision, GUIDE, List.of(new Element("e1", code == null ? null : 1, 0, 2, code, null)), List.of());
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

    private MvcResult submit(Task task, long draft) {
        return perform(request(post(teamPath() + "/assignments/" + task.firstAssignment() + "/submissions")
            .cookie(annotatorCookie), new FormalWorkspaceService.SubmitInput(draft, id())));
    }

    private int submissionCount(Task task) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM formal_submission WHERE assignment_id=?",
            Integer.class, task.firstAssignment());
    }
}
