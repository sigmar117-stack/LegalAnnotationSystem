package cn.edu.nju.legal.formal;

import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalPlatformAccess.Role.*;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** Use-case service. The caller supplies the authenticated formal-domain actor. */
public final class FormalTaskService {
    private final FormalTaskStore store;
    private final FormalPlatformAccess platform;
    private final Clock clock;
    private final Supplier<String> ids;

    public FormalTaskService(FormalTaskStore store, FormalPlatformAccess platform, Clock clock) {
        this(store, platform, clock, () -> UUID.randomUUID().toString());
    }

    public FormalTaskService(FormalTaskStore store, FormalPlatformAccess platform, Clock clock,
                             Supplier<String> ids) {
        this.store = Objects.requireNonNull(store);
        this.platform = Objects.requireNonNull(platform);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
    }

    public record ItemInput(String revisionId, Instant deadline, String finalCuratorId,
                            List<String> annotatorIds) { }
    public record CreateInput(String name, String guideVersion, Instant deadline, String defaultCuratorId,
                              List<String> curatorIds, List<ItemInput> items, String requestId) { }
    public record AddAssignment(String userId, Instant deadline, String replacesAssignmentId) {
        public AddAssignment(String userId, Instant deadline) { this(userId, deadline, null); }
    }
    public record DeadlineUpdate(String assignmentId, Instant deadline) { }
    public record AdjustInput(List<AddAssignment> add, List<String> removeAssignmentIds,
                              List<DeadlineUpdate> deadlineUpdates, String requestId) { }
    public record CuratorHandoffInput(String fromUserId, String toUserId, String reason, String requestId) { }
    public record CuratorResponsibility(String taskId, String taskName, Stage stage, List<String> finalItemIds) { }
    public record MemberHandoff(List<AssignmentView> assignments, List<CuratorResponsibility> curatorResponsibilities) { }
    public record Mutation(FormalTask task, boolean replayed) { }
    public record AssignmentView(String assignmentId, String taskItemId, String taskId,
                                 String documentTitle, String revisionId, String guideVersion,
                                 Progress progress, Instant effectiveDeadline, List<String> allowedActions) { }
    public record ItemView(String taskItemId, String revisionId, String documentTitle, Instant deadline,
                           String finalCuratorId, boolean finalized,
                           int assigned, int submitted, List<Assignment> assignments) { }
    public record TaskView(String taskId, String name, String guideVersion, Instant deadline,
                           Stage stage, List<String> curatorIds, List<ItemView> items) { }

    public Mutation create(String teamId, String actorId, CreateInput input) {
        if (input == null) throw FormalProblem.invalid("请提供任务配置");
        return mutate(teamId, actorId, "CREATE", input.requestId(), fingerprint(input), () -> {
            if (input.name() == null || input.name().isBlank() || input.name().length() > 200) {
                throw FormalProblem.invalid("任务名称不能为空且最多200字符");
            }
            requireIdentifier(input.guideVersion(), "指南版本", 128);
            if (!platform.guideAvailable(teamId, input.guideVersion())) throw FormalProblem.invalid("指南版本不可用");
            if (input.deadline() == null || !clock.instant().isBefore(input.deadline())) throw FormalProblem.invalid("请设置有效的任务截止时间");
            List<String> curators = distinct(input.curatorIds(), "裁定员");
            if (input.defaultCuratorId() == null || !curators.contains(input.defaultCuratorId())) throw FormalProblem.invalid("请选择有效默认裁定员");
            curators.forEach(user -> requireRole(teamId, user, CURATOR));
            if (input.items() == null || input.items().isEmpty()) throw FormalProblem.invalid("至少选择一篇文书");
            Set<String> seenRevisions = new HashSet<>();
            List<Item> items = new ArrayList<>();
            for (ItemInput item : input.items()) {
                if (item == null) throw FormalProblem.invalid("任务篇目不能为空");
                requireIdentifier(item.revisionId(), "正文修订号", 128);
                if (!seenRevisions.add(item.revisionId())) throw FormalProblem.invalid("任务中正文修订不可重复");
                requireDocument(teamId, item.revisionId(), true);
                String finalCurator = item.finalCuratorId() == null ? input.defaultCuratorId() : item.finalCuratorId();
                if (!curators.contains(finalCurator)) throw FormalProblem.invalid("最终负责人必须属于任务裁定员");
                List<Assignment> assignments = distinct(item.annotatorIds(), "标注员").stream().map(user -> {
                    requireRole(teamId, user, ANNOTATOR);
                    return new Assignment(ids.get(), user, null, true, Progress.NOT_STARTED, null);
                }).toList();
                items.add(new Item(ids.get(), item.revisionId(), item.deadline(), finalCurator, 0, false, assignments));
            }
            FormalTask task = new FormalTask(ids.get(), teamId, input.name(), input.guideVersion(), input.deadline(),
                    Stage.DRAFT, actorId, clock.instant(), curators, items);
            store.insert(task);
            platform.audit(actorId, teamId, task.id(), "CREATE_TASK", clock.instant());
            return task;
        });
    }

