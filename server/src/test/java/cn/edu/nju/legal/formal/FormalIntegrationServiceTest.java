package cn.edu.nju.legal.formal;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.*;
import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.*;
import static cn.edu.nju.legal.formal.FormalReviewServiceTest.*;

/** Regression scenarios for the six issues identified in the post-stage-four review. */
public final class FormalIntegrationServiceTest {
    public static void main(String[] args) {
        independentReview();
        fingerprintCompatibility();
        finalDiscoveryAndHandoff();
        System.out.println("PASS: R01–R06 final discovery, dual-role isolation, curator handoff, return feedback, typed/legacy receipts, dispute closure and history");
    }

    private static void independentReview() {
        Fixture f = new Fixture();
        Item first = f.db.task.items().get(0);
        f.db.task = f.db.task.withItem(first.withAssignments(List.of(
                new Assignment("A1", "C", null, true, Progress.NOT_STARTED, null),
                first.assignments().get(1)), false));
        f.platform.dualRoleCurators.add("C");
        f.phase("A2", Phase.CUT, CUT);
        var partial = f.api.review("G", "C", "I1", Phase.CUT);
        eq(false, partial.ready());
        eq(1, partial.submittedCount());
        eq(List.of(), partial.candidates());
        eq(null, partial.metric());
        eq(1, f.api.phaseHistory("G", "C", "I1", Phase.CUT).get(0).submittedCount());
        fails("FORBIDDEN", () -> f.api.review("G2", "M2", "I1", Phase.CUT));
        var view = f.api.workspace("G", "C", "A1");
        var saved = f.api.save("G", "C", "A1", new FormalWorkspaceService.SaveInput(view.draftRev(),
                view.phaseContext(), "own-cut", f.snapshot("A1", CUT, List.of()), Map.of()));
        f.api.submitPhase("G", "C", "A1", new FormalWorkspaceService.PhaseInput(Phase.CUT, saved.receipt().draftRev(), "own-submit"));
        eq(2, f.api.review("G", "C", "I1", Phase.CUT).candidates().size());
        f.decide("I1", Phase.CUT, Decision.RETURN, CUT, "returned");
        eq("reason", f.api.workspace("G", "C", "A1").returnReason());
        f.phase("A2", Phase.CUT, CUT);
        var second = f.api.workspace("G", "C", "A1");
        eq("reason", second.returnReason());
        eq(List.of(), f.api.review("G", "C", "I1", Phase.CUT).candidates());
        eq(2, f.api.phaseHistory("G", "C", "I1", Phase.CUT).size());
        var edited = f.api.save("G", "C", "A1", new FormalWorkspaceService.SaveInput(second.draftRev(),
                second.phaseContext(), "own-recut", second.snapshot(), Map.of()));
        f.api.submitPhase("G", "C", "A1", new FormalWorkspaceService.PhaseInput(Phase.CUT, edited.receipt().draftRev(), "own-resubmit"));
        f.decide("I1", Phase.CUT, Decision.PASS, CUT, "approved");
        eq(null, f.api.workspace("G", "C", "A1").returnReason());
    }

    private static void fingerprintCompatibility() {
        Fixture f = new Fixture();
        var old = f.api.workspace("G", "U1", "A1");
        Snapshot snapshot = f.snapshot("A1", CUT, List.of());
        var numeric = new FormalWorkspaceService.SaveInput(0, old.phaseContext(), "layout", snapshot, Map.of("x", 1));
        var string = new FormalWorkspaceService.SaveInput(0, old.phaseContext(), "layout", snapshot, Map.of("x", "1"));
        var saved = f.api.save("G", "U1", "A1", numeric);
        eq(saved.receipt(), f.api.save("G", "U1", "A1", numeric).receipt());
        fails("REQUEST_CONFLICT", () -> f.api.save("G", "U1", "A1", string));
        eq(false, FormalTaskService.fingerprint(Map.of("x", true)).equals(FormalTaskService.fingerprint(Map.of("x", "true"))));
        eq(FormalTaskService.fingerprint(Map.of("a", 1, "b", false)), FormalTaskService.fingerprint(Map.of("b", false, "a", 1.0)));
        ReceiptKey key = new ReceiptKey("G", "U1", "SAVE_DRAFT", "layout");
        f.db.receipts.put(key, new StoredReceipt(FormalTaskService.legacyFingerprint("A1", numeric), saved.receipt()));
        eq(true, f.api.save("G", "U1", "A1", numeric).replayed());
        fails("REQUEST_CONFLICT", () -> f.api.save("G", "U1", "A1", string));
        f.api.save("G", "U1", "A1", new FormalWorkspaceService.SaveInput(1, old.phaseContext(), "next", snapshot, Map.of("x", 2)));
        fails("REQUEST_CONFLICT", () -> f.api.save("G", "U1", "A1", numeric));
        eq(FormalTaskService.legacyFingerprint("I1", new FormalTaskService.AdjustInput(
                        List.of(new FormalTaskService.AddAssignment("U3", null)), List.of("A2"), List.of(), "old")),
                FormalTaskService.fingerprint("I1", new FormalTaskService.AdjustInput(
                        List.of(new FormalTaskService.AddAssignment("U3", null)), List.of("A2"), List.of(), "old")));
    }

