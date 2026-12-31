package cn.edu.nju.legal.formal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalPlatformAccess.Role.*;

/** Coordinates all formal workspace writes under the stage-one task lock. */
public final class FormalWorkspaceService {
    private final FormalTaskStore tasks;
    private final FormalWorkspaceStore work;
    private final FormalPlatformAccess platform;
    private final FormalAnnotationAccess rules;
    private final Clock clock;
    private final Supplier<String> ids;

    public FormalWorkspaceService(FormalTaskStore tasks, FormalWorkspaceStore work,
                                  FormalPlatformAccess platform, FormalAnnotationAccess rules, Clock clock) {
        this(tasks, work, platform, rules, clock, () -> UUID.randomUUID().toString());
    }

    public FormalWorkspaceService(FormalTaskStore tasks, FormalWorkspaceStore work,
                                  FormalPlatformAccess platform, FormalAnnotationAccess rules,
                                  Clock clock, Supplier<String> ids) {
        this.tasks = tasks; this.work = work; this.platform = platform;
        this.rules = rules; this.clock = clock; this.ids = ids;
    }

    public record SaveInput(long expectedRev, String phaseContext, String requestId,
                            Snapshot snapshot, Map<String, Object> layout) { }
    public record ImportInput(long expectedRev, String phaseContext, String requestId, String fileSha256) { }
    @FunctionalInterface
    public interface ImportProjector {
        Snapshot project(Document document, String guideVersion, Phase phase, Snapshot approvedSeed);
    }
    public record PhaseInput(Phase phase, long draftRev, String requestId) { }
    public record SubmitInput(long draftRev, String requestId) { }
    public record DecisionInput(Phase phase, int roundNo, long phaseSourceRev, Decision decision,
                                String reason, Snapshot confirmedSnapshot, String requestId) { }
    public record WorkspaceView(String assignmentId, String taskItemId, Stage stage, Phase phase,
                                String phaseContext, long draftRev, Document document, Snapshot snapshot,
                                Map<String, Object> layout, Instant deadline, List<String> allowedActions,
                                Submission submission, String returnReason) { }
    public record ReviewView(Document document, Round round, List<PhaseSubmission> candidates, boolean ready, Metric metric, int submittedCount) { }
    public record RoundHistory(String roundId, Phase phase, int roundNo, int participantCount, int submittedCount,
                               long phaseSourceRev, ReviewStatus status, boolean current, Metric metric, String reviewerId, String reason, Instant decidedAt) { }
    public record Result(Receipt receipt, boolean replayed) { }
    private record Scope(FormalTask task, Item item, Assignment assignment) { }
    private record Context(Phase phase, Round round, boolean virtual, Snapshot seed) {
        String token() { return phase.name() + ":" + round.id(); }
    }

    public WorkspaceView workspace(String team, String actor, String assignment) {
        return tasks.transaction(() -> {
            Scope s = scope(team, actor, assignment);
            Document doc = document(s);
            var submitted = work.submission(assignment);
            if (submitted.isPresent()) {
                Submission value = submitted.get();
                return new WorkspaceView(assignment, s.item.id(), s.task.stage(), Phase.RELATION,
                        "RELATION:" + value.elementRev(), value.draftRev(), doc, value.snapshot(), value.layout(),
                        s.task.effectiveDeadline(s.item, s.assignment), List.of("VIEW"), value, null);
            }
            Context context = context(s);
            Draft draft = work.draft(assignment).orElse(null);
            boolean current = draft != null && context.token().equals(draft.phaseContext());
            boolean samePhase = draft != null && draft.phaseContext().startsWith(context.phase.name() + ":");
            String feedback = context.phase == Phase.RELATION ? null : work.rounds(s.item.id(), context.phase).stream()
                    .filter(r -> r.status() == ReviewStatus.RETURNED && r.roundNo() < context.round.roundNo())
                    .max(Comparator.comparingInt(Round::roundNo)).map(Round::reason).orElse(null);
            boolean editable = writable(s, clock.instant()) && !collected(context, assignment);
            return new WorkspaceView(assignment, s.item.id(), s.task.stage(), context.phase, context.token(),
                    draft == null ? 0 : draft.rev(), doc, current || samePhase ? draft.snapshot() : forAssignment(context.seed, assignment),
                    current ? draft.layout() : Map.of(), s.task.effectiveDeadline(s.item, s.assignment),
                    editable ? List.of("VIEW", "SAVE", context.phase == Phase.RELATION ? "SUBMIT" : "SUBMIT_PHASE")
                            : List.of("VIEW"), null, feedback);
        });
    }

