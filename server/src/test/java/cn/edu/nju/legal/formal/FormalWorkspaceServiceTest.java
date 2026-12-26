package cn.edu.nju.legal.formal;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceService.*;

/** Runs without the shared platform. The fake rules supply metrics, not production algorithms. */
public final class FormalWorkspaceServiceTest {
    static final Instant NOW = Instant.parse("2026-10-20T01:00:00Z");
    static final Instant DEADLINE = NOW.plusSeconds(60);
    static final List<Element> CUT = List.of(new Element("e1", 1, 0, 5, null, null),
            new Element("e2", 2, 5, 10, null, null));
    static final List<Element> ELEMENT = List.of(new Element("e1", 1, 0, 5, "SF", null),
            new Element("e2", 2, 5, 10, "SM", null));
    static final List<Relation> RELATION = List.of(new Relation("r1", "S", List.of(new Ref("proposition", "e1"),new Ref("proposition", "e2"))));

    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        fails("FORBIDDEN", () -> f.api.workspace("G", "U2", "A1"));
        fails("FORBIDDEN", () -> f.api.review("G", "OTHER", "I1", Phase.CUT));
        fails("INVALID_STATE", () -> f.api.submit("G", "U1", "A1", new SubmitInput(1, "early")));
        WorkspaceView old = f.api.workspace("G", "U1", "A1");
        long rev = f.save("A1", CUT, List.of());
        fails("VERSION_CONFLICT", () -> f.api.save("G", "U1", "A1", new SaveInput(0, old.phaseContext(), "stale", f.snapshot("A1", CUT, List.of()), Map.of())));
        f.api.submitPhase("G", "U1", "A1", new PhaseInput(Phase.CUT, rev, "cut-a1"));
        eq(Progress.IN_PROGRESS, f.db.task.items().get(0).assignments().get(0).progress());
        eq(false, f.api.review("G", "C", "I1", Phase.CUT).ready());
        f.phase("A2", Phase.CUT, CUT);
        ReviewView cut = f.api.review("G", "C", "I1", Phase.CUT);
        fails("VERSION_CONFLICT", () -> f.api.decide("G", "C", "I1", new DecisionInput(Phase.CUT, cut.round().roundNo(), 1,
                Decision.PASS, null, f.snapshot("I1", CUT, List.of()), "old-review")));
        f.decide("I1", Phase.CUT, Decision.RETURN, CUT, "return");
        eq(2, f.api.review("G", "C", "I1", Phase.CUT).round().roundNo());
        fails("DRAFT_CHANGED", () -> f.api.save("G", "U1", "A1", new SaveInput(rev, old.phaseContext(), "old-phase", f.snapshot("A1", CUT, List.of()), Map.of())));
        f.phase("A1", Phase.CUT, CUT); f.phase("A2", Phase.CUT, CUT);
        f.decide("I1", Phase.CUT, Decision.PASS, CUT, "pass-cut");
        f.phase("A1", Phase.ELEMENT, ELEMENT); f.phase("A2", Phase.ELEMENT, ELEMENT);
        f.rules.percent = new BigDecimal("80");
        fails("INVALID_STATE", () -> f.decide("I1", Phase.ELEMENT, Decision.PASS, ELEMENT, "80"));
        f.rules.percent = new BigDecimal("81");
        f.decide("I1", Phase.ELEMENT, Decision.PASS, ELEMENT, "81");
        long finalRev = f.save("A1", ELEMENT, RELATION);
        f.rules.reject = true;
        fails("INVALID_ARGUMENT", () -> f.api.submit("G", "U1", "A1", new SubmitInput(finalRev, "final")));
        f.rules.reject = false;
        f.platform.failAudit = true;
        try {
            f.api.submit("G", "U1", "A1", new SubmitInput(finalRev, "final"));
            throw new AssertionError("expected audit rollback");
        } catch (IllegalStateException expected) { eq("audit failure", expected.getMessage()); }
        eq(Optional.empty(), f.db.submission("A1"));
        eq(0L, f.db.task.items().get(0).sourceSetRev());
        f.platform.failAudit = false;
        Result first = f.api.submit("G", "U1", "A1", new SubmitInput(finalRev, "final"));
        eq(Stage.ANNOTATING, first.receipt().stage()); eq(1L, f.db.task.items().get(0).sourceSetRev());
        eq(first.receipt(), f.api.submit("G", "U1", "A1", new SubmitInput(finalRev, "final")).receipt());
        fails("REQUEST_CONFLICT", () -> f.api.submit("G", "U1", "A1", new SubmitInput(finalRev + 1, "final")));
        fails("ALREADY_SUBMITTED", () -> f.api.submit("G", "U1", "A1", new SubmitInput(finalRev, "new")));
        f.finish("A2");
        eq(Stage.ANNOTATING, f.db.task.stage());
        f.rules.percent = BigDecimal.TEN;
        f.phase("B1", Phase.CUT, CUT); f.phase("B2", Phase.CUT, CUT);
        f.decide("I2", Phase.CUT, Decision.PASS, CUT, "cut-i2");
        f.phase("B1", Phase.ELEMENT, ELEMENT); f.phase("B2", Phase.ELEMENT, ELEMENT);
        f.rules.percent = BigDecimal.valueOf(81);
        f.decide("I2", Phase.ELEMENT, Decision.PASS, ELEMENT, "element-i2");
        long b1 = f.save("B1", ELEMENT, RELATION);
        long b2 = f.save("B2", ELEMENT, RELATION);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> f.api.submit("G", "U1", "B1", new SubmitInput(b1, "final-B1")));
            var two = pool.submit(() -> f.api.submit("G", "U2", "B2", new SubmitInput(b2, "final-B2")));
            eq(Set.of(Stage.ANNOTATING, Stage.REVIEWING), Set.of(one.get().receipt().stage(), two.get().receipt().stage()));
        } finally { pool.shutdownNow(); }
        eq(Stage.REVIEWING, f.db.task.stage());
        eq(List.of("VIEW"), f.api.workspace("G", "U1", "A1").allowedActions());
        var late = f.service(Clock.fixed(DEADLINE, ZoneOffset.UTC));
        eq(first.receipt(), late.submit("G", "U1", "A1", new SubmitInput(finalRev, "final")).receipt());
        Fixture g = new Fixture();
        fails("EXPIRED", () -> g.service(Clock.fixed(DEADLINE, ZoneOffset.UTC)).save("G", "U1", "A1",
                new SaveInput(0, g.api.workspace("G", "U1", "A1").phaseContext(), "late", g.snapshot("A1", CUT, List.of()), Map.of())));
        g.phase("A1", Phase.CUT, CUT);
        Item item = g.db.task.items().get(0);
        g.db.task = g.db.task.withItem(item.withAssignments(List.of(item.assignments().get(0),
                item.assignments().get(1).deactivate(), new Assignment("A3", "U3", null, true, Progress.NOT_STARTED, "A2")), true));
        eq(2, g.api.review("G", "C", "I1", Phase.CUT).round().roundNo());
        eq(List.of(), g.api.review("G", "C", "I1", Phase.CUT).candidates());
        fails("FORBIDDEN", () -> g.api.workspace("G", "U2", "A2"));
        System.out.println("PASS: workspace authorization, draft versions, phase return/approval, threshold, immutable submission, rollback, task-wide readiness, replay, cutoff and replacement");
    }

    static final class Fixture {
        final Memory db = new Memory();
        final Platform platform = new Platform();
        final Rules rules = new Rules();
        final FormalWorkspaceService api = service(Clock.fixed(NOW, ZoneOffset.UTC));
        int requests;
        Fixture() {
            db.task = new FormalTask("T","G","demo","v1.2",DEADLINE,Stage.ANNOTATING,"M",NOW,List.of("C"),
                    List.of(item("I1","A"),item("I2","B")));
        }
        FormalWorkspaceService service(Clock clock) { return new FormalWorkspaceService(db, db, platform, rules, clock); }
        Item item(String id, String prefix) {
            return new Item(id,"D"+id,null,"C",0,false,List.of(
                    new Assignment(prefix+"1","U1",null,true,Progress.NOT_STARTED,null),
                    new Assignment(prefix+"2","U2",null,true,Progress.NOT_STARTED,null)));
        }
        String user(String a) { return "U"+a.charAt(1); }
        Snapshot snapshot(String scope,List<Element> elements,List<Relation> relations) {
            return new Snapshot(scope, scope.startsWith("A") || scope.equals("I1") ? "DI1" : "DI2", "v1.2",elements,relations);
        }
        long save(String id,List<Element> e,List<Relation> r) {
            WorkspaceView v = api.workspace("G",user(id),id);
            return api.save("G",user(id),id,new SaveInput(v.draftRev(),v.phaseContext(),"save"+(++requests),
                    snapshot(id,e,r), Map.of())).receipt().draftRev();
        }
        void phase(String id,Phase p,List<Element> e) {
            api.submitPhase("G",user(id),id,new PhaseInput(p,save(id,e,List.of()),"phase"+(++requests)));
        }
        void decide(String item,Phase p,Decision decision,List<Element> e,String request) {
            Round r = api.review("G","C",item,p).round();
            api.decide("G","C",item,new DecisionInput(p,r.roundNo(),r.phaseSourceRev(),decision,"reason",snapshot(item,e,List.of()),request));
        }
        void finish(String id) { api.submit("G",user(id),id,new SubmitInput(save(id,ELEMENT,RELATION),"final-"+id)); }
    }

    static final class Platform implements FormalPlatformAccess {
        boolean failAudit;
        String disabledActor;
        String failAction;
        final Set<String> dualRoleCurators = new HashSet<>();
        final List<MembershipLock> membershipLocks = Collections.synchronizedList(new ArrayList<>());
        public void lockMembershipScope(String team, MembershipLock mode) { membershipLocks.add(mode); }
        public Set<Role> roles(String team,String actor) {
            if (Objects.equals(disabledActor,actor)) return Set.of();
            if ("G2".equals(team) && "M2".equals(actor)) return Set.of(Role.ADMIN);
            if (!"G".equals(team)) return Set.of();
            if (actor.equals("M")) return Set.of(Role.ADMIN);
            if (dualRoleCurators.contains(actor)) return Set.of(Role.CURATOR, Role.ANNOTATOR);
            return actor.equals("C") || actor.equals("OTHER") ? Set.of(Role.CURATOR) : Set.of(Role.ANNOTATOR);
        }
        public Optional<Revision> revision(String team,String id) { return Optional.of(new Revision(id,id,true,false,"document-"+id)); }
        public boolean guideAvailable(String team,String version) { return true; }
        public void audit(String actor,String team,String object,String action,Instant at) {
            if (failAudit || Objects.equals(failAction,action)) throw new IllegalStateException("audit failure");
        }
    }

    static final class Rules implements FormalAnnotationAccess {
        BigDecimal percent = BigDecimal.TEN;
        boolean reject;
        FormalReview.DifferenceReport report;
        final Map<String, Document> documents = new HashMap<>();
        public Optional<Document> document(String team,String revision) { return Optional.ofNullable(documents.getOrDefault(revision,new Document(revision,"甲已交货。乙应付款。",new Range(0,10)))); }
        public List<Issue> validate(Document d,Snapshot s,Phase p,boolean complete) {
            return reject ? List.of(new Issue("r1","kind","INVALID")) : List.of();
        }
        public Metric compare(Document d,Phase phase,String guide,List<Snapshot> candidates) { return new Metric("test",percent); }
        public FormalReview.DifferenceReport differences(Document d,List<Submission> candidates) {
            return report == null ? new FormalReview.DifferenceReport("test", List.of()) : report;
        }
        public Map<String,Object> compile(Document d,Snapshot s) { return Map.of("nodes",s.elements().size()); }
        public List<Group> exchangeGroups(Document d,Snapshot s,Map<String,Object> graph) {
            return s.relations().stream().filter(r -> r.kind().equals("I") || r.kind().equals("J"))
                    .map(r -> new Group(r.relationId(),r.kind(),r.args())).toList();
        }
    }

    static final class Memory implements FormalTaskStore, FormalWorkspaceStore {
        FormalTask task;
        Map<String,Draft> drafts = new HashMap<>();
        Map<String,Round> rounds = new HashMap<>();
        Map<String,PhaseSubmission> phases = new HashMap<>();
        Map<String,Submission> submissions = new HashMap<>();
        Map<ReceiptKey,StoredReceipt> receipts = new HashMap<>();
        List<CuratorHandoff> handoffs = new ArrayList<>();
        public synchronized <T> T transaction(Supplier<T> work) {
            FormalTask old = task; var d = new HashMap<>(drafts); var r = new HashMap<>(rounds);
            var p = new HashMap<>(phases); var s = new HashMap<>(submissions); var k = new HashMap<>(receipts);
            var h = new ArrayList<>(handoffs);
            try { return work.get(); }
            catch (RuntimeException ex) { task=old;drafts=d;rounds=r;phases=p;submissions=s;receipts=k;handoffs=h;throw ex; }
        }
        public List<FormalTask> findByTeam(String team) { return task.teamId().equals(team) ? List.of(task) : List.of(); }
        public List<String> findHandoffTaskIds(HandoffScope scope) {
            return FormalTaskServiceTest.handoffTaskIds(findByTeam(scope.teamId()), scope);
        }
        public Optional<String> findTaskIdByItem(String team,String id) { return findByTeam(team).stream().filter(t->t.items().stream().anyMatch(i->i.id().equals(id))).map(FormalTask::id).findFirst(); }
        public Optional<String> findTaskIdByAssignment(String team,String id) { return findByTeam(team).stream().filter(t->t.items().stream().flatMap(i->i.assignments().stream()).anyMatch(a->a.id().equals(id))).map(FormalTask::id).findFirst(); }
        public Optional<FormalTask> lockTask(String team,String id) { return findByTeam(team).stream().filter(t->t.id().equals(id)).findFirst(); }
        public void insert(FormalTask t) { task=t; }
        public void update(FormalTask before,FormalTask after) { eq(task,before);task=after; }
        public void recordCuratorHandoff(CuratorHandoff handoff) { handoffs.add(handoff); }
        public Optional<FormalTaskStore.Receipt> lockRequest(RequestKey key,String f) { throw new UnsupportedOperationException(); }
        public void completeRequest(RequestKey key,String f,FormalTask response) { throw new UnsupportedOperationException(); }
        public Optional<Draft> draft(String id) { return Optional.ofNullable(drafts.get(id)); }
        public void insertDraft(Draft d) { eq(null,drafts.put(d.assignmentId(),d)); }
        public void updateDraft(long rev,Draft d) { eq(rev,drafts.get(d.assignmentId()).rev());drafts.put(d.assignmentId(),d); }
        public Optional<Round> latestRound(String item,Phase phase) { return rounds.values().stream().filter(r->r.taskItemId().equals(item)&&r.phase()==phase).max(Comparator.comparing(Round::roundNo)); }
        public List<Round> rounds(String item,Phase phase) { return rounds.values().stream().filter(r->r.taskItemId().equals(item)&&r.phase()==phase).sorted(Comparator.comparing(Round::roundNo).reversed()).toList(); }
        public void insertRound(Round r) { eq(null,rounds.put(r.id(),r)); }
        public void updateRound(Round before,Round after) { eq(before,rounds.put(after.id(),after)); }
        public List<PhaseSubmission> phaseSubmissions(String round) { return phases.values().stream().filter(p->p.roundId().equals(round)).toList(); }
        public void insertPhaseSubmission(PhaseSubmission p) { eq(null,phases.put(p.id(),p)); }
        public Optional<Submission> submission(String id) { return Optional.ofNullable(submissions.get(id)); }
        public void insertSubmission(Submission s) { eq(null,submissions.put(s.assignmentId(),s)); }
        public Optional<StoredReceipt> lockRequest(ReceiptKey key,String f) { return Optional.ofNullable(receipts.get(key)); }
        public void completeRequest(ReceiptKey key,String f,FormalWorkspace.Receipt r) { receipts.put(key,new StoredReceipt(f,r)); }
    }
    static void eq(Object expected,Object actual) { if (!Objects.equals(expected,actual)) throw new AssertionError("Expected "+expected+", got "+actual); }
    static void fails(String code,Runnable action) {
        try { action.run(); throw new AssertionError("Expected "+code); }
        catch (FormalProblem e) { eq(code,e.code()); }
    }
}
