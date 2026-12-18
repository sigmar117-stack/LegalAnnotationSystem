package cn.edu.nju.legal.formal;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalReview.*;
import cn.edu.nju.legal.formal.FormalWorkspace.Document;
import cn.edu.nju.legal.formal.FormalWorkspace.Snapshot;
import cn.edu.nju.legal.formal.FormalWorkspace.Submission;
import cn.edu.nju.legal.formal.FormalWorkspace.Issue;
import cn.edu.nju.legal.formal.FormalWorkspace.ReceiptKey;
import static cn.edu.nju.legal.formal.FormalPlatformAccess.Role.*;

/** Review, resolution and finalization share the task lock with submission and reassignment. */
public final class FormalReviewService {
    private final FormalTaskStore tasks;
    private final FormalWorkspaceStore work;
    private final FormalReviewStore review;
    private final FormalPlatformAccess platform;
    private final FormalAnnotationAccess rules;
    private final Clock clock;
    private final Supplier<String> ids;

    public FormalReviewService(FormalTaskStore tasks, FormalWorkspaceStore work, FormalReviewStore review,
                               FormalPlatformAccess platform, FormalAnnotationAccess rules, Clock clock) {
        this(tasks, work, review, platform, rules, clock, () -> UUID.randomUUID().toString());
    }

    public FormalReviewService(FormalTaskStore tasks, FormalWorkspaceStore work, FormalReviewStore review,
                               FormalPlatformAccess platform, FormalAnnotationAccess rules, Clock clock, Supplier<String> ids) {
        this.tasks = tasks; this.work = work; this.review = review; this.platform = platform;
        this.rules = rules; this.clock = clock; this.ids = ids;
    }

    public record SaveInput(long expectedRev, long sourceSetRev, String requestId, Snapshot snapshot,
                            List<SourceInput> sources, Map<String, Object> layout) { }
    public record DisputeInput(long sourceSetRev, String entryRef, DisputeKind kind, List<Opinion> opinions, String requestId) { }
    public record ResolutionInput(Long sourceSetRev, String decision, String expertRef, String reason, String requestId) { }
    public record FinalInput(long reviewRev, long sourceSetRev, String requestId) { }
    public record ReviewView(String taskItemId, Stage stage, Document document, long draftRev, long sourceSetRev,
                             Long draftSourceSetRev, Snapshot snapshot, List<Source> sources, Map<String, Object> layout,
                             List<Dispute> disputes, List<String> allowedActions, FinalRecord finalRecord) { }
    public record Result(Receipt receipt, boolean replayed) { }
    public record FinalSummary(String finalId, String taskId, String taskItemId, String title, String revisionId,
                               String guideVersion, Instant finalizedAt, Stage stage, boolean exportable) { }
    public record FinalPage(List<FinalSummary> finals, int total) { }
    public record FinalView(FinalSummary summary, Document document, Snapshot snapshot, Map<String, Object> graph,
                            Map<String, Object> layout, List<String> allowedActions) { }
    public record HistoricalSubmission(String userId, boolean active, Submission submission) { }
    private record Scope(FormalTask task, Item item) { }

