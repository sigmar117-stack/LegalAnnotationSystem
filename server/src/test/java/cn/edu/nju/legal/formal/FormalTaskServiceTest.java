package cn.edu.nju.legal.formal;

import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalTaskService.*;
import static cn.edu.nju.legal.formal.FormalPlatformAccess.Role.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** JDK-only acceptance harness until the shared Maven/JUnit setup is merged. */
public final class FormalTaskServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-20T01:00:00Z");
    private static final Instant DEADLINE = NOW.plusSeconds(3600);
    private final MemoryStore store = new MemoryStore();
    private final TestPlatform platform = new TestPlatform();
    private final AtomicInteger ids = new AtomicInteger();
    private final FormalTaskService service = new FormalTaskService(store, platform,
            Clock.fixed(NOW, ZoneOffset.UTC), () -> "id-" + ids.incrementAndGet());

    static FormalTaskService fixture() { return new FormalTaskServiceTest().service; }

    public static void main(String[] args) {
        run("F01 create and start complete task", FormalTaskServiceTest::createAndStart);
        run("F02 reject insufficient and duplicate annotators", FormalTaskServiceTest::invalidAssignments);
        run("F03 cross-team access and curator privilege", FormalTaskServiceTest::crossTeam);
        run("F04 only own active assignments visible", FormalTaskServiceTest::ownAssignments);
        run("F05 deadline inheritance", FormalTaskServiceTest::deadlinePriority);
        run("F17 reassign preserves historical submission and locked final", FormalTaskServiceTest::reassignAfterReview);
        run("deadline-only edit keeps source revision", FormalTaskServiceTest::deadlineOnly);
        run("request replay and conflict", FormalTaskServiceTest::idempotency);
        run("failed create and audit rollback", FormalTaskServiceTest::rollback);
        run("handoff query and inactive assignment", FormalTaskServiceTest::handoff);
        run("role or document changed before start", FormalTaskServiceTest::recheckAtStart);
        run("deadline at exact current time", FormalTaskServiceTest::expired);
        run("reassignment chain and duplicate addition", FormalTaskServiceTest::replacementChain);
        run("finalized item cannot be modified", FormalTaskServiceTest::finalizedItem);
        run("malformed task and adjustment requests", FormalTaskServiceTest::malformedInput);
        System.out.println("PASS: 15 formal task service scenarios (in-memory dependency substitutes)");
    }

    private static void run(String name, java.util.function.Consumer<FormalTaskServiceTest> test) {
        test.accept(new FormalTaskServiceTest());
        System.out.println("PASS " + name);
    }

    private CreateInput input(String requestId, List<String> secondAnnotators) {
        return new CreateInput("两篇独立标注", "v1.2", DEADLINE, "CUR1", List.of("CUR1"), List.of(
                new ItemInput("D1V1", null, null, List.of("U1", "U2")),
                new ItemInput("D2V1", null, "CUR1", secondAnnotators)), requestId);
    }

    private FormalTask create() { return service.create("G1", "M1", input("create-1", List.of("U1", "U3"))).task(); }
    private FormalTask started() { return service.start("G1", "M1", create().id(), "start-1").task(); }

    private void createAndStart() {
        FormalTask task = create();
        equal(Stage.DRAFT, task.stage());
        equal(2, task.items().size());
        equal("CUR1", task.items().get(0).finalCuratorId());
        equal(4L, task.items().stream().flatMap(i -> i.assignments().stream()).count());
        equal(0, service.assignments("G1", "U1", null).size());
        equal(Stage.ANNOTATING, service.start("G1", "M1", task.id(), "start-1").task().stage());
    }

    private void invalidAssignments() {
        FormalTask task = service.create("G1", "M1", input("single", List.of("U1"))).task();
        problem(422, "INVALID_ARGUMENT", () -> service.start("G1", "M1", task.id(), "start-single"));
        equal(Stage.DRAFT, store.tasks.get(task.id()).stage());
        problem(422, "INVALID_ARGUMENT", () -> service.create("G1", "M1", input("duplicate", List.of("U1", "U1"))));
        equal(1, store.tasks.size());
    }

    private void crossTeam() {
        FormalTask task = started();
        equal(0, service.tasks("G2", "M2", null).size());
        problem(403, "FORBIDDEN", () -> service.start("G2", "M2", task.id(), "foreign"));
        problem(403, "FORBIDDEN", () -> service.adjust("G2", "M2", task.items().get(0).id(), new AdjustInput(List.of(), List.of(), List.of(), "foreign")));
        problem(403, "FORBIDDEN", () -> service.create("G1", "CUR1", input("curator", List.of("U1", "U3"))));
        problem(401, "UNAUTHENTICATED", () -> service.tasks("G1", null, null));
    }

    private void ownAssignments() {
        FormalTask task = started();
        List<AssignmentView> own = service.assignments("G1", "U1", null);
        equal(2, own.size());
        equal(Set.of(task.items().get(0).assignments().get(0).id(), task.items().get(1).assignments().get(0).id()),
                new HashSet<>(own.stream().map(AssignmentView::assignmentId).toList()));
        check(service.tasks("G1", "U1", null).get(0).items().stream().allMatch(i -> i.assigned() == 1 && i.assignments().size() == 1 && i.assignments().get(0).userId().equals("U1")));
        equal(0, service.assignments("G2", "U2", null).size());
        problem(403, "FORBIDDEN", () -> service.assignments("G1", "M1", null));
    }

    private void deadlinePriority() {
        CreateInput original = input("deadline", List.of("U1", "U3"));
        Instant itemDeadline = NOW.plusSeconds(1800);
        Instant personalDeadline = NOW.plusSeconds(900);
        var withItemDeadline = new CreateInput(original.name(), original.guideVersion(), original.deadline(),
                original.defaultCuratorId(), original.curatorIds(), List.of(new ItemInput("D1V1", itemDeadline, null, List.of("U1", "U2")), original.items().get(1)), original.requestId());
        FormalTask draft = service.create("G1", "M1", withItemDeadline).task();
        FormalTask task = service.start("G1", "M1", draft.id(), "start").task();
        Item first = task.items().get(0);
        Assignment a1 = first.assignments().get(0);
        service.adjust("G1", "M1", first.id(), new AdjustInput(List.of(), List.of(), List.of(new DeadlineUpdate(a1.id(), personalDeadline)), "deadline-1"));
        List<AssignmentView> own = service.assignments("G1", "U1", null);
        equal(personalDeadline, own.get(0).effectiveDeadline());
        equal(DEADLINE, own.get(1).effectiveDeadline());
        equal(itemDeadline, service.assignments("G1", "U2", null).get(0).effectiveDeadline());
    }

    private void reassignAfterReview() {
        FormalTask task = markSubmitted(started(), true);
        Item second = task.items().get(1);
        Assignment old = second.assignments().get(1);
        FormalTask after = service.adjust("G1", "M1", second.id(),
                new AdjustInput(List.of(new AddAssignment("U4", null)), List.of(old.id()), List.of(), "replace")).task();
        equal(Stage.ANNOTATING, after.stage());
        check(after.items().get(0).finalized());
        Item changed = after.items().get(1);
        equal(1L, changed.sourceSetRev());
        check(!changed.assignments().get(1).active());
        equal(Progress.SUBMITTED, changed.assignments().get(1).progress());
        equal(2, changed.activeAssignments().size());
        equal(Progress.NOT_STARTED, changed.assignments().get(2).progress());
    }

    private void deadlineOnly() {
        FormalTask task = markSubmitted(started(), false);
        Item item = task.items().get(0);
        FormalTask changed = service.adjust("G1", "M1", item.id(), new AdjustInput(List.of(), List.of(),
                List.of(new DeadlineUpdate(item.assignments().get(0).id(), DEADLINE.plusSeconds(5))), "deadline")).task();
        equal(Stage.REVIEWING, changed.stage());
        equal(0L, changed.items().get(0).sourceSetRev());
    }

    private void idempotency() {
        CreateInput input = input("key", List.of("U1", "U3"));
        Mutation first = service.create("G1", "M1", input);
        Mutation replay = service.create("G1", "M1", input);
        check(!first.replayed() && replay.replayed());
        equal(first.task(), replay.task());
        equal(1, store.tasks.size());
        service.start("G1", "M1", first.task().id(), "s");
        equal(Stage.DRAFT, service.create("G1", "M1", input).task().stage());
        check(service.start("G1", "M1", first.task().id(), "s").replayed());
        problem(409, "REQUEST_CONFLICT", () -> service.create("G1", "M1", input("key", List.of("U2", "U3"))));
    }

    private void rollback() {
        platform.failAudit = true;
        try { create(); throw new AssertionError("expected audit failure"); }
        catch (IllegalStateException expected) { equal("audit unavailable", expected.getMessage()); }
        equal(0, store.tasks.size());
        equal(0, store.receipts.size());
        platform.failAudit = false;
        check(create().stage() == Stage.DRAFT);
    }

    private void handoff() {
        FormalTask task = started();
        Item item = task.items().get(0);
        equal(2, service.assignmentsRequiringHandoff("G1", "M1", "U1").size());
        service.adjust("G1", "M1", item.id(), new AdjustInput(List.of(), List.of(item.assignments().get(0).id()), List.of(), "remove"));
        equal(1, service.assignmentsRequiringHandoff("G1", "M1", "U1").size());
        equal(1, service.assignments("G1", "U1", null).size());
    }

    private void recheckAtStart() {
        FormalTask task = create();
        platform.disabledUser = "U2";
        problem(422, "INVALID_ARGUMENT", () -> service.start("G1", "M1", task.id(), "revoked"));
        platform.disabledUser = null;
        platform.archivedRevision = "D1V1";
        problem(422, "INVALID_ARGUMENT", () -> service.start("G1", "M1", task.id(), "archived"));
        equal(Stage.DRAFT, store.tasks.get(task.id()).stage());
    }

    private void expired() {
        CreateInput input = input("past", List.of("U1", "U3"));
        var invalid = new CreateInput(input.name(), input.guideVersion(), NOW, input.defaultCuratorId(), input.curatorIds(), input.items(), input.requestId());
        problem(422, "INVALID_ARGUMENT", () -> service.create("G1", "M1", invalid));
        FormalTask task = started();
        Item item = task.items().get(0);
        problem(422, "INVALID_ARGUMENT", () -> service.adjust("G1", "M1", item.id(), new AdjustInput(List.of(), List.of(),
                List.of(new DeadlineUpdate(item.assignments().get(0).id(), NOW)), "at-cutoff")));
    }

    private void replacementChain() {
        FormalTask task = started();
        Item item = task.items().get(0);
        String old = item.assignments().get(0).id();
        problem(422, "INVALID_ARGUMENT", () -> service.adjust("G1", "M1", item.id(), new AdjustInput(List.of(new AddAssignment("U1", null)), List.of(), List.of(), "duplicate")));
        Item changed = service.adjust("G1", "M1", item.id(), new AdjustInput(List.of(new AddAssignment("U1", null)), List.of(old), List.of(), "r1")).task().items().get(0);
        Assignment replacement = changed.activeAssignments().stream().filter(a -> a.userId().equals("U1")).findFirst().orElseThrow();
        equal(old, replacement.replacesAssignmentId());
        Item again = service.adjust("G1", "M1", item.id(), new AdjustInput(List.of(new AddAssignment("U1", null)), List.of(replacement.id()), List.of(), "r2")).task().items().get(0);
        equal(replacement.id(), again.activeAssignments().stream().filter(a -> a.userId().equals("U1")).findFirst().orElseThrow().replacesAssignmentId());
        equal(2, again.activeAssignments().size());
        equal(4, again.assignments().size());
    }

    private void finalizedItem() {
        FormalTask task = markSubmitted(started(), true);
        Item item = task.items().get(0);
        problem(409, "INVALID_STATE", () -> service.adjust("G1", "M1", item.id(), new AdjustInput(List.of(new AddAssignment("U4", null)), List.of(), List.of(), "locked")));
        equal(task, store.tasks.get(task.id()));
    }

    private void malformedInput() {
        CreateInput base = input("bad-curator", List.of("U1", "U3"));
        CreateInput invalid = new CreateInput(base.name(), base.guideVersion(), base.deadline(), null,
                base.curatorIds(), base.items(), base.requestId());
        problem(422, "INVALID_ARGUMENT", () -> service.create("G1", "M1", invalid));
        equal(0, store.tasks.size());
        FormalTask task = started();
        Item item = task.items().get(0);
        problem(422, "INVALID_ARGUMENT", () -> service.adjust("G1", "M1", item.id(),
                new AdjustInput(Arrays.asList((AddAssignment) null), List.of(), List.of(), "bad-add")));
        equal(task, store.tasks.get(task.id()));
    }

    private FormalTask markSubmitted(FormalTask task, boolean firstFinalized) {
        List<Item> updated = new ArrayList<>();
        for (Item item : task.items()) {
            List<Assignment> assignments = item.assignments().stream().map(a -> new Assignment(a.id(), a.userId(), a.deadline(), a.active(), Progress.SUBMITTED, a.replacesAssignmentId())).toList();
            updated.add(new Item(item.id(), item.revisionId(), item.deadline(), item.finalCuratorId(), item.sourceSetRev(), firstFinalized && updated.isEmpty(), assignments));
        }
        FormalTask reviewing = new FormalTask(task.id(), task.teamId(), task.name(), task.guideVersion(), task.deadline(), Stage.REVIEWING, task.createdBy(), task.createdAt(), task.curatorIds(), updated);
        store.tasks.put(task.id(), reviewing);
        return reviewing;
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError("condition failed"); }

    static List<String> handoffTaskIds(List<FormalTask> tasks, FormalTaskStore.HandoffScope scope) {
        return tasks.stream().filter(task -> (scope.annotation() && task.hasAnnotationHandoff(scope.memberId())) ||
                (scope.curation() && task.hasCuratorHandoff(scope.memberId()))).map(FormalTask::id).toList();
    }
    private static void equal(Object expected, Object actual) { if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual); }
    private static void problem(int status, String code, Runnable work) {
        try { work.run(); throw new AssertionError("expected " + code); }
        catch (FormalProblem p) { equal(status, p.status()); equal(code, p.code()); }
    }

    private static final class TestPlatform implements FormalPlatformAccess {
        String disabledUser;
        String archivedRevision;
        boolean failAudit;
        @Override public void lockMembershipScope(String team, MembershipLock mode) { }
        @Override public Set<Role> roles(String team, String user) {
            if (Objects.equals(user, disabledUser)) return Set.of();
            if (team.equals("G1")) {
                if (user.equals("M1")) return Set.of(ADMIN);
                if (user.equals("CUR1")) return Set.of(CURATOR);
                if (Set.of("U1", "U2", "U3", "U4").contains(user)) return Set.of(ANNOTATOR);
            }
            if (team.equals("G2")) {
                if (user.equals("M2")) return Set.of(ADMIN);
                if (user.equals("U2")) return Set.of(ANNOTATOR);
            }
            return Set.of();
        }
        @Override public Optional<Revision> revision(String team, String id) {
            if (team.equals("G1") && Set.of("D1V1", "D2V1").contains(id)) return Optional.of(new Revision(id, id.equals("D1V1") ? "示例文书A" : "示例文书B", true, id.equals(archivedRevision)));
            if (team.equals("G2") && id.equals("D3V1")) return Optional.of(new Revision(id, "示例文书A", true, false));
            return Optional.empty();
        }
        @Override public boolean guideAvailable(String team, String version) { return version.equals("v1.2"); }
        @Override public void audit(String actor, String team, String object, String action, Instant at) {
            if (failAudit) throw new IllegalStateException("audit unavailable");
        }
    }

    private static final class MemoryStore implements FormalTaskStore {
        final Map<String, FormalTask> tasks = new LinkedHashMap<>();
        final Map<RequestKey, Receipt> receipts = new HashMap<>();

        @Override public <T> T transaction(Supplier<T> work) {
            Map<String, FormalTask> oldTasks = new LinkedHashMap<>(tasks);
            Map<RequestKey, Receipt> oldReceipts = new HashMap<>(receipts);
            try { return work.get(); }
            catch (RuntimeException ex) { tasks.clear(); tasks.putAll(oldTasks); receipts.clear(); receipts.putAll(oldReceipts); throw ex; }
        }
        @Override public List<FormalTask> findByTeam(String team) { return tasks.values().stream().filter(t -> t.teamId().equals(team)).toList(); }
        @Override public List<String> findHandoffTaskIds(HandoffScope scope) {
            return handoffTaskIds(findByTeam(scope.teamId()), scope);
        }
        @Override public Optional<String> findTaskIdByItem(String team, String itemId) { return findByTeam(team).stream().filter(t -> t.items().stream().anyMatch(i -> i.id().equals(itemId))).map(FormalTask::id).findFirst(); }
        @Override public Optional<String> findTaskIdByAssignment(String team, String assignmentId) { return findByTeam(team).stream().filter(t -> t.items().stream().flatMap(i -> i.assignments().stream()).anyMatch(a -> a.id().equals(assignmentId))).map(FormalTask::id).findFirst(); }
        @Override public Optional<FormalTask> lockTask(String team, String taskId) { return Optional.ofNullable(tasks.get(taskId)).filter(t -> t.teamId().equals(team)); }
        @Override public void insert(FormalTask task) { tasks.put(task.id(), task); }
        @Override public void update(FormalTask before, FormalTask after) { equal(before, tasks.get(before.id())); tasks.put(after.id(), after); }
        @Override public void recordCuratorHandoff(CuratorHandoff handoff) { throw new UnsupportedOperationException(); }
        @Override public Optional<Receipt> lockRequest(RequestKey key, String fingerprint) { return Optional.ofNullable(receipts.get(key)); }
        @Override public void completeRequest(RequestKey key, String fingerprint, FormalTask response) { receipts.put(key, new Receipt(fingerprint, response)); }
    }
}
