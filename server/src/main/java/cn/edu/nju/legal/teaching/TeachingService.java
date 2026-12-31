package cn.edu.nju.legal.teaching;

import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import cn.edu.nju.legal.annotation.*;
import cn.edu.nju.legal.common.*;
import cn.edu.nju.legal.document.DocumentService;
import cn.edu.nju.legal.formal.FormalProblem;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation=Isolation.READ_COMMITTED)
public class TeachingService {
    private final JdbcTemplate db;
    private final ClassDirectory classes;
    private final DocumentService documents;
    private final AuditService audit;
    private final Clock clock;
    private final ObjectMapper json;

    public TeachingService(JdbcTemplate db, ClassDirectory classes, DocumentService documents,
                           AuditService audit, Clock clock, ObjectMapper json) {
        this.db=db; this.classes=classes; this.documents=documents;
        this.audit=audit; this.clock=clock; this.json=json;
    }

    public record Context(String group,String user) {}
    public record ItemInput(String revisionId) {}
    public record Configuration(String name,Instant deadline,boolean autoPublish,List<ItemInput> items,
                                Integer expectedRev,String requestId) {}
    public record Save(long expectedRev,Snapshot snapshot,Map<String,Object> layout,String requestId) {}
    public record Submit(long draftRev,String requestId) {}
    public record Command(String requestId) {}
    public record Item(String exerciseItemId,String revisionId,String title,String answerId,boolean answerReady) {
        @com.fasterxml.jackson.annotation.JsonProperty("publicationStatus")
        public String publicationStatus() {
            return answerId!=null?"PUBLISHED":answerReady?"READY":"MISSING_ANSWER";
        }
    }
    public record Exercise(String exerciseId,String name,Instant deadline,boolean autoPublish,Instant closedAt,
                           boolean published,int revision,List<Item> items) {
        boolean closed(Instant now) { return closedAt!=null || !now.isBefore(deadline); }
    }
    private record Work(String id, String revisionId, boolean closed,Instant deadline) {}
    private record Draft(long rev,Snapshot snapshot,Map<?,?> layout) {}
    private record Attempt(String id,int number,Snapshot snapshot) {}
    private record Score(String accountId,String name,BigDecimal similarity) {}

