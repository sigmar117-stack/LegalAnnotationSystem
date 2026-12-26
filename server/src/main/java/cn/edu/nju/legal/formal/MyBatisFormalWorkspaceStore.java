package cn.edu.nju.legal.formal;

import java.util.List;
import java.util.Optional;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceMapper.*;

public final class MyBatisFormalWorkspaceStore implements FormalWorkspaceStore {
    public interface JsonCodec {
        String encode(Object value);
        <T> T decode(String json, Class<T> type);
    }

    private final FormalWorkspaceMapper mapper;
    private final JsonCodec json;

    public MyBatisFormalWorkspaceStore(FormalWorkspaceMapper mapper, JsonCodec json) {
        this.mapper = mapper;
        this.json = json;
    }

    private <T> Optional<T> decode(String value, Class<T> type) {
        return Optional.ofNullable(value).map(v -> json.decode(v, type));
    }
    private static void one(int rows) {
        if (rows != 1) throw new IllegalStateException("Expected exactly one workspace row");
    }
    @Override public Optional<Draft> draft(String assignment) { return decode(mapper.selectDraft(assignment), Draft.class); }
    @Override public void insertDraft(Draft d) { one(mapper.insertDraft(new DraftRow(d.assignmentId(), d.rev(), 0, json.encode(d)))); }
    @Override public void updateDraft(long expected, Draft d) { one(mapper.updateDraft(new DraftRow(d.assignmentId(), d.rev(), expected, json.encode(d)))); }
    @Override public Optional<Round> latestRound(String item, Phase phase) {
        return decode(mapper.selectLatestRound(new RoundKey(item, phase)), Round.class);
    }
    @Override public List<Round> rounds(String item, Phase phase) {
        return mapper.selectRounds(new RoundKey(item, phase)).stream().map(value -> json.decode(value, Round.class)).toList();
    }
    private RoundRow row(Round before, Round after) {
        return new RoundRow(after.id(), after.taskItemId(), after.phase(), after.roundNo(),
                after.phaseSourceRev(), before.phaseSourceRev(), after.status(), before.status(), json.encode(after));
    }
    @Override public void insertRound(Round r) { one(mapper.insertRound(row(r, r))); }
    @Override public void updateRound(Round before, Round after) { one(mapper.updateRound(row(before, after))); }
    @Override public List<PhaseSubmission> phaseSubmissions(String round) {
        return mapper.selectPhaseSubmissions(round).stream().map(v -> json.decode(v, PhaseSubmission.class)).toList();
    }
    @Override public void insertPhaseSubmission(PhaseSubmission p) {
        one(mapper.insertPhaseSubmission(new PhaseRow(p.id(), p.roundId(), p.assignmentId(), json.encode(p))));
    }
    @Override public Optional<Submission> submission(String assignment) { return decode(mapper.selectSubmission(assignment), Submission.class); }
    @Override public void insertSubmission(Submission s) {
        one(mapper.insertSubmission(new SubmissionRow(s.id(), s.assignmentId(), s.elementRev(), json.encode(s))));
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