    public Result save(String team, String actor, String assignment, SaveInput input) {
        if (input == null) throw FormalProblem.invalid("请提供草稿");
        return tasks.transaction(() -> {
            Scope s = scope(team, actor, assignment);
            return mutate(team, actor, "SAVE_DRAFT", input.requestId, FormalTaskService.fingerprint(assignment, input),
                    prior -> sameLegacySave(assignment, input, prior), () -> {
                return persistDraft(s, actor, input.expectedRev, input.phaseContext,
                        c -> input.snapshot, input.layout, "SAVE_FORMAL_DRAFT");
            });
        });
    }

    private boolean sameLegacySave(String assignment, SaveInput input, StoredReceipt prior) {
        if (!FormalTaskService.legacyFingerprint(assignment, input).equals(prior.fingerprint())) return false;
        return work.draft(assignment).filter(d -> Objects.equals(prior.response().draftRev(), d.rev()) &&
                d.rev() - 1 == input.expectedRev() && d.phaseContext().equals(input.phaseContext()) &&
                FormalTaskService.fingerprint(d.snapshot(), d.layout()).equals(
                        FormalTaskService.fingerprint(input.snapshot(), frozenMap(input.layout())))).isPresent();
    }

    public Result importDraft(String team, String actor, String assignment, ImportInput input, ImportProjector projector) {
        if (input == null || input.fileSha256 == null || !input.fileSha256.matches("[a-f0-9]{64}"))
            throw FormalProblem.invalid("请提供有效的交换文件摘要");
        return tasks.transaction(() -> {
            Scope s = scope(team, actor, assignment);
            return mutate(team, actor, "IMPORT_DRAFT", input.requestId, FormalTaskService.fingerprint(assignment, input), () ->
                    persistDraft(s, actor, input.expectedRev, input.phaseContext,
                            c -> projector.project(document(s), s.task.guideVersion(), c.phase, forAssignment(c.seed, assignment)),
                            Map.of(), "IMPORT_FORMAL_DRAFT"));
        });
    }

    private Receipt persistDraft(Scope s, String actor, long expectedRev, String phaseContext,
                                 java.util.function.Function<Context, Snapshot> snapshotFor,
                                 Map<String, Object> layout, String action) {
        Instant now = clock.instant();
        requireWritable(s, now);
        Context c = context(s);
        String assignment = s.assignment.id();
        if (!c.token().equals(phaseContext)) throw conflict("DRAFT_CHANGED", "标注阶段已更新，请重新载入");
        if (collected(c, assignment)) throw FormalProblem.conflict("本轮分步稿已经提交");
        Draft prior = work.draft(assignment).orElse(null);
        long rev = prior == null ? 0 : prior.rev();
        if (expectedRev != rev) throw new FormalProblem(409, "VERSION_CONFLICT", "草稿版本已变更", List.of(), rev);
        Snapshot snapshot = snapshotFor.apply(c);
        validate(s, c, snapshot, assignment, false);
        Draft next = new Draft(assignment, rev + 1, c.token(), snapshot, layout, now);
        if (prior == null) work.insertDraft(next); else work.updateDraft(rev, next);
        if (s.assignment.progress() == Progress.NOT_STARTED)
            tasks.update(s.task, changeProgress(s, Progress.IN_PROGRESS, false));
        platform.audit(actor, s.task.teamId(), assignment, action, now);
        return new Receipt(assignment, assignment, next.rev(), c.phase, c.round.roundNo(),
                c.round.phaseSourceRev(), s.task.stage(), now);
    }

