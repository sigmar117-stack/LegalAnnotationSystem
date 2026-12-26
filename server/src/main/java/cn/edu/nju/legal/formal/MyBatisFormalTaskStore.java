package cn.edu.nju.legal.formal;

import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalTaskMapper.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** The platform wires the transaction runner and JSON codec; no platform tables are owned here. */
public final class MyBatisFormalTaskStore implements FormalTaskStore {
    public interface TransactionRunner {
        <T> T execute(Supplier<T> work);
    }

    public interface ReceiptCodec {
        String encode(FormalTask task);
        FormalTask decode(String json);
    }

    private final FormalTaskMapper mapper;
    private final TransactionRunner transactions;
    private final ReceiptCodec receipts;

    public MyBatisFormalTaskStore(FormalTaskMapper mapper, TransactionRunner transactions, ReceiptCodec receipts) {
        this.mapper = mapper;
        this.transactions = transactions;
        this.receipts = receipts;
    }

    @Override public <T> T transaction(Supplier<T> work) { return transactions.execute(work); }

    @Override public List<FormalTask> findByTeam(String teamId) {
        return mapper.selectTasks(teamId).stream().map(this::load).toList();
    }

    @Override public List<String> findHandoffTaskIds(HandoffScope scope) {
        return mapper.selectHandoffTaskIds(scope);
    }

    @Override public Optional<String> findTaskIdByItem(String teamId, String itemId) {
        return Optional.ofNullable(mapper.selectTaskIdByItem(new ItemKey(teamId, itemId)));
    }

    @Override public Optional<String> findTaskIdByAssignment(String teamId, String assignmentId) {
        return Optional.ofNullable(mapper.selectTaskIdByAssignment(new AssignmentKey(teamId, assignmentId)));
    }

    @Override public Optional<FormalTask> lockTask(String teamId, String taskId) {
        return Optional.ofNullable(mapper.lockTask(new TaskKey(teamId, taskId))).map(this::load);
    }

    @Override public void insert(FormalTask task) {
        one(mapper.insertTask(row(task)));
        for (String curator : task.curatorIds()) one(mapper.insertCurator(new CuratorRow(task.id(), curator)));
        for (Item item : task.items()) {
            one(mapper.insertItem(row(task.id(), item)));
            for (Assignment assignment : item.assignments()) one(mapper.insertAssignment(row(item.id(), assignment)));
        }
    }

    @Override public void update(FormalTask before, FormalTask after) {
        if (before.stage() != after.stage()) one(mapper.updateTask(row(after)));
        for (String curator : after.curatorIds())
            if (!before.curatorIds().contains(curator)) one(mapper.insertCurator(new CuratorRow(after.id(), curator)));
        Map<String, Item> oldItems = before.items().stream().collect(Collectors.toMap(Item::id, item -> item));
        for (Item item : after.items()) {
            Item old = oldItems.get(item.id());
            if (old == null) throw new IllegalStateException("Stage one cannot append a task item through assignment updates");
            if (old.equals(item)) continue;
            if (old.sourceSetRev() != item.sourceSetRev() || old.finalized() != item.finalized() ||
                    !old.finalCuratorId().equals(item.finalCuratorId())) {
                one(mapper.updateItem(row(after.id(), item)));
            }
            Map<String, Assignment> previous = old.assignments().stream()
                    .collect(Collectors.toMap(Assignment::id, assignment -> assignment));
            // Deactivate old rows before inserting their successors so the active uniqueness key is free.
            for (Assignment assignment : item.assignments()) {
                Assignment prior = previous.get(assignment.id());
                if (prior != null && !prior.equals(assignment)) one(mapper.updateAssignment(row(item.id(), assignment)));
            }
            for (Assignment assignment : item.assignments()) {
                if (!previous.containsKey(assignment.id())) one(mapper.insertAssignment(row(item.id(), assignment)));
            }
        }
        for (String curator : before.curatorIds())
            if (!after.curatorIds().contains(curator)) one(mapper.deleteCurator(new CuratorRow(after.id(), curator)));
    }

    @Override public void recordCuratorHandoff(CuratorHandoff handoff) {
        one(mapper.insertCuratorHandoff(handoff));
    }

    @Override public Optional<Receipt> lockRequest(RequestKey key, String fingerprint) {
        mapper.reserveRequest(request(key, fingerprint, null));
        RequestRow stored = mapper.lockRequest(key);
        if (stored == null) throw new IllegalStateException("Request reservation missing");
        if (!stored.fingerprint().equals(fingerprint)) {
            throw new FormalProblem(409, "REQUEST_CONFLICT", "同一请求号不能用于不同操作参数");
        }
        return stored.responseJson() == null ? Optional.empty()
                : Optional.of(new Receipt(stored.fingerprint(), receipts.decode(stored.responseJson())));
    }

    @Override public void completeRequest(RequestKey key, String fingerprint, FormalTask response) {
        one(mapper.completeRequest(request(key, fingerprint, receipts.encode(response))));
    }

    private FormalTask load(TaskRow row) {
        Map<String, List<AssignmentRow>> grouped = mapper.selectAssignments(row.id()).stream()
                .collect(Collectors.groupingBy(AssignmentRow::taskItemId));
        List<Item> items = mapper.selectItems(row.id()).stream().map(item -> new Item(item.id(), item.revisionId(),
                item.deadline(), item.finalCuratorId(), item.sourceSetRev(), item.finalized(),
                grouped.getOrDefault(item.id(), List.of()).stream().map(a -> new Assignment(a.id(), a.userId(),
                        a.deadline(), a.active(), a.progress(), a.replacesAssignmentId())).toList())).toList();
        return new FormalTask(row.id(), row.teamId(), row.name(), row.guideVersion(), row.deadline(), row.stage(),
                row.createdBy(), row.createdAt(), mapper.selectCurators(row.id()), items);
    }

    private static TaskRow row(FormalTask t) {
        return new TaskRow(t.id(), t.teamId(), t.name(), t.guideVersion(), t.deadline(), t.stage(), t.createdBy(), t.createdAt());
    }

    private static ItemRow row(String taskId, Item i) {
        return new ItemRow(i.id(), taskId, i.revisionId(), i.deadline(), i.finalCuratorId(), i.sourceSetRev(), i.finalized());
    }

    private static AssignmentRow row(String itemId, Assignment a) {
        return new AssignmentRow(a.id(), itemId, a.userId(), a.deadline(), a.active(), a.progress(), a.replacesAssignmentId());
    }

    private static RequestRow request(RequestKey key, String fingerprint, String response) {
        return new RequestRow(key.teamId(), key.actorId(), key.operation(), key.requestId(), fingerprint, response);
    }

    private static void one(int rows) {
        if (rows != 1) throw new IllegalStateException("Expected one affected formal row, got " + rows);
    }
}
