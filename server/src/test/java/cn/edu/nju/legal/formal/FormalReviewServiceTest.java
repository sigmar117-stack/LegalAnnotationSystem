package cn.edu.nju.legal.formal;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalReview.*;
import static cn.edu.nju.legal.formal.FormalReviewService.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.*;
import cn.edu.nju.legal.formal.FormalWorkspace.*;

/** Uses real stage-two submission paths and an atomic in-memory substitute for the shared database. */
public final class FormalReviewServiceTest {
    static final List<Relation> NESTED = List.of(RELATION.get(0),
            new Relation("r2", "S", List.of(new Ref("relation", "r1"), new Ref("proposition", "e2"))));
    static final List<Element> TARGET_ELEMENTS = List.of(
            new Element("t1", 1, 0, 5, "SF", null), new Element("t2", 2, 5, 10, "SM", null));
    static final List<Relation> TARGET_RELATIONS = List.of(
            new Relation("tr1", "S", List.of(new Ref("proposition", "t1"), new Ref("proposition", "t2"))),
            new Relation("tr2", "S", List.of(new Ref("relation", "tr1"), new Ref("proposition", "t2"))));

    public static void main(String[] args) throws Exception {
        ReviewFixture f = new ReviewFixture();
        f.submitItem("A", "I1");
        fails("INVALID_STATE", () -> f.api.candidates("G", "C", "I1"));
        fails("INVALID_STATE", () -> f.api.workspace("G", "C", "I1"));
        fails("FORBIDDEN", () -> f.api.candidates("G", "OTHER", "I1"));
        f.submitItem("B", "I2");
        eq(Stage.REVIEWING, f.base.db.task.stage());
        // A second assigned curator may edit, but the item owner alone may finalize.
        FormalTask t = f.base.db.task;
        f.base.db.task = new FormalTask(t.id(), t.teamId(), t.name(), t.guideVersion(), t.deadline(), t.stage(),
                t.createdBy(), t.createdAt(), List.of("C", "OTHER"), t.items());
        fails("FORBIDDEN", () -> f.api.candidates("other-team", "C", "I1"));
        fails("FORBIDDEN", () -> f.api.candidates("G", "U1", "I1"));
        Submission original = f.base.db.submission("A1").orElseThrow();
        Snapshot unrelated = new Snapshot("X1", original.revisionId(), original.guideVersion(), ELEMENT, NESTED);
        f.base.db.insertSubmission(new Submission("same-revision-other-task", "X1", "other-request", 1,
                original.revisionId(), original.guideVersion(), "other-element", unrelated, Map.of(), Map.of(), NOW, Stage.REVIEWING));
        CandidateView a = f.api.candidates("G", "C", "I1");
        eq(2, a.candidates().size()); eq(2L, a.sourceSetRev());
        eq("test", a.differenceReport().ruleVersion());
        var difference = new Difference("diff-1", DifferenceKind.RELATION_DIRECTION, new Range(0,10),
                a.candidates().stream().map(c -> new CandidateRef(c.submission().id(), "r1")).toList(), "方向差异");
        f.base.rules.report = new DifferenceReport("test-v1", List.of(difference));
        eq(List.of(difference), f.api.candidates("G", "C", "I1").differenceReport().differences());
        Snapshot draft = f.target("I1");
        List<SourceInput> correct = f.sources(a);
        Snapshot manual = new Snapshot("I1", "DI1", "v1.2", List.of(TARGET_ELEMENTS.get(0)), List.of());
        expectIssue("MANUAL_REASON_REQUIRED", () -> FormalReviewSources.validate(manual,
                List.of(new SourceInput("t1", null, null, SourceDecision.MANUAL, null)), a.candidates()));
        FormalReviewSources.validate(manual, List.of(new SourceInput("t1", null, null, SourceDecision.MANUAL, "根据原文补标")), a.candidates());
        expectIssue("REANNOTATION_REASON_REQUIRED", () -> FormalReviewSources.validate(manual,
                List.of(new SourceInput("t1", a.candidates().get(0).submission().id(), "e1", SourceDecision.REANNOTATE, null)), a.candidates()));
        List<SourceInput> missing = correct.stream().filter(s -> !(s.targetId().equals("t2") &&
                s.sourceSubmissionId().equals(a.candidates().get(1).submission().id()))).toList();
        expectIssue("SOURCE_ENDPOINT_MAPPING_REQUIRED", () -> f.save("C", "I1", 0, a.sourceSetRev(), draft, missing, "missing"));
        List<SourceInput> foreign = new ArrayList<>(correct);
        var source = foreign.get(0);
        foreign.set(0, new SourceInput(source.targetId(), "same-revision-other-task",
                source.sourceEntryId(), source.decision(), null));
        expectIssue("SOURCE_NOT_IN_CURRENT_CANDIDATES", () -> f.save("C", "I1", 0, a.sourceSetRev(), draft, foreign, "foreign"));
        var first = f.save("C", "I1", 0, a.sourceSetRev(), draft, correct, "save-a");
        eq(1L, first.receipt().reviewRev());
        eq(first.receipt(), f.save("C", "I1", 0, a.sourceSetRev(), draft, correct, "save-a").receipt());
        fails("REQUEST_CONFLICT", () -> f.save("C", "I1", 1, a.sourceSetRev(), draft, correct, "save-a"));
        fails("DRAFT_CHANGED", () -> f.save("OTHER", "I1", 0, a.sourceSetRev(), draft, correct, "stale-edit"));
        var second = f.save("OTHER", "I1", 1, a.sourceSetRev(), draft, correct, "second-edit");
        eq(2L, second.receipt().reviewRev());
        eq(2, f.memory.drafts.get("I1").size());
        eq(1L, f.memory.drafts.get("I1").get(0).rev());
        eq("C", f.api.workspace("G", "OTHER", "I1").sources().get(0).actorId());
        fails("FORBIDDEN", () -> f.api.finalizeItem("G", "OTHER", "I1", new FinalInput(2, a.sourceSetRev(), "not-owner")));
        fails("DRAFT_CHANGED", () -> f.api.finalizeItem("G", "C", "I1", new FinalInput(1, a.sourceSetRev(), "stale-final")));
        var general = f.api.dispute("G", "OTHER", "I1", new DisputeInput(a.sourceSetRev(), "diff-1", DisputeKind.GENERAL,
                List.of(new Opinion("U1", "复核边界")), "general"));
        eq(DisputeStatus.OPEN, general.receipt().disputeStatus());
        f.base.rules.report = null;
        f.api.resolve("G", "OTHER", "I1", general.receipt().objectId(), new ResolutionInput(a.sourceSetRev(),
                "协商采用", null, "核对原文", "resolve-general"));
        var core = f.api.dispute("G", "C", "I1", new DisputeInput(a.sourceSetRev(), "tr2", DisputeKind.CORE,
                List.of(new Opinion("U1", "存在核心概念分歧"), new Opinion("U2", "需要专家裁决")), "core"));
        fails("INVALID_STATE", () -> f.api.finalizeItem("G", "C", "I1", new FinalInput(2, a.sourceSetRev(), "blocked")));
        fails("INVALID_ARGUMENT", () -> f.api.resolve("G", "C", "I1", core.receipt().objectId(),
                new ResolutionInput(a.sourceSetRev(), "采用", null, "专家理由", "no-expert")));
        f.api.resolve("G", "C", "I1", core.receipt().objectId(),
                new ResolutionInput(a.sourceSetRev(), "采用", "expert-1", "疑难问题说明", "expert"));
        f.base.rules.reject = true;
        fails("INVALID_ARGUMENT", () -> f.api.finalizeItem("G", "C", "I1", new FinalInput(2, a.sourceSetRev(), "rule-fail")));
        f.base.rules.reject = false;
        f.base.platform.failAudit = true;
        try {
            f.api.finalizeItem("G", "C", "I1", new FinalInput(2, a.sourceSetRev(), "final-a"));
            throw new AssertionError("Expected rollback");
        } catch (IllegalStateException expected) { eq("audit failure", expected.getMessage()); }
        eq(Optional.empty(), f.memory.finalRecord("I1"));
        eq(false, f.base.db.task.items().get(0).finalized());
        f.base.platform.failAudit = false;
        var finalA = f.api.finalizeItem("G", "C", "I1", new FinalInput(2, a.sourceSetRev(), "final-a"));
        eq(Stage.REVIEWING, finalA.receipt().stage());
        eq(finalA.receipt(), f.api.finalizeItem("G", "C", "I1", new FinalInput(2, a.sourceSetRev(), "final-a")).receipt());
        FinalRecord frozenA = f.memory.finalRecord("I1").orElseThrow();
        eq(correct.size(), frozenA.sources().size());
        eq(2, frozenA.disputes().size());
        eq("v1.2", frozenA.disputes().stream().filter(d -> d.kind() == DisputeKind.CORE).findFirst().orElseThrow().resolution().guideVersion());
        fails("INVALID_STATE", () -> f.save("C", "I1", 2, a.sourceSetRev(), draft, correct, "after-final"));

        CandidateView b = f.api.candidates("G", "C", "I2");
        List<SourceInput> originalB = f.sources(b);
        f.save("C", "I2", 0, b.sourceSetRev(), f.target("I2"), originalB, "save-b");
        FormalTaskService tasks = new FormalTaskService(f.memory, f.base.platform, Clock.fixed(NOW, ZoneOffset.UTC));
        var replacement = tasks.adjust("G", "M", "I2", new FormalTaskService.AdjustInput(
                List.of(new FormalTaskService.AddAssignment("U3", null)), List.of("B2"), List.of(), "reassign-b")).task();
        eq(Stage.ANNOTATING, replacement.stage());
        eq(true, replacement.items().get(0).finalized());
        eq(true, f.base.db.submission("B2").isPresent());
        eq(List.of("VIEW"), f.api.workspace("G", "C", "I1").allowedActions());
        eq(frozenA, f.api.workspace("G", "C", "I1").finalRecord());
        fails("INVALID_STATE", () -> f.api.finalizeItem("G", "C", "I2", new FinalInput(1, b.sourceSetRev(), "not-ready")));
        String newAssignment = replacement.items().get(1).activeAssignments().stream()
                .filter(x -> x.userId().equals("U3")).findFirst().orElseThrow().id();
        f.submitReplacement(newAssignment);
        CandidateView updated = f.api.candidates("G", "C", "I2");
        eq(Stage.REVIEWING, f.base.db.task.stage());
        eq(List.of("U1", "U3"), updated.candidates().stream().map(Candidate::userId).sorted().toList());
        fails("SOURCE_CHANGED", () -> f.api.finalizeItem("G", "C", "I2", new FinalInput(1, b.sourceSetRev(), "old-source")));
        fails("SOURCE_CHANGED", () -> f.api.finalizeItem("G", "C", "I2", new FinalInput(1, updated.sourceSetRev(), "old-draft-source")));
        expectIssue("SOURCE_NOT_IN_CURRENT_CANDIDATES", () -> f.save("C", "I2", 1, updated.sourceSetRev(), f.target("I2"), originalB, "bad-rebase"));
        f.save("C", "I2", 1, updated.sourceSetRev(), f.target("I2"), f.sources(updated), "rebase");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> f.api.finalizeItem("G", "C", "I2", new FinalInput(2, updated.sourceSetRev(), "final-b")));
            var two = pool.submit(() -> f.api.finalizeItem("G", "C", "I2", new FinalInput(2, updated.sourceSetRev(), "final-b")));
            var r1 = one.get(); var r2 = two.get();
            eq(r1.receipt(), r2.receipt()); eq(true, r1.replayed() != r2.replayed());
        } finally { pool.shutdownNow(); }
        eq(Stage.OUTPUT, f.base.db.task.stage());
        eq(2, f.memory.finals.size());
        eq(frozenA, f.memory.finalRecord("I1").orElseThrow());
        eq(2, f.memory.finalRecord("I2").orElseThrow().candidateSubmissionIds().size());
        fails("INVALID_STATE", () -> f.api.finalizeItem("G", "C", "I2", new FinalInput(2, updated.sourceSetRev(), "new-final")));
        System.out.println("PASS: review gating, candidate isolation, nested source mapping, revision conflicts, disputes/expert resolution, rollback, reassignment, final lock, concurrent replay and task OUTPUT");
    }

    static final class ReviewFixture {
        final Fixture base = new Fixture();
        final ReviewMemory memory = new ReviewMemory(base.db);
        final FormalReviewService api = new FormalReviewService(memory, base.db, memory, base.platform, base.rules,
                Clock.fixed(NOW, ZoneOffset.UTC));
        void submitItem(String prefix, String item) {
            base.rules.percent = BigDecimal.TEN;
            base.phase(prefix+"1", Phase.CUT, CUT); base.phase(prefix+"2", Phase.CUT, CUT);
            base.decide(item, Phase.CUT, Decision.PASS, CUT, "cut-"+item);
            base.rules.percent = BigDecimal.valueOf(81);
            base.phase(prefix+"1", Phase.ELEMENT, ELEMENT); base.phase(prefix+"2", Phase.ELEMENT, ELEMENT);
            base.decide(item, Phase.ELEMENT, Decision.PASS, ELEMENT, "element-"+item);
            for (String id : List.of(prefix+"1", prefix+"2")) {
                long rev = base.save(id, ELEMENT, NESTED);
                base.api.submit("G", base.user(id), id, new FormalWorkspaceService.SubmitInput(rev, "submit-"+id));
            }
        }
        void submitReplacement(String id) {
            var view = base.api.workspace("G", "U3", id);
            Snapshot snapshot = new Snapshot(id, "DI2", "v1.2", ELEMENT, NESTED);
            var saved = base.api.save("G", "U3", id, new FormalWorkspaceService.SaveInput(view.draftRev(),
                    view.phaseContext(), "replacement-save", snapshot, Map.of()));
            base.api.submit("G", "U3", id, new FormalWorkspaceService.SubmitInput(saved.receipt().draftRev(), "replacement-submit"));
        }
        Snapshot target(String item) {
            return new Snapshot(item, "D"+item, "v1.2", TARGET_ELEMENTS, TARGET_RELATIONS);
        }
        List<SourceInput> sources(CandidateView view) {
            String first = view.candidates().get(0).submission().id(), second = view.candidates().get(1).submission().id();
            return List.of(adopt("t1", first, "e1"), adopt("t2", first, "e2"),
                    adopt("t1", second, "e1"), adopt("t2", second, "e2"),
                    adopt("tr1", second, "r1"), adopt("tr2", second, "r2"));
        }
        Result save(String actor, String item, long rev, long source, Snapshot snapshot, List<SourceInput> refs, String request) {
            return api.save("G", actor, item, new SaveInput(rev, source, request, snapshot, refs, Map.of()));
        }
    }

    static SourceInput adopt(String target, String submission, String entry) {
        return new SourceInput(target, submission, entry, SourceDecision.ADOPT, null);
    }
    static void expectIssue(String reason, Runnable action) {
        try { action.run(); throw new AssertionError("Expected " + reason); }
        catch (FormalProblem p) { eq("INVALID_ARGUMENT", p.code()); eq(reason, p.issues().get(0).reason()); }
    }

    static final class ReviewMemory implements FormalTaskStore, FormalReviewStore {
        final Memory db;
        Map<String, List<ReviewDraft>> drafts = new HashMap<>();
        Map<String, Dispute> disputes = new HashMap<>();
        Map<String, FinalRecord> finals = new HashMap<>();
        Map<ReceiptKey, FormalReview.StoredReceipt> receipts = new HashMap<>();
        Map<RequestKey, FormalTaskStore.Receipt> taskReceipts = new HashMap<>();
        ReviewMemory(Memory db) { this.db = db; }
        public <T> T transaction(Supplier<T> work) {
            return db.transaction(() -> {
                var d = new HashMap<>(drafts); var p = new HashMap<>(disputes); var f = new HashMap<>(finals);
                var r = new HashMap<>(receipts); var t = new HashMap<>(taskReceipts);
                try { return work.get(); }
                catch (RuntimeException ex) { drafts = d; disputes = p; finals = f; receipts = r; taskReceipts = t; throw ex; }
            });
        }
        public List<FormalTask> findByTeam(String t) { return db.findByTeam(t); }
        public List<String> findHandoffTaskIds(HandoffScope scope) { return db.findHandoffTaskIds(scope); }
        public Optional<String> findTaskIdByItem(String t, String i) { return db.findTaskIdByItem(t,i); }
        public Optional<String> findTaskIdByAssignment(String t, String a) { return db.findTaskIdByAssignment(t,a); }
        public Optional<FormalTask> lockTask(String t,String id) { return db.lockTask(t,id); }
        public void insert(FormalTask t) { db.insert(t); }
        public void update(FormalTask before, FormalTask after) { db.update(before,after); }
        public void recordCuratorHandoff(CuratorHandoff handoff) { db.recordCuratorHandoff(handoff); }
        public Optional<FormalTaskStore.Receipt> lockRequest(RequestKey key,String f) { return Optional.ofNullable(taskReceipts.get(key)); }
        public void completeRequest(RequestKey key,String f,FormalTask t) { taskReceipts.put(key,new FormalTaskStore.Receipt(f,t)); }
        public Optional<ReviewDraft> latestDraft(String i) {
            List<ReviewDraft> records = drafts.getOrDefault(i, List.of());
            return records.isEmpty() ? Optional.empty() : Optional.of(records.get(records.size() - 1));
        }
        public Optional<ReviewDraft> draftAt(String i, long rev) { return drafts.getOrDefault(i,List.of()).stream().filter(d->d.rev()==rev).findFirst(); }
        public List<ReviewDraft> draftHistory(String i) { return drafts.getOrDefault(i,List.of()).stream().sorted(Comparator.comparing(ReviewDraft::rev).reversed()).toList(); }
        public void insertDraft(ReviewDraft d) {
            List<ReviewDraft> history = new ArrayList<>(drafts.getOrDefault(d.taskItemId(), List.of()));
            eq(history.size() + 1L, d.rev());
            history.add(d);
            drafts.put(d.taskItemId(), List.copyOf(history));
        }
        public List<Dispute> disputes(String item) { return disputes.values().stream().filter(d -> d.taskItemId().equals(item)).toList(); }
        public void insertDispute(Dispute d) { eq(null,disputes.put(d.id(),d)); }
        public void resolveDispute(Dispute before, Dispute after) { eq(before,disputes.put(after.id(),after)); }
        public Optional<FinalRecord> finalRecord(String i) { return Optional.ofNullable(finals.get(i)); }
        public Optional<String> findItemByFinalId(String team,String id) {
            if (!db.task.teamId().equals(team)) return Optional.empty();
            return finals.values().stream().filter(f -> f.id().equals(id)).map(FinalRecord::taskItemId).findFirst();
        }
        public void insertFinal(FinalRecord f) { eq(null,finals.put(f.taskItemId(),f)); }
        public Optional<FormalReview.StoredReceipt> lockRequest(ReceiptKey key,String f) { return Optional.ofNullable(receipts.get(key)); }
        public void completeRequest(ReceiptKey key,String f,FormalReview.Receipt r) { receipts.put(key,new FormalReview.StoredReceipt(f,r)); }
    }
}
