package cn.edu.nju.legal.formal;

import java.time.Instant;
import java.util.List;

/** MyBatis mapping for the four stage-one tables and mutation receipts. */
@org.apache.ibatis.annotations.Mapper
public interface FormalTaskMapper {
    record TaskKey(String teamId, String taskId) { }
    record ItemKey(String teamId, String itemId) { }
    record AssignmentKey(String teamId, String assignmentId) { }
    record TaskRow(String id, String teamId, String name, String guideVersion, Instant deadline,
                   FormalTask.Stage stage, String createdBy, Instant createdAt) { }
    record ItemRow(String id, String taskId, String revisionId, Instant deadline,
                   String finalCuratorId, long sourceSetRev, boolean finalized) { }
    record AssignmentRow(String id, String taskItemId, String userId, Instant deadline,
                         boolean active, FormalTask.Progress progress, String replacesAssignmentId) { }
    record CuratorRow(String taskId, String userId) { }
    record RequestRow(String teamId, String actorId, String operation, String requestId,
                      String fingerprint, String responseJson) { }

    List<TaskRow> selectTasks(String teamId);
    List<String> selectHandoffTaskIds(FormalTaskStore.HandoffScope scope);
    String selectTaskIdByItem(ItemKey key);
    String selectTaskIdByAssignment(AssignmentKey key);
    TaskRow lockTask(TaskKey key);
    List<ItemRow> selectItems(String taskId);
    List<String> selectCurators(String taskId);
    List<AssignmentRow> selectAssignments(String taskId);
    int insertTask(TaskRow row);
    int insertItem(ItemRow row);
    int insertCurator(CuratorRow row);
    int deleteCurator(CuratorRow row);
    int insertCuratorHandoff(FormalTaskStore.CuratorHandoff handoff);
    int insertAssignment(AssignmentRow row);
    int updateTask(TaskRow row);
    int updateItem(ItemRow row);
    int updateAssignment(AssignmentRow row);
    int reserveRequest(RequestRow row);
    RequestRow lockRequest(FormalTaskStore.RequestKey key);
    int completeRequest(RequestRow row);
}