    public Result submitPhase(String team, String actor, String assignment, PhaseInput input) {
        if (input == null) throw FormalProblem.invalid("请提供分步提交参数");
        return tasks.transaction(() -> {
            Scope s = scope(team, actor, assignment);
            return mutate(team, actor, "SUBMIT_PHASE", input.requestId, FormalTaskService.fingerprint(assignment, input), () -> {
                Instant now = clock.instant();
                requireWritable(s, now);
                Context c = context(s);
                if (c.phase == Phase.RELATION || c.phase != input.phase) throw FormalProblem.conflict("当前阶段不可分步提交");
                if (collected(c, assignment)) throw conflict("ALREADY_SUBMITTED", "本轮分步稿已经提交");
                Draft d = requireDraft(assignment, input.draftRev, c);
                validate(s, c, d.snapshot(), assignment, true);
                if (c.virtual) work.insertRound(c.round);
                PhaseSubmission submission = new PhaseSubmission(ids.get(), c.round.id(), assignment,
                        d.rev(), input.requestId, d.snapshot(), now);
                work.insertPhaseSubmission(submission);
                Round collected = c.round.collect();
                work.updateRound(c.round, collected);
                platform.audit(actor, team, assignment, "SUBMIT_" + c.phase, now);
                return new Receipt(submission.id(), assignment, d.rev(), c.phase, collected.roundNo(),
                        collected.phaseSourceRev(), s.task.stage(), now);
            });
        });
    }

    public ReviewView review(String team, String actor, String itemId, Phase phase) {
        return tasks.transaction(() -> reviewView(reviewerScope(team, actor, itemId), phase));
    }

    public List<RoundHistory> phaseHistory(String team, String actor, String itemId, Phase phase) {
        if (phase == null || phase == Phase.RELATION) throw FormalProblem.invalid("仅切分及要素阶段支持复核历史");
        return tasks.transaction(() -> {
            Scope scope = reviewerScope(team, actor, itemId);
            Context current = context(scope);
            return work.rounds(scope.item.id(), phase).stream().map(r -> new RoundHistory(r.id(), r.phase(), r.roundNo(),
                    r.participants().size(), work.phaseSubmissions(r.id()).size(), r.phaseSourceRev(), r.status(),
                    current.phase == phase && current.round.id().equals(r.id()), r.metric(), r.reviewerId(), r.reason(), r.decidedAt())).toList();
        });
    }

    public Result decide(String team, String actor, String itemId, DecisionInput input) {
        if (input == null) throw FormalProblem.invalid("请提供复核参数");
        return tasks.transaction(() -> {
            Scope s = reviewerScope(team, actor, itemId);
            return mutate(team, actor, "PHASE_DECISION", input.requestId, FormalTaskService.fingerprint(itemId, input), () -> {
                if (s.task.stage() != Stage.ANNOTATING || s.item.finalized()) throw FormalProblem.conflict("当前任务不可分步复核");
                ReviewView view = reviewView(s, input.phase);
                Round round = view.round;
                if (round.roundNo() != input.roundNo || round.phaseSourceRev() != input.phaseSourceRev)
                    throw conflict("VERSION_CONFLICT", "分步候选稿已变更");
                if (!view.ready || round.status() != ReviewStatus.OPEN) throw FormalProblem.conflict("本轮候选稿尚未收齐或已经复核");
                if (input.decision == null) throw FormalProblem.invalid("请选择复核结论");
                Snapshot confirmed = null;
                if (input.decision == Decision.PASS) {
                    BigDecimal percent = view.metric.percent();
                    boolean pass = input.phase == Phase.CUT ? percent.compareTo(BigDecimal.TEN) <= 0
                            : percent.compareTo(BigDecimal.valueOf(80)) > 0;
                    if (!pass) throw FormalProblem.conflict("未达到分步通过标准");
                    confirmed = input.confirmedSnapshot;
                    validate(s, context(s), confirmed, itemId, true);
                } else if (input.reason == null || input.reason.isBlank()) {
                    throw FormalProblem.invalid("退回必须说明理由");
                }
                Instant now = clock.instant();
                Round changed = round.decide(input.decision, confirmed, view.metric, actor, input.reason, now);
                work.updateRound(round, changed);
                platform.audit(actor, team, itemId, "REVIEW_" + round.phase() + "_" + input.decision, now);
                return new Receipt(round.id(), null, null, round.phase(), round.roundNo(), round.phaseSourceRev(), s.task.stage(), now);
            });
        });
    }

