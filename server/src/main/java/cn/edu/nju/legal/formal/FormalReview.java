package cn.edu.nju.legal.formal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;

/** Versioned adjudication records and source links. */
public final class FormalReview {
    private FormalReview() { }

    public enum DifferenceKind { BOUNDARY, LABEL, RELATION_TARGET, RELATION_DIRECTION, RELATION_KIND }
    public enum SourceDecision { ADOPT, REANNOTATE, MANUAL }
    public enum DisputeKind { GENERAL, CORE }
    public enum DisputeStatus { OPEN, RESOLVED }

    public record CandidateRef(String submissionId, String entryId) { }
    public record Difference(String id, DifferenceKind kind, Range range, List<CandidateRef> entries, String description) {
        public Difference { entries = List.copyOf(entries); }
    }
    public record DifferenceReport(String ruleVersion, List<Difference> differences) {
        public DifferenceReport { differences = List.copyOf(differences); }
    }
    public record Candidate(String userId, Submission submission) { }
    public record CandidateView(String taskItemId, long sourceSetRev, List<Candidate> candidates, DifferenceReport differenceReport) { }

    public record SourceInput(String targetId, String sourceSubmissionId, String sourceEntryId,
                              SourceDecision decision, String reason) { }
    public record Source(String targetId, String sourceSubmissionId, String sourceEntryId,
                         SourceDecision decision, String reason, String actorId, Instant recordedAt) {
        SourceInput input() {
            return new SourceInput(targetId, sourceSubmissionId, sourceEntryId, decision, reason);
        }
    }
    public record ReviewDraft(String taskItemId, long rev, long sourceSetRev, Snapshot snapshot,
                              List<Source> sources, Map<String, Object> layout, String updatedBy, Instant updatedAt) {
        public ReviewDraft { sources = List.copyOf(sources); layout = frozenMap(layout); }
    }
    public record Opinion(String participantRef, String text) { }
    public record Resolution(String decision, String expertRef, String reason, String actorId,
                             String guideVersion, long sourceSetRev, Instant resolvedAt) { }
    public record Dispute(String id, String taskItemId, long sourceSetRev, String entryRef, DisputeKind kind,
                          List<Opinion> opinions, String createdBy, Instant createdAt, DisputeStatus status, Resolution resolution) {
        public Dispute { opinions = List.copyOf(opinions); }
        public Dispute resolve(Resolution result) {
            return new Dispute(id, taskItemId, sourceSetRev, entryRef, kind, opinions, createdBy, createdAt, DisputeStatus.RESOLVED, result);
        }
    }
    public record FinalRecord(String id, String taskItemId, long reviewRev, long sourceSetRev,
                              String revisionId, String guideVersion, Snapshot snapshot, Map<String, Object> graph,
                              Map<String, Object> layout, List<Source> sources, List<String> candidateSubmissionIds, List<Dispute> disputes,
                              String finalizedBy, Instant finalizedAt, FormalTask.Stage stage) {
        public FinalRecord {
            sources = List.copyOf(sources); candidateSubmissionIds = List.copyOf(candidateSubmissionIds); disputes = List.copyOf(disputes);
            graph = frozenMap(graph); layout = frozenMap(layout);
        }
    }
    public record Receipt(String objectId, Long reviewRev, long sourceSetRev, DisputeStatus disputeStatus,
                          FormalTask.Stage stage, Instant at) { }
    public record StoredReceipt(String fingerprint, Receipt response) { }
}