    public Mutation start(String teamId, String actorId, String taskId, String requestId) {
        requireIdentifier(taskId, "任务号", 64);
        return mutate(teamId, actorId, "START", requestId, fingerprint(taskId), () -> {
            FormalTask task = lock(teamId, taskId);
            if (task.stage() != Stage.DRAFT) throw FormalProblem.conflict("只有草稿任务可以启动");
            if (!platform.guideAvailable(teamId, task.guideVersion())) throw FormalProblem.invalid("指南版本不可用");
            task.curatorIds().forEach(user -> requireRole(teamId, user, CURATOR));
            Instant now = clock.instant();
            for (Item item : task.items()) {
                requireDocument(teamId, item.revisionId(), true);
                if (!task.curatorIds().contains(item.finalCuratorId())) throw FormalProblem.invalid("缺少该篇最终裁定负责人");
                List<Assignment> active = item.activeAssignments();
                if (active.stream().map(Assignment::userId).distinct().count() < 2) {
                    throw FormalProblem.invalid("正式任务每篇至少需要两名不同标注员");
                }
                for (Assignment assignment : active) {
                    requireRole(teamId, assignment.userId(), ANNOTATOR);
                    if (!now.isBefore(task.effectiveDeadline(item, assignment))) throw FormalProblem.invalid("有效截止时间已到");
                }
            }
            FormalTask started = task.withStage(Stage.ANNOTATING);
            store.update(task, started);
            platform.audit(actorId, teamId, task.id(), "START_TASK", now);
            return started;
        });
    }