    public Result submit(String team, String actor, String assignment, SubmitInput input) {
        if (input == null) throw FormalProblem.invalid("请提供正式提交参数");
        return tasks.transaction(() -> {
            Scope s = scope(team, actor, assignment);
            return mutate(team, actor, "FORMAL_SUBMIT", input.requestId, FormalTaskService.fingerprint(assignment, input), () -> {
                Instant now = clock.instant();
                if (work.submission(assignment).isPresent()) throw conflict("ALREADY_SUBMITTED", "正式稿已经提交");
                requireWritable(s, now);
                Context c = context(s);
                if (c.phase != Phase.RELATION) throw FormalProblem.conflict("切分及要素复核尚未完成");
                Draft d = requireDraft(assignment, input.draftRev, c);
                validate(s, c, d.snapshot(), assignment, true);
                Map<String, Object> graph = rules.compile(document(s), d.snapshot());
                if (graph == null) throw new IllegalStateException("Annotation graph compiler returned null");
                FormalTask next = changeProgress(s, Progress.SUBMITTED, true);
                next = next.withStage(next.stageAfterAssignmentChange());
                Submission submission = new Submission(ids.get(), assignment, input.requestId, d.rev(),
                        s.item.revisionId(), s.task.guideVersion(), c.round.id(), d.snapshot(), graph, d.layout(), now, next.stage());
                work.insertSubmission(submission);
                tasks.update(s.task, next);
                platform.audit(actor, team, assignment, "FORMAL_SUBMIT", now);
                return new Receipt(submission.id(), assignment, d.rev(), c.phase, c.round.roundNo(),
                        c.round.phaseSourceRev(), next.stage(), now);
            });
        });
    }

    private ReviewView reviewView(Scope s, Phase phase) {
        if (phase == null || phase == Phase.RELATION) throw FormalProblem.invalid("仅切分及要素阶段支持分步复核");
        Context c = context(s);
        Round round = c.phase == phase ? c.round : work.latestRound(s.item.id(), phase)
                .filter(r -> r.status() == ReviewStatus.PASSED).orElseThrow(() -> FormalProblem.conflict("本阶段尚不可复核"));
        List<PhaseSubmission> candidates = work.phaseSubmissions(round.id());
        boolean ready = round.participants().size() >= 2 &&
                candidates.stream().map(PhaseSubmission::assignmentId).collect(java.util.stream.Collectors.toSet())
                        .equals(new HashSet<>(round.participants()));
        Metric metric = round.metric();
        if (ready && metric == null) {
            metric = rules.compare(document(s), phase, s.task.guideVersion(), candidates.stream().map(PhaseSubmission::snapshot).toList());
            if (metric == null || metric.version() == null || metric.percent() == null ||
                    metric.percent().signum() < 0 || metric.percent().compareTo(BigDecimal.valueOf(100)) > 0)
                throw new IllegalStateException("Invalid annotation metric");
        }
        // Until the round is collected, show progress only, including for a curator who also annotates.
        return new ReviewView(document(s), round, ready ? candidates : List.of(), ready, metric, candidates.size());
    }