    private String encode(Object obj) {
        try { return json.writeValueAsString(obj); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private <T> T decode(String value,Class<T> type) {
        try { return json.readValue(value,type); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    // 在同一班级内按请求号保存首次回执，重试不增加提交次数。
    private Object write(Context c,String action,String id,String key,Object input,Supplier<Object> work) {
        if (key==null || key.isBlank() || key.length()>128) throw ApiException.invalid("缺少有效请求编号");
        String digest=Ids.sha256Hex(encode(List.of(action,id,input)));
        var receipts=db.query("SELECT fingerprint,response FROM teaching_receipt WHERE class_id=? AND user_id=? AND request_id=?",
            (r,i)->{
                if (!r.getString(1).equals(digest)) throw ApiException.conflict("REQUEST_CONFLICT","该请求编号已用于其他操作");
                return decode(r.getString(2),Object.class);
            },c.group,c.user,key);
        if (!receipts.isEmpty()) return receipts.get(0);
        Object result=work.get();
        db.update("INSERT INTO teaching_receipt VALUES(?,?,?,?,?)",c.group,c.user,key,digest,encode(result));
        audit.success(c.user,"CLASS",c.group,id,action);
        return result;
    }

    private void enter(Context c,String role) {
        classes.require(c.group,c.user,role);
        db.queryForObject("SELECT id FROM course_class WHERE id=? FOR UPDATE",String.class,c.group);
    }

    public void publishDue(String group) {
        db.queryForObject("SELECT id FROM course_class WHERE id=? FOR UPDATE",String.class,group);
        var due=db.query("""
            SELECT id FROM exercise WHERE class_id=? AND auto_publish=1 AND published_at IS NULL
            AND deadline<=?
            """,(r,i)->r.getString(1),group,Timestamp.from(clock.instant()));
        for (String id:due) publish(group,id,null);
    }

    private List<Item> items(String id) {
        return db.query("""
            SELECT i.id,i.revision_id,d.title,i.answer_id,
                EXISTS(SELECT 1 FROM teaching_submission a JOIN exercise e ON e.id=i.exercise_id
                    WHERE a.kind='answer' AND a.work_id=i.revision_id AND a.class_id=e.class_id)
            FROM exercise_item i
            JOIN document_revision r ON r.id=i.revision_id JOIN document d ON d.id=r.document_id
            WHERE i.exercise_id=? AND i.active=1 ORDER BY d.title,i.id
            """,(r,i)->new Item(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getBoolean(5)),id);
    }

    private List<Exercise> list(Context c,String id) {
        return db.query("""
            SELECT id,name,deadline,auto_publish,closed_at,published_at,revision FROM exercise
            WHERE class_id=? AND (? IS NULL OR id=?) ORDER BY created_at DESC,id
            """,(r,i)->{
                Timestamp closed=r.getTimestamp(5);
                return new Exercise(r.getString(1),r.getString(2),r.getTimestamp(3).toInstant(),r.getBoolean(4),
                    closed==null?null:closed.toInstant(),r.getTimestamp(6)!=null,r.getInt(7),items(r.getString(1)));
            },c.group,id,id);
    }

    private Exercise one(Context c,String id) {
        return list(c,id).stream().findFirst().orElseThrow(() -> ApiException.notFound("练习不存在"));
    }
    public List<Exercise> exercises(Context c) {
        enter(c,"TEACHER");
        return list(c,null);
    }

    public Object configure(Context c,String id,Configuration input) {
        enter(c,"TEACHER");
        return write(c,id==null?"CREATE_EXERCISE":"UPDATE_EXERCISE",id==null?c.group:id,input.requestId,input,()->{
            if (input.name==null || input.name.isBlank() || input.name.length()>200 || input.deadline==null
                    || !input.deadline.isAfter(clock.instant()) || input.items==null || input.items.isEmpty())
                throw ApiException.invalid("请填写名称、未来的截止时间并选择文书");
            String target=id==null?Ids.newId():id;
            Set<String> previous=new HashSet<>();
            if (id==null) {
                db.update("""
                    INSERT INTO exercise(id,class_id,name,deadline,auto_publish,revision,created_at)
                    VALUES(?,?,?,?,?,1,UTC_TIMESTAMP(6))
                    """,target,c.group,input.name,Timestamp.from(input.deadline),input.autoPublish);
            } else {
                Exercise old=one(c,id);
                if (old.revision!=Objects.requireNonNullElse(input.expectedRev,-1))
                    throw ApiException.conflict("VERSION_CONFLICT","练习已修改，请刷新后重试");
                if (old.closed(clock.instant()) || old.items.stream().anyMatch(i->i.answerId!=null)) throw ApiException.conflict("INVALID_STATE","已手动结束或公布答案的练习不能修改");
                old.items.forEach(i -> previous.add(i.revisionId));
                db.update("UPDATE exercise SET name=?,deadline=?,auto_publish=?,revision=revision+1 WHERE id=?",
                    input.name,Timestamp.from(input.deadline),input.autoPublish,id);
                db.update("UPDATE exercise_item SET active=0 WHERE exercise_id=?",id);
            }
            Set<String> used=new HashSet<>();
            for (ItemInput item:input.items) {
                if (item==null || item.revisionId==null || !used.add(item.revisionId)) throw ApiException.invalid("篇目无效或重复");
                if (!previous.contains(item.revisionId)) {
                    var rows=db.query("""
                        SELECT d.id FROM document d JOIN document_revision r ON r.document_id=d.id
                        WHERE d.org_type='CLASS' AND d.org_id=? AND d.status='ACTIVE' AND r.id=? AND r.confirmed=1 FOR SHARE
                        """,(r,i)->r.getString(1),c.group,item.revisionId);
                    if (rows.isEmpty()) throw ApiException.invalid("只能选择班内可用文书");
                }
                db.update("""
                    INSERT INTO exercise_item(id,exercise_id,revision_id,active) VALUES(?,?,?,1)
                    ON DUPLICATE KEY UPDATE active=1
                    """,Ids.newId(),target,item.revisionId);
            }
            return one(c,target);
        });
    }

    public Object command(Context c,String id,Command input,boolean release) {
        enter(c,"TEACHER");
        return write(c,release?"PUBLISH":"CLOSE",id,input.requestId,input,()->{
            Exercise exercise=one(c,id);
            if (release) {
                if (!exercise.published) {
                    if (exercise.items.stream().noneMatch(i->i.answerId==null && i.answerReady))
                        throw ApiException.invalid("请先确认待公布篇目的标准答案");
                    publish(c.group,id,null);
                }
            } else if (!exercise.closed(clock.instant())) {
                db.update("UPDATE exercise SET closed_at=?,revision=revision+1 WHERE id=?",Timestamp.from(clock.instant()),id);
            }
            return one(c,id);
        });
    }

    public Object publication(Context c,String itemId,Command input) {
        enter(c,"TEACHER");
        return write(c,"PUBLISH_ITEM",itemId,input.requestId,input,()->{
            String exercise=exerciseId(c,itemId);
            publish(c.group,exercise,itemId);
            return one(c,exercise);
        });
    }

    private String exerciseId(Context c,String itemId) {
        return db.query("""
            SELECT e.id FROM exercise_item i JOIN exercise e ON i.exercise_id=e.id
            WHERE i.id=? AND i.active=1 AND e.class_id=?
            """,(r,n)->r.getString(1),itemId,c.group).stream().findFirst()
            .orElseThrow(()->ApiException.notFound("本班没有该篇目"));
    }

    // 调用者持有班级行锁，手动发布与到期扫描不能覆盖已绑定的答案。
    private void publish(String group,String id,String only) {
        boolean changed=false, all=true;
        for (Item item:items(id)) {
            if (item.answerId!=null) continue;
            if (only!=null && !only.equals(item.exerciseItemId)) { all=false; continue; }
            var answers=db.query("""
                SELECT id FROM teaching_submission WHERE class_id=? AND kind='answer' AND work_id=?
                ORDER BY submitted_at DESC,attempt_no DESC,id DESC LIMIT 1
                """,(r,n)->r.getString(1),group,item.revisionId);
            if (answers.isEmpty()) {
                if (only!=null) throw ApiException.invalid("该篇标准答案待补");
                all=false;
                continue;
            }
            changed |= db.update("UPDATE exercise_item SET answer_id=? WHERE id=? AND answer_id IS NULL",
                answers.get(0),item.exerciseItemId)>0;
        }
        if (changed) db.update("UPDATE exercise SET published_at=?,revision=revision+1 WHERE id=?",
            all?Timestamp.from(clock.instant()):null,id);
    }

    private Attempt latest(Context c,String kind,String work,String user) {
        return db.query("""
            SELECT id,attempt_no,snapshot FROM teaching_submission
            WHERE class_id=? AND kind=? AND work_id=? AND (? IS NULL OR user_id=?)
            ORDER BY submitted_at DESC,attempt_no DESC,id DESC LIMIT 1
            """,(r,i)->new Attempt(r.getString(1),r.getInt(2),decode(r.getString(3),Snapshot.class)),
            c.group,kind,work,user,user).stream().findFirst().orElse(null);
    }

    private Snapshot answer(Context c,Item item) {
        if (item.answerId==null) return null;
        String snapshot=db.queryForObject("SELECT snapshot FROM teaching_submission WHERE id=? AND class_id=? AND kind='answer' AND work_id=?",
            String.class,item.answerId,c.group,item.revisionId);
        return decode(snapshot,Snapshot.class);
    }

    public List<Map<String,Object>> practice(Context c) {
        enter(c,null);
        var rows=new ArrayList<Map<String,Object>>();
        for (Exercise e:list(c,null)) for (Item item:e.items) {
            var a=latest(c,"exercise",item.exerciseItemId,c.user);
            boolean closed=item.answerId!=null || e.closed(clock.instant());
            String state=a!=null?"已提交 · 第 "+a.number+" 版":closed?"已截止":"未提交";
            rows.add(Map.of("exerciseId",e.exerciseId,"exerciseName",e.name,"exerciseItemId",item.exerciseItemId,
                "title",item.title,"deadline",e.deadline,"submitted",a!=null,"published",item.answerId!=null,"closed",closed,"status",state));
        }
        return rows;
    }

    private Work requireWork(Context c,String kind,String id) {
        if ("answer".equals(kind)) {
            enter(c,"TEACHER");
            var rows=db.query("""
                SELECT d.status FROM document d JOIN document_revision r ON d.id=r.document_id
                WHERE d.org_type='CLASS' AND d.org_id=? AND r.id=? FOR SHARE
                """,(r,i)->r.getString(1),c.group,id);
            if (rows.isEmpty()) throw ApiException.notFound("本班未找到该文书");
            return new Work(id,id,!"ACTIVE".equals(rows.get(0)),null);
        }
        if ("retry".equals(kind)) {
            classes.require(c.group,c.user,"STUDENT");
            Work formal=requireWork(c,"exercise",id);
            if (latest(c,"exercise",id,c.user)==null || publishedAnswer(c,id)==null)
                throw ApiException.forbidden("交卷并公布答案后可补练");
            return new Work(id,formal.revisionId,false,null);
        }
        if (!"exercise".equals(kind)) throw ApiException.notFound("没有此类工作台");
        enter(c,null);
        return db.query("""
            SELECT i.revision_id,e.deadline,e.closed_at,i.answer_id FROM exercise_item i JOIN exercise e ON e.id=i.exercise_id
            WHERE e.class_id=? AND i.id=? AND i.active=1
            """,(r,i)->new Work(id,r.getString(1),r.getString(4)!=null || r.getTimestamp(3)!=null || !clock.instant().isBefore(r.getTimestamp(2).toInstant()),r.getTimestamp(2).toInstant()),
            c.group,id).stream().findFirst().orElseThrow(() -> ApiException.notFound("篇目已停用或不属于本班"));
    }

    private Snapshot publishedAnswer(Context c,String id) {
        return db.query("""
            SELECT s.snapshot FROM exercise_item i JOIN teaching_submission s ON i.answer_id=s.id
            WHERE i.id=? AND s.class_id=? AND s.kind='answer' AND s.work_id=i.revision_id
            """,(r,n)->decode(r.getString(1),Snapshot.class),id,c.group).stream().findFirst().orElse(null);
    }

    private Draft draft(Context c,String kind,Work w) {
        return db.query("""
            SELECT draft_rev,snapshot,layout FROM teaching_draft WHERE class_id=? AND user_id=? AND kind=? AND work_id=?
            """,(r,i)->new Draft(r.getLong(1),decode(r.getString(2),Snapshot.class),decode(r.getString(3),Map.class)),
            c.group,c.user,kind,w.id).stream().findFirst().orElseGet(()->new Draft(0,
                "retry".equals(kind) ? latest(c,"exercise",w.id,c.user).snapshot :
                    new Snapshot(w.id,w.revisionId,Guide.VERSION,List.of(),List.of()),Map.of()));
    }

    private Map<String,Object> view(DocumentService.Detail d,Snapshot s) {
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("title",d.title());
        data.put("text",d.text());
        data.put("reasonStart",d.reasonStart());
        data.put("reasonEnd",d.reasonEnd());
        data.put("snapshot",s);
        data.put("allowedActions",List.of());
        return data;
    }

    public Map<String,Object> workspace(Context c,String kind,String id) {
        Work work=requireWork(c,kind,id);
        var draft=draft(c,kind,work);
        var view=view(documents.revision(c.group,work.revisionId),draft.snapshot);
        view.put("draftRev",draft.rev);
        view.put("layout",draft.layout);
        if (!work.closed) view.put("allowedActions",List.of("saveDraft","submit"));
        return view;
    }

    private void check(Context c,Work w,Snapshot s,long expected,long current,boolean complete) {
        if (w.closed) throw new ApiException(422,"EXPIRED","已截止、已公布答案或文书已归档");
        if (current!=expected) throw new ApiException(409,"DRAFT_CHANGED","草稿版本已更新",Map.of("currentRev",current));
        if (s==null || !w.id.equals(s.scopeId())) throw ApiException.invalid("标注范围不匹配");
        var d=documents.revision(c.group,w.revisionId);
        var issues=Guide.validate(new Document(d.revisionId(),d.text(),new Range(d.reasonStart(),d.reasonEnd())),s,Phase.RELATION,complete);
        if (!issues.isEmpty()) throw new FormalProblem(422,"INVALID_ARGUMENT","请核对标注内容",issues,null);
    }

    public Object save(Context c,String kind,String id,Save input) {
        var w=requireWork(c,kind,id);
        return write(c,"SAVE_"+kind,id,input.requestId,input,()->{
            Draft old=draft(c,kind,w);
            check(c,w,input.snapshot,input.expectedRev,old.rev,false);
            db.update("""
                INSERT INTO teaching_draft(class_id,user_id,kind,work_id,draft_rev,snapshot,layout) VALUES(?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE draft_rev=draft_rev+1,snapshot=?,layout=?
                """,c.group,c.user,kind,id,old.rev+1,encode(input.snapshot),encode(input.layout),
                encode(input.snapshot),encode(input.layout));
            return Map.of("draftRev",old.rev+1);
        });
    }

    static boolean accepts(Instant now,Instant deadline) {
        return deadline==null || now.isBefore(deadline);
    }

    public Object submit(Context c,String kind,String id,Submit input) {
        var w=requireWork(c,kind,id);
        return write(c,"SUBMIT_"+kind,id,input.requestId,input,()->{
            Draft current=draft(c,kind,w);
            check(c,w,current.snapshot,input.draftRev,current.rev,true);
            Attempt prior=latest(c,kind,id,"answer".equals(kind)?null:c.user);
            int number=prior==null?1:prior.number+1;
            String submission=Ids.newId();
            Instant now=clock.instant();
            if (!accepts(now,w.deadline))
                throw new ApiException(422,"EXPIRED","已截止");
            db.update("""
                INSERT INTO teaching_submission(id,class_id,user_id,kind,work_id,attempt_no,draft_rev,snapshot,submitted_at)
                VALUES(?,?,?,?,?,?,?,?,?)
                """,submission,c.group,c.user,kind,id,number,current.rev,encode(current.snapshot),Timestamp.from(now));
            Map<String,Object> receipt=new LinkedHashMap<>(Map.of("submissionId",submission,"attemptNo",number,
                "submittedAt",now,"draftRev",current.rev));
            if ("answer".equals(kind)) receipt.put("answerId",submission);
            if ("retry".equals(kind)) receipt.put("evaluation",Alignment.evaluate(publishedAnswer(c,id),current.snapshot));
            return receipt;
        });
    }

    public Map<String,Object> feedback(Context c,String id) {
        classes.require(c.group,c.user,"STUDENT");
        Work work=requireWork(c,"exercise",id);
        var attempt=latest(c,"exercise",id,c.user);
        Snapshot answer=publishedAnswer(c,id);
        if (attempt==null || answer==null) return Map.of("submitted",attempt!=null,"published",answer!=null);
        var doc=documents.revision(c.group,work.revisionId);
        var evaluation=Alignment.evaluate(answer,attempt.snapshot);
        var retry=latest(c,"retry",id,c.user);
        Map<String,Object> result=new LinkedHashMap<>(Map.of("submitted",true,"published",true,"attemptNo",attempt.number,
            "answer",view(doc,answer),"submission",view(doc,attempt.snapshot),"feedback",evaluation.feedback(),
            "version",evaluation.version()));
        result.put("similarity",evaluation.similarity());
        if (retry!=null) result.put("retry",Map.of("attemptNo",retry.number,"submission",view(doc,retry.snapshot),
            "evaluation",Alignment.evaluate(answer,retry.snapshot)));
        return result;
    }

    public List<Map<String,Object>> results(Context c,String id) {
        enter(c,"STUDENT");
        return one(c,id).items.stream().map(item->{
            Map<String,Object> row=new LinkedHashMap<>(feedback(c,item.exerciseItemId));
            row.put("exerciseItemId",item.exerciseItemId);
            return row;
        }).toList();
    }

    public Map<String,Object> statistics(Context c,String id) {
        enter(c,"TEACHER");
        Exercise exercise=one(c,id);
        var completed=new ArrayList<ClassDirectory.Person>();
        var incomplete=new ArrayList<ClassDirectory.Person>();
        var scores=new ArrayList<Score>();
        Map<String,Snapshot> answers=new HashMap<>();
        for (var item:exercise.items) answers.put(item.exerciseItemId,answer(c,item));
        Instant cutoff=exercise.deadline;
        if (exercise.closedAt!=null && exercise.closedAt.isBefore(cutoff)) cutoff=exercise.closedAt;
        Timestamp published=db.queryForObject("SELECT published_at FROM exercise WHERE id=?",Timestamp.class,id);
        if (published!=null && published.toInstant().isBefore(cutoff)) cutoff=published.toInstant();
        for (var person:classes.membersBefore(c.group,c.user,cutoff)) {
            if (!person.roles().contains("学生")) continue;
            boolean done=true, graded=true;
            BigDecimal sum=BigDecimal.ZERO;
            for (Item item:exercise.items) {
                var attempt=latest(c,"exercise",item.exerciseItemId,person.accountId());
                if (attempt==null) { done=false; break; }
                var standard=answers.get(item.exerciseItemId);
                var value=standard==null?null:Alignment.rawSimilarity(standard,attempt.snapshot);
                if (value==null) graded=false;
                else sum=sum.add(value);
            }
            (done?completed:incomplete).add(person);
            if (done && graded) scores.add(new Score(person.accountId(),person.name(),
                sum.divide(BigDecimal.valueOf(answers.size()),java.math.MathContext.DECIMAL128)));
        }
        scores.sort(Comparator.comparing(Score::similarity).reversed().thenComparing(Score::accountId));
        var ranking=new ArrayList<Map<String,Object>>();
        int rank=0;
        BigDecimal total=BigDecimal.ZERO, prior=null;
        for (Score score:scores) {
            if (prior==null || score.similarity.compareTo(prior)!=0) rank=ranking.size()+1;
            prior=score.similarity;
            total=total.add(prior);
            ranking.add(Map.of("rank",rank,"accountId",score.accountId,"name",score.name,"similarity",score.similarity.setScale(1,RoundingMode.HALF_UP)));
        }
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("completed",completed);
        data.put("incomplete",incomplete);
        data.put("completedCount",completed.size());
        data.put("totalCount",completed.size()+incomplete.size());
        data.put("ranking",ranking);
        data.put("average",scores.isEmpty()?null:total.divide(BigDecimal.valueOf(scores.size()),1,RoundingMode.HALF_UP));
        return data;
    }
}
