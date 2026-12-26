package cn.edu.nju.legal.formal;

import java.time.Instant;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static cn.edu.nju.legal.formal.FormalTaskController.Success;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;

@RestController
@Profile("formal-annotation")
@RequestMapping("/api/formal/teams/{teamId}")
public final class FormalWorkspaceController {
    private final FormalWorkspaceService service;
    private final FormalTaskController.FormalSessionActor session;

    public FormalWorkspaceController(FormalWorkspaceService service, FormalTaskController.FormalSessionActor session) {
        this.service = service;
        this.session = session;
    }

    public record SubmitResponse(String submissionId, String assignmentId, Long draftRev,
                                 Instant submittedAt, FormalTask.Stage stage) { }

    @GetMapping("/workspaces/annotation/{id}")
    public Success<FormalWorkspaceService.WorkspaceView> workspace(@PathVariable("teamId") String team, @PathVariable("id") String id) {
        return Success.of(service.workspace(team, session.currentActorId(), id));
    }

    @PutMapping("/workspaces/annotation/{id}/draft")
    public Success<Receipt> save(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                 @RequestBody FormalWorkspaceService.SaveInput input) {
        return Success.of(service.save(team, session.currentActorId(), id, input).receipt());
    }

    @PostMapping("/assignments/{id}/phase-submissions")
    public ResponseEntity<Success<Receipt>> submitPhase(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                                        @RequestBody FormalWorkspaceService.PhaseInput input) {
        var result = service.submitPhase(team, session.currentActorId(), id, input);
        return ResponseEntity.status(result.replayed() ? 200 : 201).body(Success.of(result.receipt()));
    }

    @GetMapping("/task-items/{id}/phase-review")
    public Success<FormalWorkspaceService.ReviewView> review(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                                            @RequestParam("phase") Phase phase) {
        return Success.of(service.review(team, session.currentActorId(), id, phase));
    }

    @GetMapping("/task-items/{id}/phase-review/history")
    public Success<java.util.List<FormalWorkspaceService.RoundHistory>> phaseHistory(@PathVariable("teamId") String team,
                @PathVariable("id") String id, @RequestParam("phase") Phase phase) {
        return Success.of(service.phaseHistory(team, session.currentActorId(), id, phase));
    }

    @PostMapping("/task-items/{id}/phase-review/decisions")
    public Success<Receipt> decide(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                   @RequestBody FormalWorkspaceService.DecisionInput input) {
        return Success.of(service.decide(team, session.currentActorId(), id, input).receipt());
    }

    @PostMapping("/assignments/{id}/submissions")
    public ResponseEntity<Success<SubmitResponse>> submit(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                                          @RequestBody FormalWorkspaceService.SubmitInput input) {
        var result = service.submit(team, session.currentActorId(), id, input);
        Receipt r = result.receipt();
        return ResponseEntity.status(result.replayed() ? 200 : 201)
                .body(Success.of(new SubmitResponse(r.objectId(), r.assignmentId(), r.draftRev(), r.at(), r.stage())));
    }
}
