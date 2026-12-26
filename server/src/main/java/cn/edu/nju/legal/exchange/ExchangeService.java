package cn.edu.nju.legal.exchange;

import cn.edu.nju.legal.formal.*;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import static cn.edu.nju.legal.exchange.ExchangeData.*;
import static cn.edu.nju.legal.exchange.ExchangeHashes.sha256;

/** Archives fixed final versions and delegates draft import to the normal workspace transaction. */
public final class ExchangeService {
    private final FormalTaskStore tasks;
    private final FormalReviewStore review;
    private final FormalWorkspaceService workspace;
    private final FormalPlatformAccess platform;
    private final FormalAnnotationAccess rules;
    private final ExchangeStore store;
    private final ExchangeJson json;
    private final ExchangeTransform transform;
    private final ExchangeArchive archive;
    private final Clock clock;
    private final Supplier<String> ids;

    public ExchangeService(FormalTaskStore tasks, FormalReviewStore review, FormalWorkspaceService workspace,
                           FormalPlatformAccess platform, FormalAnnotationAccess rules, ExchangeStore store,
                           ExchangeJson json, Clock clock) {
        this(tasks,review,workspace,platform,rules,store,json,clock,() -> UUID.randomUUID().toString());
    }

    public ExchangeService(FormalTaskStore tasks, FormalReviewStore review, FormalWorkspaceService workspace,
                           FormalPlatformAccess platform, FormalAnnotationAccess rules, ExchangeStore store,
                           ExchangeJson json, Clock clock, Supplier<String> ids) {
        this.tasks=tasks; this.review=review; this.workspace=workspace; this.platform=platform;
        this.rules=rules; this.store=store; this.json=json; this.clock=clock; this.ids=ids;
        this.transform=new ExchangeTransform(rules,ids); this.archive=new ExchangeArchive(json);
    }

    private record Reserved(ExportRecord record, boolean replayed) { }
    private record Target(String finalId, String itemId, String taskId) { }
    public record DownloadResult(ExportView export, Download file) { }

    public Result create(String team, String actor, CreateInput input) {
        requireAdmin(team, actor);
        validateInput(input);
        String fingerprint = sha256(json.encode(input));
        Reserved reserved = tasks.transaction(() -> {
            requireAdminLocked(team, actor);
            Instant now = clock.instant();
            ExchangeStore.Request request = new ExchangeStore.Request(team, actor, input.requestId(), fingerprint, ids.get(), now);
            Optional<ExportRecord> previous = store.lockRequest(request);
            if (previous.isPresent()) {
                if (!fingerprint.equals(previous.get().fingerprint())) throw requestConflict();
                return new Reserved(previous.get(), true);
            }
            List<FrozenItem> items = freeze(team, input.finalIds());
            ExportRecord record = new ExportRecord(request.exportId(), team, actor, input.requestId(), fingerprint,
                    now, now, Status.PENDING, input.formats(), items, null, null, null);
            store.initialize(record);
            platform.audit(actor, team, record.id(), "CREATE_EXPORT", now);
            return new Reserved(record, false);
        });
        ExportRecord result = generate(team, actor, reserved.record.id());
        return new Result(ExportView.from(result), reserved.replayed);
    }

    private List<FrozenItem> freeze(String team, List<String> finalIds) {
        List<Target> targets = finalIds.stream().map(id -> {
            String item = review.findItemByFinalId(team,id).orElseThrow(FormalProblem::forbidden);
            String task = tasks.findTaskIdByItem(team,item).orElseThrow(FormalProblem::forbidden);
            return new Target(id,item,task);
        }).toList();
        Map<String, FormalTask> locked = new HashMap<>();
        for (String id : targets.stream().map(Target::taskId).distinct().sorted().toList()) {
            FormalTask task = tasks.lockTask(team,id).orElseThrow(FormalProblem::forbidden);
            if (task.stage() != FormalTask.Stage.OUTPUT) throw FormalProblem.conflict("全部篇目定稿后才可导出成果");
            locked.put(id,task);
        }
        List<FrozenItem> items = new ArrayList<>();
        for (Target target : targets) {
            FormalTask task = locked.get(target.taskId());
            FormalTask.Item item = task.items().stream().filter(i -> i.id().equals(target.itemId()))
                    .findFirst().orElseThrow(FormalProblem::forbidden);
            if (!item.finalized()) throw FormalProblem.conflict("篇目尚未定稿");
            FormalReview.FinalRecord record = review.finalRecord(item.id())
                    .filter(r -> target.finalId().equals(r.id()) && item.id().equals(r.taskItemId()))
                    .orElseThrow(FormalProblem::forbidden);
            if (!item.revisionId().equals(record.revisionId()) || !task.guideVersion().equals(record.guideVersion()))
                throw new IllegalStateException("Final record does not match frozen task version");
            var revision = platform.revision(team,item.revisionId()).orElseThrow(FormalProblem::forbidden);
            var doc = rules.document(team,item.revisionId()).orElseThrow(() -> new IllegalStateException("Frozen document unavailable"));
            items.add(transform.freeze(record,revision,doc));
        }
        return List.copyOf(items);
    }

