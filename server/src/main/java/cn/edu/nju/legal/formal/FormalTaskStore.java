package cn.edu.nju.legal.formal;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public interface FormalTaskStore {
    <T> T transaction(Supplier<T> work);

    List<FormalTask> findByTeam(String teamId);

    /** Find unlocked candidate IDs for the specified roles while the caller holds the exclusive team lock. */
    List<String> findHandoffTaskIds(HandoffScope scope);

    record HandoffScope(String teamId, String memberId, boolean annotation, boolean curation) { }

    Optional<String> findTaskIdByItem(String teamId, String itemId);

    Optional<String> findTaskIdByAssignment(String teamId, String assignmentId);

    Optional<FormalTask> lockTask(String teamId, String taskId);

    void insert(FormalTask task);

    void update(FormalTask before, FormalTask after);

    void recordCuratorHandoff(CuratorHandoff handoff);

    record CuratorHandoff(String id, String taskId, String fromUserId, String toUserId,
                          List<String> affectedItemIds, String actorId, String reason, java.time.Instant at) {
        public CuratorHandoff { affectedItemIds = List.copyOf(affectedItemIds); }
    }

    /** Acquires the request receipt row lock within the same transaction as the task mutation. */
    Optional<Receipt> lockRequest(RequestKey key, String fingerprint);

    void completeRequest(RequestKey key, String fingerprint, FormalTask response);

    record RequestKey(String teamId, String actorId, String operation, String requestId) { }
    record Receipt(String fingerprint, FormalTask response) { }
}
