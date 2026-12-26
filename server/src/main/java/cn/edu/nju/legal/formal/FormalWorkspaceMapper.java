package cn.edu.nju.legal.formal;

import java.util.List;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;

/** Indexed metadata and immutable JSON records; mapper shares the task transaction. */
@org.apache.ibatis.annotations.Mapper
public interface FormalWorkspaceMapper {
    record DraftRow(String assignmentId, long rev, long expectedRev, String payload) { }
    record RoundKey(String taskItemId, Phase phase) { }
    record RoundRow(String id, String taskItemId, Phase phase, int roundNo, long sourceRev,
                    long expectedRev, ReviewStatus status, ReviewStatus expectedStatus, String payload) { }
    record PhaseRow(String id, String roundId, String assignmentId, String payload) { }
    record SubmissionRow(String id, String assignmentId, String elementRev, String payload) { }
    record RequestRow(String teamId, String actorId, String operation, String requestId, String fingerprint, String payload) { }

    String selectDraft(String assignmentId);
    int insertDraft(DraftRow row);
    int updateDraft(DraftRow row);
    String selectLatestRound(RoundKey key);
    List<String> selectRounds(RoundKey key);
    int insertRound(RoundRow row);
    int updateRound(RoundRow row);
    List<String> selectPhaseSubmissions(String roundId);
    int insertPhaseSubmission(PhaseRow row);
    String selectSubmission(String assignmentId);
    int insertSubmission(SubmissionRow row);
    int reserveRequest(RequestRow row);
    RequestRow lockRequest(ReceiptKey key);
    int completeRequest(RequestRow row);
}