    public FinalPage finals(String team, String actor, String taskId, int page, int size) {
        if (page < 1 || size < 1 || size > 200) throw FormalProblem.invalid("分页参数无效");
        return tasks.transaction(() -> {
            Set<FormalPlatformAccess.Role> roles = platform.lockedRoles(team, actor, FormalPlatformAccess.MembershipLock.SHARED);
            if (roles.isEmpty()) throw FormalProblem.forbidden();
            List<FinalSummary> results = new ArrayList<>();
            List<String> ids = tasks.findByTeam(team).stream().filter(t -> taskId == null || taskId.equals(t.id()))
                    .map(FormalTask::id).sorted().toList();
            if (taskId != null && ids.isEmpty()) throw FormalProblem.forbidden();
            for (String id : ids) {
                FormalTask task = tasks.lockTask(team, id).orElseThrow(FormalProblem::forbidden);
                if (taskId != null && task.items().stream().noneMatch(i -> mayReadFinal(task, i, actor, roles)))
                    throw FormalProblem.forbidden();
                for (Item item : task.items()) {
                    if (item.finalized() && mayReadFinal(task, item, actor, roles)) {
                        FinalRecord record = review.finalRecord(item.id()).orElseThrow(() -> new IllegalStateException("Finalized item missing record"));
                        results.add(summary(team, task, item, record, roles));
                    }
                }
            }
            results.sort(Comparator.comparing(FinalSummary::finalizedAt).reversed().thenComparing(FinalSummary::finalId));
            int start = (int)Math.min((long)(page - 1) * size, results.size());
            return new FinalPage(List.copyOf(results.subList(start, Math.min(start + size, results.size()))), results.size());
        });
    }

    public FinalView finalView(String team, String actor, String finalId) {
        return tasks.transaction(() -> {
            Set<FormalPlatformAccess.Role> roles = platform.lockedRoles(team, actor, FormalPlatformAccess.MembershipLock.SHARED);
            if (roles.isEmpty()) throw FormalProblem.forbidden();
            String itemId = review.findItemByFinalId(team, finalId).orElseThrow(FormalProblem::forbidden);
            FormalTask task = tasks.lockTask(team, tasks.findTaskIdByItem(team, itemId)
                    .orElseThrow(FormalProblem::forbidden)).orElseThrow(FormalProblem::forbidden);
            Item item = task.items().stream().filter(i -> i.id().equals(itemId) && i.finalized() &&
                    mayReadFinal(task, i, actor, roles)).findFirst().orElseThrow(FormalProblem::forbidden);
            FinalRecord record = review.finalRecord(itemId).filter(r -> r.id().equals(finalId)).orElseThrow(FormalProblem::forbidden);
            return new FinalView(summary(team, task, item, record, roles), document(new Scope(task, item)),
                    record.snapshot(), record.graph(), record.layout(), List.of("VIEW"));
        });
    }

    private static boolean mayReadFinal(FormalTask task, Item item, String actor, Set<FormalPlatformAccess.Role> roles) {
        return roles.contains(ADMIN) || (roles.contains(CURATOR) && task.curatorIds().contains(actor)) ||
                (roles.contains(ANNOTATOR) && item.activeAssignments().stream().anyMatch(a -> a.userId().equals(actor)));
    }

    private FinalSummary summary(String team, FormalTask task, Item item, FinalRecord record, Set<FormalPlatformAccess.Role> roles) {
        String title = platform.revision(team, item.revisionId()).orElseThrow(FormalProblem::forbidden).title();
        return new FinalSummary(record.id(), task.id(), item.id(), title, record.revisionId(), record.guideVersion(),
                record.finalizedAt(), task.stage(), roles.contains(ADMIN) && task.stage() == Stage.OUTPUT);
    }

