package cn.edu.nju.legal.formal;

import java.time.Instant;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static cn.edu.nju.legal.formal.FormalTaskController.Success;
import static cn.edu.nju.legal.formal.FormalReview.*;
import static cn.edu.nju.legal.formal.FormalReviewService.*;

@RestController
@Profile("formal-annotation")
@RequestMapping("/api/formal/teams/{teamId}")
public final class FormalReviewController {
    private final FormalReviewService service;
    private final FormalTaskController.FormalSessionActor session;

    public FormalReviewController(FormalReviewService service, FormalTaskController.FormalSessionActor session) {
        this.service = service; this.session = session;
    }

    public record SaveResponse(long reviewRev, long sourceSetRev) { }
    public record DisputeResponse(String disputeId, DisputeStatus status, Instant resolvedAt) { }
    public record FinalResponse(String finalId, Instant finalizedAt, FormalTask.Stage stage) { }

    @GetMapping("/task-items/{id}/candidates")
    public Success<CandidateView> candidates(@PathVariable("teamId") String team, @PathVariable("id") String id) {
        return Success.of(service.candidates(team, session.currentActorId(), id));
    }

    @GetMapping("/finals")
    public Success<FinalPage> finals(@PathVariable("teamId") String team,
                                    @RequestParam(name="taskId",required=false) String taskId,
                                    @RequestParam(name="page",defaultValue="1") int page,
                                    @RequestParam(name="size",defaultValue="50") int size) {
        return Success.of(service.finals(team, session.currentActorId(), taskId, page, size));
    }

    @GetMapping("/finals/{id}")
    public Success<FinalView> finalView(@PathVariable("teamId") String team, @PathVariable("id") String finalId) {
        return Success.of(service.finalView(team, session.currentActorId(), finalId));
    }

    @GetMapping("/workspaces/review/{id}")
    public Success<ReviewView> workspace(@PathVariable("teamId") String team, @PathVariable("id") String id) {
        return Success.of(service.workspace(team, session.currentActorId(), id));
    }

    @GetMapping("/workspaces/review/{id}/history")
    public Success<java.util.List<ReviewDraft>> history(@PathVariable("teamId") String team, @PathVariable("id") String itemId) {
        return Success.of(service.history(team, session.currentActorId(), itemId));
    }

    @GetMapping("/task-items/{id}/submission-history")
    public Success<java.util.List<HistoricalSubmission>> submissionHistory(@PathVariable("teamId") String team,
                @PathVariable("id") String itemId) {
        return Success.of(service.submissionHistory(team, session.currentActorId(), itemId));
    }

    @PutMapping("/workspaces/review/{id}/draft")
    public Success<SaveResponse> save(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                      @RequestBody SaveInput input) {
        Receipt r = service.save(team, session.currentActorId(), id, input).receipt();
        return Success.of(new SaveResponse(r.reviewRev(), r.sourceSetRev()));
    }

    @PostMapping("/task-items/{id}/disputes")
    public ResponseEntity<Success<DisputeResponse>> dispute(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                                          @RequestBody DisputeInput input) {
        Result result = service.dispute(team, session.currentActorId(), id, input);
        Receipt r = result.receipt();
        return ResponseEntity.status(result.replayed() ? 200 : 201)
                .body(Success.of(new DisputeResponse(r.objectId(), r.disputeStatus(), null)));
    }

    @PostMapping("/task-items/{id}/disputes/{disputeId}/resolution")
    public Success<DisputeResponse> resolve(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                           @PathVariable("disputeId") String disputeId, @RequestBody ResolutionInput input) {
        Receipt r = service.resolve(team, session.currentActorId(), id, disputeId, input).receipt();
        return Success.of(new DisputeResponse(r.objectId(), r.disputeStatus(), r.at()));
    }

    @PostMapping("/task-items/{id}/final")
    public ResponseEntity<Success<FinalResponse>> finalizeItem(@PathVariable("teamId") String team, @PathVariable("id") String id,
                                                            @RequestBody FinalInput input) {
        Result result = service.finalizeItem(team, session.currentActorId(), id, input);
        Receipt r = result.receipt();
        return ResponseEntity.status(result.replayed() ? 200 : 201)
                .body(Success.of(new FinalResponse(r.objectId(), r.at(), r.stage())));
    }
}
