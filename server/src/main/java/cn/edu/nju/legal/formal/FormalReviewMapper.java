package cn.edu.nju.legal.formal;

import java.util.List;
import static cn.edu.nju.legal.formal.FormalReview.*;
import cn.edu.nju.legal.formal.FormalWorkspace.ReceiptKey;

@org.apache.ibatis.annotations.Mapper
public interface FormalReviewMapper {
    record DraftRow(String taskItemId, long rev, long sourceSetRev, String payload) { }
    record DisputeRow(String id, String taskItemId, long sourceSetRev, DisputeStatus status, String payload) { }
    record FinalRow(String id, String taskItemId, long reviewRev, long sourceSetRev, String payload) { }
    record FinalKey(String teamId, String finalId) { }
    record DraftKey(String taskItemId, long rev) { }
    record RequestRow(String teamId, String actorId, String operation, String requestId, String fingerprint, String payload) { }

    String selectLatestDraft(String taskItemId);
    String selectDraftAt(DraftKey key);
    List<String> selectDraftHistory(String taskItemId);
    int insertDraft(DraftRow row);
    List<String> selectDisputes(String taskItemId);
    int insertDispute(DisputeRow row);
    int resolveDispute(DisputeRow row);
    String selectFinal(String taskItemId);
    String selectItemByFinalId(FinalKey key);
    int insertFinal(FinalRow row);
    int reserveRequest(RequestRow row);
    RequestRow lockRequest(ReceiptKey key);
    int completeRequest(RequestRow row);
}