    public Mutation adjust(String teamId, String actorId, String itemId, AdjustInput input) {
        requireIdentifier(itemId, "篇目号", 64);
        if (input == null) throw FormalProblem.invalid("请提供指派调整内容");
        return mutate(teamId, actorId, "ADJUST", input.requestId(), fingerprint(itemId, input), () -> {
            String taskId = store.findTaskIdByItem(teamId, itemId).orElseThrow(FormalProblem::forbidden);
            FormalTask task = lock(teamId, taskId);
            Item item = task.items().stream().filter(candidate -> candidate.id().equals(itemId)).findFirst()
                    .orElseThrow(FormalProblem::forbidden);
            if (task.stage() == Stage.OUTPUT || item.finalized()) throw FormalProblem.conflict("定稿篇目不能调整指派");
            List<String> remove = distinct(input.removeAssignmentIds(), "移除指派");
            List<AddAssignment> add = validEntries(input.add(), "新指派");
            List<DeadlineUpdate> updates = validEntries(input.deadlineUpdates(), "期限调整");
            distinct(updates.stream().map(DeadlineUpdate::assignmentId).toList(), "期限调整指派");
            distinct(add.stream().map(AddAssignment::userId).toList(), "新标注员");
            Set<String> explicitSources = new HashSet<>(distinct(add.stream().map(AddAssignment::replacesAssignmentId)
                    .filter(Objects::nonNull).toList(), "明确的替换来源"));
            List<Assignment> assignments = new ArrayList<>(item.assignments());
            for (String id : remove) {
                int index = activeIndex(assignments, id);
                assignments.set(index, assignments.get(index).deactivate());
            }
            for (DeadlineUpdate update : updates) {
                int index = activeIndex(assignments, update.assignmentId());
                Assignment changed = assignments.get(index).withDeadline(update.deadline());
                if (changed.progress() != Progress.SUBMITTED) requireFuture(task, item, changed);
                assignments.set(index, changed);
            }
            for (AddAssignment addition : add) {
                requireRole(teamId, addition.userId(), ANNOTATOR);
                if (assignments.stream().anyMatch(a -> a.active() && a.userId().equals(addition.userId()))) {
                    throw FormalProblem.invalid("同篇同一标注员已有有效指派");
                }
                Set<String> replaced = new HashSet<>();
                for (Assignment prior : assignments) {
                    if (prior.replacesAssignmentId() != null) replaced.add(prior.replacesAssignmentId());
                }
                String predecessor = addition.replacesAssignmentId();
                if (predecessor != null) {
                    if (!remove.contains(predecessor) || replaced.contains(predecessor))
                        throw FormalProblem.invalid("明确的替换来源必须是本次移除且尚未被替换的指派");
                } else predecessor = assignments.stream().filter(a -> !a.active()
                                && a.userId().equals(addition.userId()) && !replaced.contains(a.id()) && !explicitSources.contains(a.id()))
                        .map(Assignment::id).findFirst().orElse(null);
                Assignment added = new Assignment(ids.get(), addition.userId(), addition.deadline(), true, Progress.NOT_STARTED, predecessor);
                requireFuture(task, item, added);
                assignments.add(added);
            }
            boolean membershipChanged = !remove.isEmpty() || !add.isEmpty();
            FormalTask changed = task.withItem(item.withAssignments(assignments, membershipChanged));
            changed = changed.withStage(changed.stageAfterAssignmentChange());
            store.update(task, changed);
            platform.audit(actorId, teamId, itemId, "ADJUST_ASSIGNMENTS", clock.instant());
            return changed;
        });
    }

    /** Transfers all unfinished duties of one task curator and removes the old task-curator grant. */
    public Mutation handoffCurator(String teamId, String actorId, String taskId, CuratorHandoffInput input) {
        requireIdentifier(taskId, "任务号", 64);
        if (input == null) throw FormalProblem.invalid("请提供裁定交接内容");
        return mutate(teamId, actorId, "CURATOR_HANDOFF", input.requestId(), fingerprint(taskId, input), () -> {
            FormalTask task = lock(teamId, taskId);
            if (task.stage() == Stage.OUTPUT) throw FormalProblem.conflict("输出阶段的任务不可交接");
            requireIdentifier(input.fromUserId(), "原裁定员", 128);
            requireIdentifier(input.toUserId(), "新裁定员", 128);
            if (input.fromUserId().equals(input.toUserId()) || !task.curatorIds().contains(input.fromUserId()))
                throw FormalProblem.conflict("原裁定责任已变化或新旧负责人相同");
            if (input.reason() == null || input.reason().isBlank()) throw FormalProblem.invalid("交接必须填写理由");
            requireRole(teamId, input.toUserId(), CURATOR);
            List<String> affected = task.items().stream().filter(i -> !i.finalized() && i.finalCuratorId().equals(input.fromUserId()))
                    .map(Item::id).toList();
            List<String> curators = new ArrayList<>(task.curatorIds());
            curators.remove(input.fromUserId());
            if (!curators.contains(input.toUserId())) curators.add(input.toUserId());
            List<Item> items = task.items().stream().map(i -> affected.contains(i.id()) ? i.withFinalCurator(input.toUserId()) : i).toList();
            FormalTask changed = task.withCurators(curators, items);
            Instant now = clock.instant();
            store.update(task, changed);
            store.recordCuratorHandoff(new FormalTaskStore.CuratorHandoff(ids.get(), task.id(), input.fromUserId(),
                    input.toUserId(), affected, actorId, input.reason(), now));
            platform.audit(actorId, teamId, taskId, "CURATOR_HANDOFF", now);
            return changed;
        });
    }