    private static void finalDiscoveryAndHandoff() {
        ReviewFixture f = new ReviewFixture();
        FormalTaskService tasks = new FormalTaskService(f.memory, f.base.platform, Clock.fixed(NOW, ZoneOffset.UTC));
        eq(List.of("I1", "I2"), tasks.memberHandoff("G", "M", "C").curatorResponsibilities().get(0).finalItemIds());
        fails("INVALID_STATE", () -> tasks.requireMemberHandoffComplete("G", "M", "C", Set.of(FormalPlatformAccess.Role.CURATOR)));
        fails("INVALID_STATE", () -> tasks.requireMemberHandoffComplete("G", "C", "C", Set.of(FormalPlatformAccess.Role.CURATOR)));
        fails("FORBIDDEN", () -> tasks.requireMemberHandoffComplete("G", "U1", "C", Set.of(FormalPlatformAccess.Role.CURATOR)));
        tasks.requireMemberHandoffComplete("G", "M", "C", Set.of(FormalPlatformAccess.Role.ANNOTATOR));
        eq(true, f.base.platform.membershipLocks.contains(FormalPlatformAccess.MembershipLock.EXCLUSIVE));
        fails("FORBIDDEN", () -> tasks.memberHandoff("G", "U1", "C"));
        f.submitItem("A", "I1");
        f.submitItem("B", "I2");
        var a = f.api.candidates("G", "C", "I1");
        var numeric = new FormalReviewService.SaveInput(0, a.sourceSetRev(), "review-layout", f.target("I1"), f.sources(a), Map.of("x", 1));
        var altered = new FormalReviewService.SaveInput(0, a.sourceSetRev(), "review-layout", f.target("I1"), f.sources(a), Map.of("x", "1"));
        var draft = f.api.save("G", "C", "I1", numeric);
        fails("REQUEST_CONFLICT", () -> f.api.save("G", "C", "I1", altered));
        var reviewKey = new ReceiptKey("G", "C", "SAVE_REVIEW", "review-layout");
        f.memory.receipts.put(reviewKey, new FormalReview.StoredReceipt(FormalTaskService.legacyFingerprint("I1", numeric), draft.receipt()));
        eq(true, f.api.save("G", "C", "I1", numeric).replayed());
        fails("REQUEST_CONFLICT", () -> f.api.save("G", "C", "I1", altered));
        f.save("C", "I1", 1, a.sourceSetRev(), f.target("I1"), f.sources(a), "next-review");
        eq(true, f.api.save("G", "C", "I1", numeric).replayed()); // Historical immutable review draft still verifies.
        eq(2, f.api.history("G", "C", "I1").size());
        var general = f.api.dispute("G", "C", "I1", new FormalReviewService.DisputeInput(a.sourceSetRev(),
                "t1", FormalReview.DisputeKind.GENERAL, List.of(new FormalReview.Opinion("U1", "待协商")), "general"));
        var finalInput = new FormalReviewService.FinalInput(2, a.sourceSetRev(), "final-a");
        fails("INVALID_STATE", () -> f.api.finalizeItem("G", "C", "I1", finalInput));
        eq(false, f.api.workspace("G", "C", "I1").allowedActions().contains("FINALIZE"));
        f.api.resolve("G", "C", "I1", general.receipt().objectId(),
                new FormalReviewService.ResolutionInput(a.sourceSetRev(), "协商采用", null, "理由", "resolve-general"));
        var finalA = f.api.finalizeItem("G", "C", "I1", finalInput).receipt();
        var frozenA = f.memory.finalRecord("I1").orElseThrow();
        eq(1, f.api.finals("G", "M", null, 1, 10).total());
        eq(false, f.api.finalView("G", "M", finalA.objectId()).summary().exportable());
        eq(List.of("VIEW"), f.api.finalView("G", "U1", finalA.objectId()).allowedActions());
        fails("FORBIDDEN", () -> f.api.workspace("G", "M", "I1"));
        fails("FORBIDDEN", () -> f.api.finalView("G2", "M2", finalA.objectId()));
        var transfer = new FormalTaskService.CuratorHandoffInput("C", "OTHER", "职责交接", "transfer");
        f.base.platform.failAction = "CURATOR_HANDOFF";
        try {
            tasks.handoffCurator("G", "M", "T", transfer);
            throw new AssertionError("expected handoff rollback");
        } catch (IllegalStateException expected) { eq("audit failure", expected.getMessage()); }
        eq(List.of(), f.base.db.handoffs);
        eq("C", f.base.db.task.items().get(1).finalCuratorId());
        f.base.platform.failAction = null;
        fails("INVALID_ARGUMENT", () -> tasks.handoffCurator("G", "M", "T",
                new FormalTaskService.CuratorHandoffInput("C", "U1", "not curator", "invalid")));
        var transferred = tasks.handoffCurator("G", "M", "T", transfer);
        eq(List.of("OTHER"), transferred.task().curatorIds());
        eq("C", transferred.task().items().get(0).finalCuratorId());
        eq("OTHER", transferred.task().items().get(1).finalCuratorId());
        eq(List.of("I2"), f.base.db.handoffs.get(0).affectedItemIds());
        eq(transferred.task(), tasks.handoffCurator("G", "M", "T", transfer).task());
        eq(1, f.base.db.handoffs.size());
        tasks.requireMemberHandoffComplete("G", "M", "C", Set.of(FormalPlatformAccess.Role.CURATOR));
        tasks.requireMemberHandoffComplete("G", "C", "C", Set.of(FormalPlatformAccess.Role.CURATOR));
        eq(frozenA, f.memory.finalRecord("I1").orElseThrow());
        fails("FORBIDDEN", () -> f.api.candidates("G", "C", "I2"));
        eq(2, f.api.candidates("G", "OTHER", "I2").candidates().size());
        var replaced = tasks.adjust("G", "M", "I2", new FormalTaskService.AdjustInput(
                List.of(new FormalTaskService.AddAssignment("U3", null, "B2")), List.of("B2"), List.of(), "replace")).task();
        Assignment successor = replaced.items().get(1).activeAssignments().stream().filter(x -> x.userId().equals("U3")).findFirst().orElseThrow();
        eq("B2", successor.replacesAssignmentId());
        eq(Stage.ANNOTATING, replaced.stage());
        fails("INVALID_STATE", () -> f.api.submissionHistory("G", "OTHER", "I2"));
        f.submitReplacement(successor.id());
        eq(3, f.api.submissionHistory("G", "OTHER", "I2").size());
        eq(false, f.api.submissionHistory("G", "OTHER", "I2").stream().filter(h -> h.submission().assignmentId().equals("B2")).findFirst().orElseThrow().active());
        var b = f.api.candidates("G", "OTHER", "I2");
        f.save("OTHER", "I2", 0, b.sourceSetRev(), f.target("I2"), f.sources(b), "review-b");
        var finalB = f.api.finalizeItem("G", "OTHER", "I2", new FormalReviewService.FinalInput(1, b.sourceSetRev(), "final-b")).receipt();
        eq(2, f.api.finals("G", "M", "T", 1, 10).total());
        eq(1, f.api.finals("G", "M", null, 2, 1).finals().size());
        eq(true, f.api.finalView("G", "M", finalB.objectId()).summary().exportable());
        eq(1, f.api.finals("G", "U2", null, 1, 10).total());
        fails("FORBIDDEN", () -> f.api.finalView("G", "U2", finalB.objectId()));
        fails("FORBIDDEN", () -> f.api.finals("G", "U4", "T", 1, 10));
        eq(0, f.api.finals("G2", "M2", null, 1, 10).total());
    }
}
