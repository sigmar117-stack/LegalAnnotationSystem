package cn.edu.nju.legal.formal;

import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** HTTP adapter. The public authentication module supplies a verified formal-domain actor. */
@RestController
@RequestMapping("/api/formal/teams/{teamId}")
public final class FormalTaskController {
    public interface FormalSessionActor {
        String currentActorId();
    }

    private final FormalTaskService service;
    private final FormalSessionActor session;

    public FormalTaskController(FormalTaskService service, FormalSessionActor session) {
        this.service = service;
        this.session = session;
    }

    public record Success<T>(boolean ok, T data) {
        public static <T> Success<T> of(T data) { return new Success<>(true, data); }
    }

    public record StartInput(String requestId) { }
    public record AssignmentResponse(String assignmentId, String userId, Instant deadline,
                                     boolean active, FormalTask.Progress progress, String replacesAssignmentId) {
        static AssignmentResponse from(FormalTask.Assignment a) {
            return new AssignmentResponse(a.id(), a.userId(), a.deadline(), a.active(), a.progress(), a.replacesAssignmentId());
        }
    }
    public record ItemResponse(String taskItemId, String revisionId, Instant deadline, String finalCuratorId,
                               long sourceSetRev, boolean finalized, List<AssignmentResponse> assignments) {
        static ItemResponse from(FormalTask.Item item) {
            return new ItemResponse(item.id(), item.revisionId(), item.deadline(), item.finalCuratorId(),
                    item.sourceSetRev(), item.finalized(), item.assignments().stream().map(AssignmentResponse::from).toList());
        }
    }
    public record TaskResponse(String taskId, FormalTask.Stage stage, List<ItemResponse> items) {
        static TaskResponse from(FormalTask task) {
            return new TaskResponse(task.id(), task.stage(), task.items().stream().map(ItemResponse::from).toList());
        }
    }
    public record AdjustResponse(ItemResponse item, List<AssignmentResponse> assignments,
                                 FormalTask.Stage stage, long sourceSetRev) { }
    public record TaskPage(List<FormalTaskService.TaskView> tasks, int total) { }
    public record AssignmentPage(List<FormalTaskService.AssignmentView> assignments, int total) { }

    @PostMapping("/tasks")
    public ResponseEntity<Success<TaskResponse>> create(@PathVariable("teamId") String teamId,
                                                        @RequestBody FormalTaskService.CreateInput input) {
        var result = service.create(teamId, session.currentActorId(), input);
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(Success.of(TaskResponse.from(result.task())));
    }

    @PostMapping("/tasks/{id}/start")
    public Success<TaskResponse> start(@PathVariable("teamId") String teamId, @PathVariable("id") String taskId,
                                       @RequestBody StartInput input) {
        return Success.of(TaskResponse.from(service.start(teamId, session.currentActorId(), taskId, input.requestId()).task()));
    }

    @GetMapping("/tasks")
    public Success<TaskPage> tasks(@PathVariable("teamId") String teamId,
                                   @RequestParam(name = "stage", required = false) FormalTask.Stage stage,
                                   @RequestParam(name = "page", defaultValue = "1") int page,
                                   @RequestParam(name = "size", defaultValue = "50") int size) {
        validatePage(page, size);
        var all = service.tasks(teamId, session.currentActorId(), stage);
        return Success.of(new TaskPage(page(all, page, size), all.size()));
    }

    @GetMapping("/assignments")
    public Success<AssignmentPage> assignments(@PathVariable("teamId") String teamId,
                                               @RequestParam(name = "progress", required = false) FormalTask.Progress progress,
                                               @RequestParam(name = "page", defaultValue = "1") int page,
                                               @RequestParam(name = "size", defaultValue = "50") int size) {
        validatePage(page, size);
        var all = service.assignments(teamId, session.currentActorId(), progress);
        return Success.of(new AssignmentPage(page(all, page, size), all.size()));
    }

    @PatchMapping("/task-items/{id}/assignments")
    public Success<AdjustResponse> adjust(@PathVariable("teamId") String teamId, @PathVariable("id") String itemId,
                                          @RequestBody FormalTaskService.AdjustInput input) {
        FormalTask task = service.adjust(teamId, session.currentActorId(), itemId, input).task();
        ItemResponse item = task.items().stream().filter(i -> i.id().equals(itemId)).findFirst()
                .map(ItemResponse::from).orElseThrow();
        return Success.of(new AdjustResponse(item, item.assignments(), task.stage(), item.sourceSetRev()));
    }

    @PatchMapping("/tasks/{id}/curators")
    public Success<TaskResponse> handoffCurator(@PathVariable("teamId") String teamId, @PathVariable("id") String taskId,
                                               @RequestBody FormalTaskService.CuratorHandoffInput input) {
        return Success.of(TaskResponse.from(service.handoffCurator(teamId, session.currentActorId(), taskId, input).task()));
    }

    @GetMapping("/members/{id}/formal-handoff")
    public Success<FormalTaskService.MemberHandoff> handoff(@PathVariable("teamId") String teamId, @PathVariable("id") String memberId) {
        return Success.of(service.memberHandoff(teamId, session.currentActorId(), memberId));
    }

    private static void validatePage(int page, int size) {
        if (page < 1 || size < 1 || size > 200) throw FormalProblem.invalid("页码必须大于0，单页数量须为1至200");
    }

    private static <T> List<T> page(List<T> all, int page, int size) {
        int start = (int) Math.min((long) (page - 1) * size, all.size());
        int end = (int) Math.min((long) start + size, all.size());
        return all.subList(start, end);
    }
}