    public List<TaskView> tasks(String teamId, String actorId, Stage stage) {
        return store.transaction(() -> {
            Set<FormalPlatformAccess.Role> roles = roles(teamId, actorId);
            List<TaskView> results = new ArrayList<>();
            for (FormalTask task : store.findByTeam(teamId)) {
                if (stage != null && task.stage() != stage) continue;
                boolean manages = roles.contains(ADMIN) || (roles.contains(CURATOR) && task.curatorIds().contains(actorId));
                List<ItemView> items = new ArrayList<>();
                for (Item item : task.items()) {
                    List<Assignment> visible = manages ? item.assignments() : item.activeAssignments().stream()
                            .filter(a -> roles.contains(ANNOTATOR) && a.userId().equals(actorId)).toList();
                    if (!manages && (visible.isEmpty() || task.stage() == Stage.DRAFT)) continue;
                    List<Assignment> active = visible.stream().filter(Assignment::active).toList();
                    items.add(new ItemView(item.id(), item.revisionId(), title(teamId, item.revisionId()),
                            item.deadline(), manages ? item.finalCuratorId() : null, item.finalized(),
                            active.size(), (int) active.stream().filter(a -> a.progress() == Progress.SUBMITTED).count(), visible));
                }
                if (!items.isEmpty()) results.add(new TaskView(task.id(), task.name(), task.guideVersion(),
                        task.deadline(), task.stage(), manages ? task.curatorIds() : List.of(), List.copyOf(items)));
            }
            return List.copyOf(results);
        });
    }

    public List<AssignmentView> assignments(String teamId, String actorId, Progress progress) {
        return store.transaction(() -> {
            if (!roles(teamId, actorId).contains(ANNOTATOR)) throw FormalProblem.forbidden();
            return assignmentViews(teamId, actorId, progress, false);
        });
    }

    public List<AssignmentView> assignmentsRequiringHandoff(String teamId, String adminId, String memberId) {
        return memberHandoff(teamId, adminId, memberId).assignments();
    }

    public MemberHandoff memberHandoff(String teamId, String adminId, String memberId) {
        return store.transaction(() -> {
            requireAdmin(teamId, adminId);
            return handoffView(teamId, memberId);
        });
    }

    /** Platform must invoke within the same outer transaction that removes the specified roles. */
    public void requireMemberHandoffComplete(String teamId, String actorId, String memberId,
                                             Set<FormalPlatformAccess.Role> removedRoles) {
        store.transaction(() -> {
            Set<FormalPlatformAccess.Role> caller = platform.lockedRoles(teamId, actorId, FormalPlatformAccess.MembershipLock.EXCLUSIVE);
            if (!caller.contains(ADMIN) && (!Objects.equals(actorId, memberId) || caller.isEmpty()))
                throw FormalProblem.forbidden();
            if (removedRoles == null || removedRoles.isEmpty()) throw FormalProblem.invalid("请指定要撤销的身份");
            requireIdentifier(memberId, "成员号", 128);
            boolean annotation = removedRoles.contains(ANNOTATOR);
            boolean curation = removedRoles.contains(CURATOR);
            if (!annotation && !curation) return null;

            // The exclusive team lock prevents concurrent formal writes between selection and task locks.
            var scope = new FormalTaskStore.HandoffScope(teamId, memberId, annotation, curation);
            List<FormalTask> locked = store.findHandoffTaskIds(scope).stream().sorted()
                    .map(id -> lock(teamId, id)).toList();
            if (locked.stream().anyMatch(task -> (annotation && task.hasAnnotationHandoff(memberId)) ||
                    (curation && task.hasCuratorHandoff(memberId))))
                throw FormalProblem.conflict("成员仍有未交接的正式标注或裁定责任");
            return null;
        });
    }