    private Context context(Scope s) {
        Optional<Round> cut = work.latestRound(s.item.id(), Phase.CUT);
        if (cut.isEmpty() || cut.get().status() != ReviewStatus.PASSED)
            return openContext(s, Phase.CUT, cut, new Snapshot(s.item.id(), s.item.revisionId(), s.task.guideVersion(), List.of(), List.of()));
        Optional<Round> element = work.latestRound(s.item.id(), Phase.ELEMENT);
        if (element.isEmpty() || element.get().status() != ReviewStatus.PASSED)
            return openContext(s, Phase.ELEMENT, element, cut.get().confirmedSnapshot());
        return new Context(Phase.RELATION, element.get(), false, element.get().confirmedSnapshot());
    }

    private Context openContext(Scope s, Phase phase, Optional<Round> latest, Snapshot seed) {
        List<String> participants = s.item.activeAssignments().stream().map(Assignment::id).sorted().toList();
        if (latest.isPresent() && latest.get().status() == ReviewStatus.OPEN && latest.get().participants().equals(participants))
            return new Context(phase, latest.get(), false, seed);
        int number = latest.map(r -> r.roundNo() + 1).orElse(1);
        String key = FormalTaskService.fingerprint(s.item.id(), phase, number, participants);
        String id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
        return new Context(phase, new Round(id, s.item.id(), phase, number, participants,
                0, ReviewStatus.OPEN, null, null, null, null, null), true, seed);
    }

    private boolean collected(Context c, String assignment) {
        return c.phase != Phase.RELATION && !c.virtual &&
                work.phaseSubmissions(c.round.id()).stream().anyMatch(p -> p.assignmentId().equals(assignment));
    }

    private Draft requireDraft(String assignment, long rev, Context c) {
        Draft d = work.draft(assignment).orElseThrow(() -> conflict("DRAFT_CHANGED", "请先保存本阶段草稿"));
        if (d.rev() != rev || !c.token().equals(d.phaseContext()))
            throw new FormalProblem(409, "DRAFT_CHANGED", "草稿版本或阶段已变更", List.of(), d.rev());
        return d;
    }

    private void validate(Scope s, Context c, Snapshot snapshot, String scopeId, boolean complete) {
        if (snapshot == null || !scopeId.equals(snapshot.scopeId()) ||
                !s.item.revisionId().equals(snapshot.revisionId()) || !s.task.guideVersion().equals(snapshot.guideVersion()))
            throw FormalProblem.invalid("标注所属范围、文书版本或指南版本不匹配");
        Document doc = document(s);
        validateElementRanges(doc, snapshot);
        if (c.phase != Phase.RELATION && !snapshot.relations().isEmpty()) throw FormalProblem.invalid("当前阶段不可标注关系");
        if (c.phase == Phase.ELEMENT && !boundaries(snapshot).equals(boundaries(c.seed)))
            throw FormalProblem.invalid("要素标注必须沿用已复核切分");
        if (c.phase == Phase.RELATION && !snapshot.elements().equals(c.seed.elements()))
            throw FormalProblem.invalid("关系标注必须沿用已复核要素");
        List<Issue> issues = rules.validate(doc, snapshot, c.phase, complete);
        if (!issues.isEmpty()) throw new FormalProblem(422, "INVALID_ARGUMENT", "标注未通过规则校验", issues, null);
    }

    private static Map<String, Range> boundaries(Snapshot s) {
        Map<String, Range> result = new HashMap<>();
        s.elements().forEach(e -> result.put(e.id(), new Range(e.start(), e.end())));
        return result;
    }

    private static Snapshot forAssignment(Snapshot seed, String assignment) {
        return new Snapshot(assignment, seed.revisionId(), seed.guideVersion(), seed.elements(), seed.relations());
    }

    private Document document(Scope s) {
        Document d = rules.document(s.task.teamId(), s.item.revisionId())
                .orElseThrow(() -> new IllegalStateException("Frozen document revision unavailable"));
        if (d == null || !s.item.revisionId().equals(d.revisionId()) || d.text() == null || d.reasonRange() == null ||
                d.reasonRange().start() < 0 || d.reasonRange().end() > d.text().length() ||
                d.reasonRange().start() >= d.reasonRange().end())
            throw new IllegalStateException("Frozen document revision unavailable");
        return d;
    }