    private ExportRecord generate(String team, String actor, String exportId) {
        return tasks.transaction(() -> {
            requireAdminLocked(team,actor);
            ExportRecord record = lock(team,exportId);
            if (record.status() == Status.COMPLETED || record.status() == Status.CANCELLED) return record;
            ExportRecord running = record.change(Status.GENERATING,clock.instant(),null,null,null);
            store.update(record,running,null);
            ExchangeArchive.Generated generated;
            try {
                generated = archive.generate(running);
            } catch (IOException | RuntimeException failure) {
                ExportRecord failed = running.change(Status.FAILED,clock.instant(),null,null,"ARCHIVE_GENERATION_FAILED");
                store.update(running,failed,null);
                platform.audit(actor,team,exportId,"EXPORT_FAILED",failed.updatedAt());
                return failed;
            }
            ExportRecord completed = running.change(Status.COMPLETED,clock.instant(),generated.manifest(),sha256(generated.bytes()),null);
            store.update(running,completed,generated.bytes());
            platform.audit(actor,team,exportId,"EXPORT_COMPLETED",completed.updatedAt());
            return completed;
        });
    }

    public ExportPage list(String team, String actor, Status status, int page, int size) {
        if (page < 1 || size < 1 || size > 200) throw FormalProblem.invalid("分页参数无效");
        return tasks.transaction(() -> {
            requireAdminLocked(team,actor);
            int count = store.count(team,status);
            long offset = (long)(page - 1) * size;
            List<ExportView> records = offset >= count ? List.of() :
                    store.list(team,status,offset,size).stream().map(ExportView::from).toList();
            return new ExportPage(records,count);
        });
    }

    public DownloadResult download(String team, String actor, String id) {
        return tasks.transaction(() -> {
            requireAdminLocked(team,actor);
            ExportRecord record = lock(team,id);
            ExportView view = ExportView.from(record);
            if (record.status() != Status.COMPLETED) return new DownloadResult(view,null);
            byte[] bytes = store.archive(team,id).orElseThrow(() -> new IllegalStateException("Completed archive missing"));
            if (!sha256(bytes).equals(record.archiveSha256())) throw new IllegalStateException("Archive checksum mismatch");
            platform.audit(actor,team,id,"DOWNLOAD_EXPORT",clock.instant());
            return new DownloadResult(view,new Download("export-"+id+".zip",record.archiveSha256(),bytes));
        });
    }

    public ExportView cancel(String team, String actor, String id) {
        return tasks.transaction(() -> {
            requireAdminLocked(team,actor);
            ExportRecord record = lock(team,id);
            if (record.status() == Status.CANCELLED) return ExportView.from(record);
            if (record.status() != Status.PENDING && record.status() != Status.FAILED)
                throw FormalProblem.conflict("仅待生成或生成失败的记录可取消");
            ExportRecord cancelled = record.change(Status.CANCELLED,clock.instant(),null,null,null);
            store.update(record,cancelled,null);
            platform.audit(actor,team,id,"CANCEL_EXPORT",cancelled.updatedAt());
            return ExportView.from(cancelled);
        });
    }

    public ImportResult importDraft(String team, String actor, String assignment, long expectedRev,
                                    String phaseContext, String requestId, byte[] bytes) {
        if (bytes == null || bytes.length == 0) throw FormalProblem.invalid("请选择 JSON 交换文件");
        if (actor == null || actor.isBlank()) throw new FormalProblem(401,"UNAUTHENTICATED","请先登录");
        if (!platform.roles(team,actor).contains(FormalPlatformAccess.Role.ANNOTATOR)) throw FormalProblem.forbidden();
        String checksum = sha256(bytes);
        ExchangeFile file = json.decode(bytes);
        var result = workspace.importDraft(team,actor,assignment,
                new FormalWorkspaceService.ImportInput(expectedRev,phaseContext,requestId,checksum), (doc, guide, phase, seed) -> {
                    var revision = platform.revision(team,doc.revisionId()).orElseThrow(FormalProblem::forbidden);
                    return transform.project(file,revision,doc,guide,phase,seed);
                });
        var receipt = result.receipt();
        int relations = file.relations().size();
        return new ImportResult(receipt.draftRev(),new ImportReport(file.schemaVersion(),file.revisionId(),file.guidelineVersion(),
                receipt.phase(),file.propositions().size(),relations,receipt.phase() == FormalWorkspace.Phase.RELATION ? relations : 0,checksum));
    }

    private static void validateInput(CreateInput input) {
        if (input == null || input.requestId() == null || input.requestId().isBlank() || input.requestId().length() > 128 ||
                input.finalIds() == null || input.finalIds().isEmpty() || input.formats() == null || input.formats().isEmpty())
            throw FormalProblem.invalid("导出须指定定稿、格式与请求号");
        if (input.finalIds().stream().anyMatch(id -> id == null || id.isBlank() || id.length() > 64) ||
                new HashSet<>(input.finalIds()).size() != input.finalIds().size() ||
                input.formats().stream().anyMatch(Objects::isNull) || new HashSet<>(input.formats()).size() != input.formats().size())
            throw FormalProblem.invalid("导出定稿或格式无效或重复");
    }
    private ExportRecord lock(String team,String id) {
        return store.lockExport(team,id).orElseThrow(FormalProblem::forbidden);
    }
    private void requireAdmin(String team,String actor) {
        if (actor == null || actor.isBlank()) throw new FormalProblem(401,"UNAUTHENTICATED","请先登录");
        if (!platform.roles(team,actor).contains(FormalPlatformAccess.Role.ADMIN)) throw FormalProblem.forbidden();
    }
    private void requireAdminLocked(String team,String actor) {
        if (!platform.lockedRoles(team,actor,FormalPlatformAccess.MembershipLock.SHARED).contains(FormalPlatformAccess.Role.ADMIN))
            throw FormalProblem.forbidden();
    }
    private static FormalProblem requestConflict() {
        return new FormalProblem(409,"REQUEST_CONFLICT","请求号已用于不同导出参数");
    }
}