    private MemberHandoff handoffView(String teamId, String memberId) {
        requireIdentifier(memberId, "成员号", 128);
        var scope = new FormalTaskStore.HandoffScope(teamId, memberId, true, true);
        List<FormalTask> locked = store.findHandoffTaskIds(scope).stream().sorted()
                .map(id -> lock(teamId, id)).toList();
        List<CuratorResponsibility> curators = locked.stream()
                .filter(t -> t.hasCuratorHandoff(memberId))
                .map(t -> new CuratorResponsibility(t.id(), t.name(), t.stage(), t.items().stream()
                        .filter(i -> !i.finalized() && i.finalCuratorId().equals(memberId)).map(Item::id).toList()))
                .toList();
        return new MemberHandoff(assignmentViews(teamId, memberId, null, true, locked), curators);
    }

    private List<AssignmentView> assignmentViews(String teamId, String userId, Progress progress, boolean handoff) {
        return assignmentViews(teamId, userId, progress, handoff, store.findByTeam(teamId));
    }

    private List<AssignmentView> assignmentViews(String teamId, String userId, Progress progress, boolean handoff,
                                                  List<FormalTask> taskList) {
        List<AssignmentView> result = new ArrayList<>();
        for (FormalTask task : taskList) {
            if (!handoff && task.stage() == Stage.DRAFT) continue;
            for (Item item : task.items()) {
                if (handoff && item.finalized()) continue;
                for (Assignment a : item.activeAssignments()) {
                    if (!a.userId().equals(userId) || (progress != null && a.progress() != progress)) continue;
                    Instant deadline = task.effectiveDeadline(item, a);
                    // The assignment list grants access to the workspace; only the workspace knows the current round.
                    List<String> actions = handoff ? List.of() : List.of("VIEW");
                    result.add(new AssignmentView(a.id(), item.id(), task.id(), title(teamId, item.revisionId()),
                            item.revisionId(), task.guideVersion(), a.progress(), deadline, actions));
                }
            }
        }
        return List.copyOf(result);
    }

    private Mutation mutate(String teamId, String actorId, String operation, String requestId, String fingerprint,
                            Supplier<FormalTask> action) {
        requireIdentifier(teamId, "团体号", 128);
        requireIdentifier(requestId, "请求号", 128);
        return store.transaction(() -> {
            requireAdmin(teamId, actorId);
            FormalTaskStore.RequestKey key = new FormalTaskStore.RequestKey(teamId, actorId, operation, requestId);
            var previous = store.lockRequest(key, fingerprint);
            if (previous.isPresent()) {
                if (!previous.get().fingerprint().equals(fingerprint)) {
                    throw new FormalProblem(409, "REQUEST_CONFLICT", "同一请求号不能用于不同操作参数");
                }
                return new Mutation(previous.get().response(), true);
            }
            FormalTask response = action.get();
            store.completeRequest(key, fingerprint, response);
            return new Mutation(response, false);
        });
    }

    private FormalTask lock(String teamId, String taskId) {
        return store.lockTask(teamId, taskId).orElseThrow(FormalProblem::forbidden);
    }

    private void requireAdmin(String teamId, String actorId) {
        if (!roles(teamId, actorId).contains(ADMIN)) throw FormalProblem.forbidden();
    }

    private Set<FormalPlatformAccess.Role> roles(String teamId, String actorId) {
        if (actorId == null || actorId.isBlank()) throw new FormalProblem(401, "UNAUTHENTICATED", "请先登录");
        Set<FormalPlatformAccess.Role> result = platform.lockedRoles(teamId, actorId, FormalPlatformAccess.MembershipLock.SHARED);
        if (result.isEmpty()) throw FormalProblem.forbidden();
        return result;
    }

    private void requireRole(String teamId, String user, FormalPlatformAccess.Role role) {
        requireIdentifier(user, "成员号", 128);
        if (!platform.roles(teamId, user).contains(role)) throw FormalProblem.invalid("指定成员不具备所需身份");
    }