    private FormalTask changeProgress(Scope s, Progress progress, boolean candidatesChanged) {
        List<Assignment> updated = s.item.assignments().stream().map(a -> a.id().equals(s.assignment.id())
                ? a.withProgress(progress) : a).toList();
        return s.task.withItem(s.item.withAssignments(updated, candidatesChanged));
    }

    private Scope scope(String team, String actor, String assignment) {
        role(team, actor, ANNOTATOR);
        FormalTask t = tasks.lockTask(team, tasks.findTaskIdByAssignment(team, assignment)
                .orElseThrow(FormalProblem::forbidden)).orElseThrow(FormalProblem::forbidden);
        for (Item item : t.items()) for (Assignment a : item.assignments())
            if (a.id().equals(assignment) && a.active() && a.userId().equals(actor) && t.stage() != Stage.DRAFT)
                return new Scope(t, item, a);
        throw FormalProblem.forbidden();
    }

    private Scope reviewerScope(String team, String actor, String itemId) {
        role(team, actor, CURATOR);
        FormalTask t = tasks.lockTask(team, tasks.findTaskIdByItem(team, itemId)
                .orElseThrow(FormalProblem::forbidden)).orElseThrow(FormalProblem::forbidden);
        return t.items().stream().filter(i -> i.id().equals(itemId) && actor.equals(i.finalCuratorId()) &&
                t.curatorIds().contains(actor) && t.stage() != Stage.DRAFT).findFirst()
                .map(i -> new Scope(t, i, null)).orElseThrow(FormalProblem::forbidden);
    }

    private void role(String team, String actor, FormalPlatformAccess.Role role) {
        if (actor == null || actor.isBlank()) throw new FormalProblem(401, "UNAUTHENTICATED", "请先登录");
        if (!platform.lockedRoles(team, actor, FormalPlatformAccess.MembershipLock.SHARED).contains(role)) throw FormalProblem.forbidden();
    }

    private static boolean writable(Scope s, Instant now) {
        return s.task.stage() == Stage.ANNOTATING && !s.item.finalized() &&
                s.assignment.progress() != Progress.SUBMITTED && now.isBefore(s.task.effectiveDeadline(s.item, s.assignment));
    }

    private static void requireWritable(Scope s, Instant now) {
        if (!now.isBefore(s.task.effectiveDeadline(s.item, s.assignment))) throw new FormalProblem(422, "EXPIRED", "指派已截止");
        if (!writable(s, now)) throw FormalProblem.conflict("当前指派不可编辑");
    }

    private Result mutate(String team, String actor, String operation, String requestId, String fingerprint, Supplier<Receipt> action) {
        return mutate(team, actor, operation, requestId, fingerprint, prior -> false, action);
    }

    private Result mutate(String team, String actor, String operation, String requestId, String fingerprint,
                          java.util.function.Predicate<StoredReceipt> legacyMatch, Supplier<Receipt> action) {
        if (requestId == null || requestId.isBlank() || requestId.length() > 128) throw FormalProblem.invalid("请求号无效");
        ReceiptKey key = new ReceiptKey(team, actor, operation, requestId);
        Optional<StoredReceipt> prior = work.lockRequest(key, fingerprint);
        if (prior.isPresent()) {
            if (!fingerprint.equals(prior.get().fingerprint()) && !legacyMatch.test(prior.get()))
                throw conflict("REQUEST_CONFLICT", "请求号已用于不同参数或历史回执无法核对，请刷新稿件");
            return new Result(prior.get().response(), true);
        }
        Receipt result = action.get();
        work.completeRequest(key, fingerprint, result);
        return new Result(result, false);
    }

    private static FormalProblem conflict(String code, String text) { return new FormalProblem(409, code, text); }
}
