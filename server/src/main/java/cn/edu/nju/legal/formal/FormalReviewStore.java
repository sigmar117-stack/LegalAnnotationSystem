package cn.edu.nju.legal.formal;

import java.util.List;
import java.util.Optional;
import static cn.edu.nju.legal.formal.FormalReview.*;
import cn.edu.nju.legal.formal.FormalWorkspace.ReceiptKey;

/** All writes take place in the task-store transaction under the same task lock. */
public interface FormalReviewStore {
    Optional<ReviewDraft> latestDraft(String taskItemId);
    Optional<ReviewDraft> draftAt(String taskItemId, long rev);
    List<ReviewDraft> draftHistory(String taskItemId);
    void insertDraft(ReviewDraft draft);
    List<Dispute> disputes(String taskItemId);
    void insertDispute(Dispute dispute);
    void resolveDispute(Dispute before, Dispute after);
    Optional<FinalRecord> finalRecord(String taskItemId);
    Optional<String> findItemByFinalId(String teamId, String finalId);
    void insertFinal(FinalRecord record);
    Optional<StoredReceipt> lockRequest(ReceiptKey key, String fingerprint);
    void completeRequest(ReceiptKey key, String fingerprint, Receipt response);
}
