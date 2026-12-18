package cn.edu.nju.legal.formal;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public interface FormalTaskStore {
    <T> T transaction(Supplier<T> work);

    List<FormalTask> findByTeam(String teamId);

    Optional<String> findTaskIdByItem(String teamId, String itemId);

    Optional<String> findTaskIdByAssignment(String teamId, String assignmentId);

    Optional<FormalTask> lockTask(String teamId, String taskId);

    void insert(FormalTask task);

    void update(FormalTask before, FormalTask after);

    /** Acquires the request receipt row lock within the same transaction as the task mutation. */
    Optional<Receipt> lockRequest(RequestKey key, String fingerprint);

    void completeRequest(RequestKey key, String fingerprint, FormalTask response);

    record RequestKey(String teamId, String actorId, String operation, String requestId) { }
    record Receipt(String fingerprint, FormalTask response) { }
}