    public CandidateView candidates(String team, String actor, String itemId) {
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            requireCollected(scope);
            List<Candidate> candidates = loadCandidates(scope);
            return new CandidateView(itemId, scope.item.sourceSetRev(), candidates, differences(scope, candidates));
        });
    }

    public ReviewView workspace(String team, String actor, String itemId) {
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            Document document = document(scope);
            if (scope.item.finalized()) {
                FinalRecord record = review.finalRecord(itemId).orElseThrow(() -> new IllegalStateException("Finalized item missing record"));
                return new ReviewView(itemId, scope.task.stage(), document, record.reviewRev(), record.sourceSetRev(),
                        record.sourceSetRev(), record.snapshot(), record.sources(), record.layout(), record.disputes(),
                        List.of("VIEW"), record);
            }
            requireCollected(scope);
            ReviewDraft draft = review.latestDraft(itemId).orElse(null);
            Snapshot snapshot = draft == null ? new Snapshot(itemId, scope.item.revisionId(), scope.task.guideVersion(),
                    List.of(), List.of()) : draft.snapshot();
            List<String> actions = new ArrayList<>(List.of("VIEW", "SAVE", "DISPUTE", "RESOLVE_DISPUTE"));
            List<Dispute> disputes = review.disputes(itemId);
            if (actor.equals(scope.item.finalCuratorId()) && draft != null && draft.sourceSetRev() == scope.item.sourceSetRev()
                    && disputes.stream().noneMatch(d -> d.status() == DisputeStatus.OPEN))
                actions.add("FINALIZE");
            return new ReviewView(itemId, scope.task.stage(), document, draft == null ? 0 : draft.rev(), scope.item.sourceSetRev(),
                    draft == null ? null : draft.sourceSetRev(), snapshot, draft == null ? List.of() : draft.sources(),
                    draft == null ? Map.of() : draft.layout(), disputes, List.copyOf(actions), null);
        });
    }

    public Result save(String team, String actor, String itemId, SaveInput input) {
        if (input == null) throw FormalProblem.invalid("请提供裁定稿");
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            return mutate(team, actor, "SAVE_REVIEW", input.requestId(), FormalTaskService.fingerprint(itemId, input),
                    prior -> sameLegacySave(itemId, input, prior), () -> {
                requireWritable(scope);
                requireSource(scope, input.sourceSetRev());
                ReviewDraft prior = review.latestDraft(itemId).orElse(null);
                long rev = prior == null ? 0 : prior.rev();
                if (rev != input.expectedRev()) throw draftChanged(rev);
                List<Candidate> candidates = loadCandidates(scope);
                validate(scope, input.snapshot(), false);
                FormalReviewSources.validate(input.snapshot(), input.sources(), candidates);
                Instant now = clock.instant();
                List<Source> sources = FormalReviewSources.record(input.snapshot(), input.sources(), prior,
                        input.sourceSetRev(), actor, now);
                ReviewDraft next = new ReviewDraft(itemId, rev + 1, scope.item.sourceSetRev(),
                        input.snapshot(), sources, input.layout(), actor, now);
                review.insertDraft(next);
                platform.audit(actor, team, itemId, "SAVE_REVIEW", now);
                return new Receipt(itemId, next.rev(), next.sourceSetRev(), null, scope.task.stage(), now);
            });
        });
    }

    private boolean sameLegacySave(String itemId, SaveInput input, StoredReceipt prior) {
        if (prior.response().reviewRev() == null ||
                !FormalTaskService.legacyFingerprint(itemId, input).equals(prior.fingerprint())) return false;
        return review.draftAt(itemId, prior.response().reviewRev()).filter(d -> d.rev() - 1 == input.expectedRev() &&
                d.sourceSetRev() == input.sourceSetRev() &&
                FormalTaskService.fingerprint(d.snapshot(), d.sources().stream().map(Source::input).toList(), d.layout())
                        .equals(FormalTaskService.fingerprint(input.snapshot(), input.sources(), FormalWorkspace.frozenMap(input.layout())))).isPresent();
    }

    public List<ReviewDraft> history(String team, String actor, String itemId) {
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            if (!scope.item.finalized()) requireCollected(scope);
            return review.draftHistory(itemId);
        });
    }

    public List<HistoricalSubmission> submissionHistory(String team, String actor, String itemId) {
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            if (!scope.item.finalized()) requireCollected(scope);
            List<HistoricalSubmission> history = new ArrayList<>();
            for (Assignment assignment : scope.item.assignments())
                work.submission(assignment.id()).ifPresent(s ->
                        history.add(new HistoricalSubmission(assignment.userId(), assignment.active(), s)));
            return List.copyOf(history);
        });
    }

    public Result dispute(String team, String actor, String itemId, DisputeInput input) {
        if (input == null) throw FormalProblem.invalid("请提供争议内容");
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            return mutate(team, actor, "CREATE_DISPUTE", input.requestId(), FormalTaskService.fingerprint(itemId, input), () -> {
                requireWritable(scope);
                requireSource(scope, input.sourceSetRev());
                if (input.kind() == null || !hasText(input.entryRef()) || input.opinions() == null || input.opinions().isEmpty()
                        || input.opinions().stream().anyMatch(o -> o == null || !hasText(o.participantRef()) || !hasText(o.text())))
                    throw FormalProblem.invalid("争议须包含类型、定位和参与意见");
                requireEntry(scope, input.entryRef());
                Instant now = clock.instant();
                Dispute dispute = new Dispute(ids.get(), itemId, scope.item.sourceSetRev(), input.entryRef(),
                        input.kind(), input.opinions(), actor, now, DisputeStatus.OPEN, null);
                review.insertDispute(dispute);
                platform.audit(actor, team, itemId, "CREATE_DISPUTE", now);
                return new Receipt(dispute.id(), null, dispute.sourceSetRev(), dispute.status(), scope.task.stage(), now);
            });
        });
    }

    public Result resolve(String team, String actor, String itemId, String disputeId, ResolutionInput input) {
        if (input == null) throw FormalProblem.invalid("请提供争议处理结论");
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            return mutate(team, actor, "RESOLVE_DISPUTE", input.requestId(), FormalTaskService.fingerprint(itemId, disputeId, input), () -> {
                requireWritable(scope);
                if (input.sourceSetRev() == null) throw FormalProblem.invalid("请提供当前候选版本");
                requireSource(scope, input.sourceSetRev());
                Dispute dispute = review.disputes(itemId).stream().filter(d -> d.id().equals(disputeId)).findFirst()
                        .orElseThrow(FormalProblem::forbidden);
                if (dispute.status() != DisputeStatus.OPEN) throw FormalProblem.conflict("争议已处理");
                if (!hasText(input.decision()) || !hasText(input.reason()) ||
                        (dispute.kind() == DisputeKind.CORE && !hasText(input.expertRef())))
                    throw FormalProblem.invalid("请记录结论及理由，核心争议须填写专家或项目负责人");
                Instant now = clock.instant();
                Resolution resolution = new Resolution(input.decision(), input.expertRef(), input.reason(), actor,
                        scope.task.guideVersion(), scope.item.sourceSetRev(), now);
                Dispute changed = dispute.resolve(resolution);
                review.resolveDispute(dispute, changed);
                platform.audit(actor, team, itemId, "RESOLVE_DISPUTE", now);
                return new Receipt(dispute.id(), null, scope.item.sourceSetRev(), changed.status(), scope.task.stage(), now);
            });
        });
    }

    public Result finalizeItem(String team, String actor, String itemId, FinalInput input) {
        if (input == null) throw FormalProblem.invalid("请提供定稿参数");
        return tasks.transaction(() -> {
            Scope scope = scope(team, actor, itemId);
            if (!actor.equals(scope.item.finalCuratorId())) throw FormalProblem.forbidden();
            return mutate(team, actor, "FINALIZE", input.requestId(), FormalTaskService.fingerprint(itemId, input), () -> {
                requireWritable(scope);
                requireSource(scope, input.sourceSetRev());
                ReviewDraft draft = review.latestDraft(itemId).orElseThrow(() -> draftChanged(0));
                requireSource(scope, draft.sourceSetRev());
                if (draft.rev() != input.reviewRev()) throw draftChanged(draft.rev());
                List<Dispute> disputes = review.disputes(itemId);
                if (disputes.stream().anyMatch(d -> d.status() == DisputeStatus.OPEN))
                    throw FormalProblem.conflict("仍有未处理争议，不能定稿");
                List<Candidate> candidates = loadCandidates(scope);
                validate(scope, draft.snapshot(), true);
                FormalReviewSources.validate(draft.snapshot(), draft.sources().stream().map(Source::input).toList(), candidates);
                Map<String, Object> graph = rules.compile(document(scope), draft.snapshot());
                if (graph == null) throw new IllegalStateException("Annotation graph compiler returned null");
                FormalTask next = scope.task.withItem(scope.item.finalizeItem());
                if (next.items().stream().allMatch(Item::finalized)) next = next.withStage(Stage.OUTPUT);
                Instant now = clock.instant();
                FinalRecord record = new FinalRecord(ids.get(), itemId, draft.rev(), draft.sourceSetRev(),
                        scope.item.revisionId(), scope.task.guideVersion(), draft.snapshot(), graph, draft.layout(),
                        draft.sources(), candidates.stream().map(c -> c.submission().id()).toList(), disputes, actor, now, next.stage());
                review.insertFinal(record);
                tasks.update(scope.task, next);
                platform.audit(actor, team, itemId, "FINALIZE", now);
                return new Receipt(record.id(), draft.rev(), draft.sourceSetRev(), null, next.stage(), now);
            });
        });
    }

    private Scope scope(String team, String actor, String itemId) {
        if (!hasText(actor)) throw new FormalProblem(401, "UNAUTHENTICATED", "请先登录");
        if (!platform.lockedRoles(team, actor, FormalPlatformAccess.MembershipLock.SHARED).contains(CURATOR))
            throw FormalProblem.forbidden();
        FormalTask task = tasks.lockTask(team, tasks.findTaskIdByItem(team, itemId)
                .orElseThrow(FormalProblem::forbidden)).orElseThrow(FormalProblem::forbidden);
        if (!task.curatorIds().contains(actor)) throw FormalProblem.forbidden();
        Item item = task.items().stream().filter(i -> i.id().equals(itemId)).findFirst().orElseThrow(FormalProblem::forbidden);
        return new Scope(task, item);
    }

    private static void requireCollected(Scope scope) {
        if (scope.task.stage() != Stage.REVIEWING && scope.task.stage() != Stage.OUTPUT)
            throw FormalProblem.conflict("全任务尚未收齐正式稿");
    }
    private static void requireWritable(Scope scope) {
        if (scope.task.stage() != Stage.REVIEWING || scope.item.finalized())
            throw FormalProblem.conflict("任务尚未收齐或篇目已经定稿");
    }
    private static void requireSource(Scope scope, long rev) {
        if (rev != scope.item.sourceSetRev())
            throw new FormalProblem(409, "SOURCE_CHANGED", "候选集合已改变，请重新比对", List.of(), null, scope.item.sourceSetRev());
    }
    private static FormalProblem draftChanged(long current) {
        return new FormalProblem(409, "DRAFT_CHANGED", "裁定稿已变更，请重新加载", List.of(), current);
    }

    private List<Candidate> loadCandidates(Scope scope) {
        List<Assignment> active = scope.item.activeAssignments();
        if (active.stream().map(Assignment::userId).distinct().count() < 2 ||
                active.stream().anyMatch(a -> a.progress() != Progress.SUBMITTED))
            throw FormalProblem.conflict("篇目有效正式稿未收齐");
        return active.stream().sorted(Comparator.comparing(Assignment::id)).map(a -> {
            Submission s = work.submission(a.id()).orElseThrow(() -> new IllegalStateException("Submitted assignment missing snapshot"));
            if (!a.id().equals(s.assignmentId()) || !scope.item.revisionId().equals(s.revisionId()) ||
                    !scope.task.guideVersion().equals(s.guideVersion()))
                throw new IllegalStateException("Submission does not match frozen task revision");
            return new Candidate(a.userId(), s);
        }).toList();
    }

    private DifferenceReport differences(Scope scope, List<Candidate> candidates) {
        DifferenceReport result = rules.differences(document(scope), candidates.stream().map(Candidate::submission).toList());
        if (result == null || !hasText(result.ruleVersion())) throw new IllegalStateException("Annotation difference report unavailable");
        Map<String, Snapshot> originals = new HashMap<>();
        candidates.forEach(c -> originals.put(c.submission().id(), c.submission().snapshot()));
        Set<String> seen = new HashSet<>();
        for (Difference difference : result.differences()) {
            if (!hasText(difference.id()) || !seen.add(difference.id()) || difference.kind() == null ||
                    difference.entries().stream().anyMatch(e -> !hasText(e.entryId()) || !originals.containsKey(e.submissionId()) ||
                            !FormalReviewSources.contains(originals.get(e.submissionId()), e.entryId())))
                throw new IllegalStateException("Annotation difference report contains invalid candidate references");
        }
        return result;
    }

    private void requireEntry(Scope scope, String entry) {
        var draft = review.latestDraft(scope.item.id()).filter(d -> d.sourceSetRev() == scope.item.sourceSetRev());
        if (draft.isPresent() && FormalReviewSources.contains(draft.get().snapshot(), entry)) return;
        List<Candidate> candidates = loadCandidates(scope);
        boolean sourceEntry = candidates.stream().anyMatch(c -> {
            String prefix = c.submission().id() + ":";
            return entry.startsWith(prefix) && FormalReviewSources.contains(c.submission().snapshot(), entry.substring(prefix.length()));
        });
        if (!sourceEntry && differences(scope, candidates).differences().stream().noneMatch(d -> d.id().equals(entry)))
            throw FormalProblem.invalid("争议定位须指向当前裁定条目、候选条目或差异");
    }

    private Document document(Scope scope) {
        return rules.document(scope.task.teamId(), scope.item.revisionId())
                .filter(d -> scope.item.revisionId().equals(d.revisionId()) && d.text() != null && d.reasonRange() != null
                        && d.reasonRange().start() >= 0 && d.reasonRange().end() <= d.text().length()
                        && d.reasonRange().start() < d.reasonRange().end())
                .orElseThrow(() -> new IllegalStateException("Frozen document revision unavailable"));
    }

    private void validate(Scope scope, Snapshot snapshot, boolean complete) {
        if (snapshot == null || !scope.item.id().equals(snapshot.scopeId()) ||
                !scope.item.revisionId().equals(snapshot.revisionId()) || !scope.task.guideVersion().equals(snapshot.guideVersion()))
            throw FormalProblem.invalid("裁定稿范围、正文或指南版本不匹配");
        Document document = document(scope);
        FormalWorkspace.validateElementRanges(document, snapshot);
        List<Issue> issues = rules.validate(document, snapshot, FormalWorkspace.Phase.RELATION, complete);
        if (!issues.isEmpty()) throw new FormalProblem(422, "INVALID_ARGUMENT", "裁定稿未通过标注校验", issues, null);
    }

    private Result mutate(String team, String actor, String operation, String requestId, String fingerprint, Supplier<Receipt> action) {
        return mutate(team, actor, operation, requestId, fingerprint, prior -> false, action);
    }

    private Result mutate(String team, String actor, String operation, String requestId, String fingerprint,
                          java.util.function.Predicate<StoredReceipt> legacyMatch, Supplier<Receipt> action) {
        if (!hasText(requestId) || requestId.length() > 128) throw FormalProblem.invalid("请求号无效");
        ReceiptKey key = new ReceiptKey(team, actor, operation, requestId);
        Optional<StoredReceipt> prior = review.lockRequest(key, fingerprint);
        if (prior.isPresent()) {
            if (!fingerprint.equals(prior.get().fingerprint()) && !legacyMatch.test(prior.get()))
                throw new FormalProblem(409, "REQUEST_CONFLICT", "请求号已用于不同参数或历史回执无法核对，请刷新裁定稿");
            return new Result(prior.get().response(), true);
        }
        Receipt result = action.get();
        review.completeRequest(key, fingerprint, result);
        return new Result(result, false);
    }

    static boolean hasText(String value) { return value != null && !value.isBlank(); }
}