    private FormalPlatformAccess.Revision requireDocument(String teamId, String revisionId, boolean newUse) {
        var revision = platform.revision(teamId, revisionId).orElseThrow(FormalProblem::forbidden);
        if (!revision.confirmed() || (newUse && revision.archived())) throw FormalProblem.invalid("正文尚未确认或已归档");
        return revision;
    }

    private String title(String teamId, String revisionId) {
        return requireDocument(teamId, revisionId, false).title();
    }

    private void requireFuture(FormalTask task, Item item, Assignment assignment) {
        if (!clock.instant().isBefore(task.effectiveDeadline(item, assignment))) throw FormalProblem.invalid("有效截止时间已到");
    }

    private static int activeIndex(List<Assignment> assignments, String id) {
        for (int i = 0; i < assignments.size(); i++) {
            if (assignments.get(i).active() && assignments.get(i).id().equals(id)) return i;
        }
        throw FormalProblem.invalid("指派不属于该篇目或已失效");
    }

    private static List<String> distinct(List<String> values, String label) {
        if (values == null) return List.of();
        Set<String> seen = new HashSet<>();
        for (String value : values) {
            requireIdentifier(value, label, 128);
            if (!seen.add(value)) throw FormalProblem.invalid(label + "不能重复");
        }
        return List.copyOf(values);
    }

    private static <T> List<T> validEntries(List<T> values, String label) {
        if (values == null) return List.of();
        if (values.stream().anyMatch(Objects::isNull)) throw FormalProblem.invalid(label + "内容不能为空");
        return List.copyOf(values);
    }

    private static void requireIdentifier(String value, String label, int length) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > length) {
            throw FormalProblem.invalid(label + "格式无效");
        }
    }

    /** Encode data with length framing so delimiters in user text cannot collide. */
    static String fingerprint(Object... values) {
        return fingerprint(true, values);
    }

    static String legacyFingerprint(Object... values) {
        return fingerprint(false, values);
    }

    private static String fingerprint(boolean typed, Object[] values) {
        String payload = Stream.of(values).map(value -> encode(value, typed, false)).reduce("", String::concat);
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(Object value, boolean typed, boolean jsonValue) {
        if (value == null) return "N";
        if (value instanceof List<?> list) return "L" + list.size() + ":" +
                list.stream().map(entry -> encode(entry, typed, jsonValue)).reduce("", String::concat);
        if (value instanceof java.util.Map<?, ?> map) {
            // The nonempty JSON-map marker distinguishes new digests from ambiguous historical map digests.
            StringBuilder result = new StringBuilder(typed && !map.isEmpty() ? "J" : "M").append(map.size()).append(':');
            map.entrySet().stream().sorted(java.util.Comparator.comparing(e -> e.getKey().toString()))
                    .forEach(e -> result.append(encode(e.getKey(), typed, false)).append(encode(e.getValue(), typed, true)));
            return result.toString();
        }
        if (value.getClass().isRecord()) {
            StringBuilder result = new StringBuilder("R");
            for (var component : value.getClass().getRecordComponents()) {
                // Preserve prior assignment-request fingerprints when the new optional source is absent.
                if (value instanceof AddAssignment addition && component.getName().equals("replacesAssignmentId")
                        && addition.replacesAssignmentId() == null) continue;
                try { result.append(encode(component.getAccessor().invoke(value), typed, false)); }
                catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            }
            return result.toString();
        }
        if (typed && jsonValue) {
            if (value instanceof Number number) {
                try {
                    String text = new java.math.BigDecimal(number.toString()).stripTrailingZeros().toString();
                    return "D" + text.length() + ":" + text;
                } catch (NumberFormatException e) {
                    throw FormalProblem.invalid("布局数字须为有限的 JSON 数值");
                }
            }
            if (value instanceof Boolean bool) return bool ? "BT" : "BF";
        }
        String text = value.toString();
        return "S" + text.length() + ":" + text;
    }
}
