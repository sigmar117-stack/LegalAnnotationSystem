package cn.edu.nju.legal.formal;

import java.util.List;
import java.util.Optional;
import static cn.edu.nju.legal.formal.FormalReview.*;
import static cn.edu.nju.legal.formal.FormalReviewMapper.*;
import cn.edu.nju.legal.formal.FormalWorkspace.ReceiptKey;

public final class MyBatisFormalReviewStore implements FormalReviewStore {
    private final FormalReviewMapper mapper;
    private final MyBatisFormalWorkspaceStore.JsonCodec json;

    public MyBatisFormalReviewStore(FormalReviewMapper mapper, MyBatisFormalWorkspaceStore.JsonCodec json) {
        this.mapper = mapper;
        this.json = json;
    }

    private <T> Optional<T> decode(String value, Class<T> type) {
        return Optional.ofNullable(value).map(v -> json.decode(v, type));
    }

    private static void one(int rows) {
        if (rows != 1) throw new IllegalStateException("Expected exactly one review row");
    }

    @Override public Optional<ReviewDraft> latestDraft(String item) {
        return decode(mapper.selectLatestDraft(item), ReviewDraft.class);
    }
    @Override public Optional<ReviewDraft> draftAt(String item, long rev) {
        return decode(mapper.selectDraftAt(new DraftKey(item, rev)), ReviewDraft.class);
    }
    @Override public List<ReviewDraft> draftHistory(String item) {
        return mapper.selectDraftHistory(item).stream().map(value -> json.decode(value, ReviewDraft.class)).toList();
    }
    @Override public void insertDraft(ReviewDraft draft) {
        one(mapper.insertDraft(new DraftRow(draft.taskItemId(), draft.rev(), draft.sourceSetRev(), json.encode(draft))));
    }
    @Override public List<Dispute> disputes(String item) {
        return mapper.selectDisputes(item).stream().map(value -> json.decode(value, Dispute.class)).toList();
    }
    private DisputeRow row(Dispute dispute) {
        return new DisputeRow(dispute.id(), dispute.taskItemId(), dispute.sourceSetRev(), dispute.status(), json.encode(dispute));
    }
    @Override public void insertDispute(Dispute dispute) { one(mapper.insertDispute(row(dispute))); }
    @Override public void resolveDispute(Dispute before, Dispute after) { one(mapper.resolveDispute(row(after))); }
    @Override public Optional<FinalRecord> finalRecord(String item) {
        return decode(mapper.selectFinal(item), FinalRecord.class);
    }
    @Override public Optional<String> findItemByFinalId(String team, String finalId) {
        return Optional.ofNullable(mapper.selectItemByFinalId(new FinalKey(team, finalId)));
    }
    @Override public void insertFinal(FinalRecord record) {
        one(mapper.insertFinal(new FinalRow(record.id(), record.taskItemId(), record.reviewRev(), record.sourceSetRev(), json.encode(record))));
    }
    private RequestRow row(ReceiptKey key, String fingerprint, String payload) {
        return new RequestRow(key.teamId(), key.actorId(), key.operation(), key.requestId(), fingerprint, payload);
    }
    @Override public Optional<StoredReceipt> lockRequest(ReceiptKey key, String fingerprint) {
        mapper.reserveRequest(row(key, fingerprint, null));
        RequestRow stored = mapper.lockRequest(key);
        if (stored == null) throw new IllegalStateException("Request reservation missing");
        if (stored.payload() == null && !fingerprint.equals(stored.fingerprint()))
            throw new FormalProblem(409, "REQUEST_CONFLICT", "请求号已用于不同参数");
        return decode(stored.payload(), Receipt.class).map(r -> new StoredReceipt(stored.fingerprint(), r));
    }
    @Override public void completeRequest(ReceiptKey key, String fingerprint, Receipt response) {
        one(mapper.completeRequest(row(key, fingerprint, json.encode(response))));
    }
}
