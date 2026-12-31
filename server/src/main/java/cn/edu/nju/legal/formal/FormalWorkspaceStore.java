package cn.edu.nju.legal.formal;

import java.util.List;
import java.util.Optional;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;

/** All methods execute in the same task-store transaction and after acquiring the task lock. */
public interface FormalWorkspaceStore {
    Optional<Draft> draft(String assignmentId);
    void insertDraft(Draft draft);
    void updateDraft(long expectedRev, Draft draft);

    Optional<Round> latestRound(String taskItemId, Phase phase);
    List<Round> rounds(String taskItemId, Phase phase);
    void insertRound(Round round);
    void updateRound(Round before, Round after);
    List<PhaseSubmission> phaseSubmissions(String roundId);
    void insertPhaseSubmission(PhaseSubmission submission);

    Optional<Submission> submission(String assignmentId);
    void insertSubmission(Submission submission);

    Optional<StoredReceipt> lockRequest(ReceiptKey key, String fingerprint);
    void completeRequest(ReceiptKey key, String fingerprint, Receipt response);
}
