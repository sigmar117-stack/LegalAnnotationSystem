package cn.edu.nju.legal.document;

import cn.edu.nju.legal.common.*;
import cn.edu.nju.legal.teaching.ClassDirectory;
import cn.edu.nju.legal.team.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class DocumentService {
    public record Scope(String type,String id,String actor) {}
    public record Input(String revisionId,String previewId,String title,String kind,String text,
                        int reasonStart,int reasonEnd,Map<String,String> meta) {}
    public record Detail(String documentId,String revisionId,String title,String kind,String text,
                         int reasonStart,int reasonEnd,Map<String,String> meta,int revisionNo) {}
    public record Summary(String documentId,String revisionId,String title,String kind,String status,boolean answerReady) {}
    public record FormalRevision(String documentId, String revisionId, String title, boolean confirmed,
                                 boolean archived) {}
    private final JdbcTemplate db;
    private final ClassDirectory classes;
    private final TeamAccess teams;
    private final AuditService audit;
    private final ObjectMapper json;

    public DocumentService(JdbcTemplate db,ClassDirectory classes,TeamAccess teams,AuditService audit,ObjectMapper json) {
        this.db=db; this.classes=classes; this.teams=teams; this.audit=audit; this.json=json;
    }

    public void authorize(Scope scope,boolean edit) {
        if ("TEAM".equals(scope.type())) {
            if (!teams.effectiveRoles(scope.id(),scope.actor()).contains(TeamRole.ADMIN))
                throw ApiException.forbidden("仅团体管理员可管理文书库");
        } else classes.require(scope.id(),scope.actor(),edit ? "TEACHER" : null);
    }

    public List<Summary> list(Scope scope) {
        authorize(scope,false);
        return db.query("""
            SELECT d.id,r.id,d.title,d.case_kind,d.status,
              EXISTS(SELECT 1 FROM teaching_submission a WHERE a.kind='answer' AND a.work_id=r.id AND a.class_id=d.org_id)
            FROM document d JOIN document_revision r ON r.document_id=d.id
            WHERE d.org_type=? AND d.org_id=? AND d.status='ACTIVE'
            AND r.revision_no=(SELECT MAX(v.revision_no) FROM document_revision v WHERE v.document_id=d.id)
            ORDER BY d.updated_at DESC,d.id
            """,(r,i)->new Summary(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getBoolean(6)),
            scope.type(),scope.id());
    }

    public Detail detail(Scope scope,String documentId) {
        authorize(scope,false);
        return query(scope.type(),scope.id(),"d.id=?",documentId,false);
    }

    public Detail revision(String classId,String revisionId) {
        return query("CLASS",classId,"r.id=?",revisionId,true);
    }

    public Optional<Detail> findConfirmedFormalRevision(String teamId, String revisionId) {
        return findConfirmedRevision("TEAM", teamId, "r.id=?", revisionId, true);
    }

    /** Read and protect the reference until the caller's task transaction commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<FormalRevision> lockFormalRevision(String teamId, String revisionId) {
        return db.query("""
            SELECT d.id, r.id, d.title, r.confirmed, d.status
            FROM document_revision r JOIN document d ON d.id = r.document_id
            WHERE d.org_type = 'TEAM' AND d.org_id = ? AND r.id = ?
            FOR SHARE
            """, (row, index) -> new FormalRevision(row.getString(1), row.getString(2), row.getString(3),
                row.getBoolean(4), "ARCHIVED".equals(row.getString(5))), teamId, revisionId).stream().findFirst();
    }

    private Map<String,String> meta(String value) {
        if (value==null) return Map.of();
        try { return json.readValue(value,new TypeReference<>() {}); }
        catch (JsonProcessingException e) { throw new IllegalStateException("无法解析文书元信息",e); }
    }

    private Detail query(String type,String scope,String condition,String key,boolean includeArchived) {
        return findConfirmedRevision(type,scope,condition,key,includeArchived)
            .orElseThrow(() -> ApiException.notFound("未找到该文书修订"));
    }

    private Optional<Detail> findConfirmedRevision(String type,String scope,String condition,String key,
                                                   boolean includeArchived) {
        return db.query("""
            SELECT d.id,r.id,d.title,d.case_kind,r.text,r.reason_start,r.reason_end,d.meta,r.revision_no
              FROM document d JOIN document_revision r ON r.document_id=d.id
             WHERE d.org_type=? AND d.org_id=? AND r.confirmed=1 AND (? OR d.status='ACTIVE') AND
            """ + condition + " ORDER BY r.revision_no DESC LIMIT 1",
            (r,i)->new Detail(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
                r.getInt(6),r.getInt(7),meta(r.getString(8)),r.getInt(9)), type,scope,includeArchived,key)
            .stream().findFirst();
    }

    private void lock(Scope scope,String id) {
        if (db.query("SELECT id FROM document WHERE id=? AND org_type=? AND org_id=? AND status='ACTIVE' FOR UPDATE",
                (r,i)->r.getString(1),id,scope.type(),scope.id()).isEmpty()) throw ApiException.notFound("未找到文书");
    }

    private void authorizeWrite(Scope scope) {
        // Formal document writes use the same team-to-resource lock order as task writes.
        if ("TEAM".equals(scope.type())) teams.lockMembershipScope(scope.id(), true);
        authorize(scope,true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail save(Scope scope,String id,Input input) {
        authorizeWrite(scope);
        String text=input.text();
        int start=input.reasonStart(), end=input.reasonEnd();
        if (text==null || start<0 || end<=start || end>text.length() || text.substring(start,end).isBlank()
                || Character.isLowSurrogate(text.charAt(start)) || (end<text.length() && Character.isLowSurrogate(text.charAt(end))))
            throw ApiException.invalid("裁判理由区间无效");
        if (input.title()==null || input.title().isBlank() || input.title().length()>300 ||
                input.kind()==null || input.kind().isBlank() || input.kind().length()>32) throw ApiException.invalid("请填写标题和文书类型");
        String metadata;
        try { metadata=json.writeValueAsString(input.meta()==null ? Map.of() : input.meta()); }
        catch (JsonProcessingException e) { throw ApiException.invalid("元信息格式错误"); }
        int number=1;
        if (id==null) {
            if (!Ids.sha256Hex(text).equals(input.previewId())) throw ApiException.invalid("请重新预览待导入文书");
            id=Ids.newId();
            db.update("""
                INSERT INTO document(id,org_type,org_id,title,case_kind,meta,created_by,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,id,scope.type(),scope.id(),input.title(),input.kind(),metadata,scope.actor());
        } else {
            lock(scope,id);
            Detail prior=query(scope.type(),scope.id(),"d.id=?",id,false);
            if (!prior.revisionId().equals(input.revisionId())) throw ApiException.conflict("VERSION_CONFLICT","文书已被修订，请刷新");
            number=prior.revisionNo()+1;
            db.update("UPDATE document SET title=?,case_kind=?,meta=?,updated_at=UTC_TIMESTAMP(6) WHERE id=?",
                input.title(),input.kind(),metadata,id);
        }
        db.update("""
            INSERT INTO document_revision(id,document_id,revision_no,text,reason_start,reason_end,created_by,created_at)
            VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6))
            """,Ids.newId(),id,number,text,start,end,scope.actor());
        audit.success(scope.actor(),scope.type(),scope.id(),id,number==1?"DOCUMENT_IMPORTED":"DOCUMENT_REVISED");
        return query(scope.type(),scope.id(),"d.id=?",id,false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String,String> remove(Scope scope,String id) {
        authorizeWrite(scope);
        lock(scope,id);
        int used=db.queryForObject("""
            SELECT COUNT(*) FROM document_revision r WHERE r.document_id=? AND (
              EXISTS (SELECT 1 FROM formal_task_item f WHERE f.revision_id=r.id)
              OR EXISTS (SELECT 1 FROM exercise_item e WHERE e.revision_id=r.id)
              OR EXISTS (SELECT 1 FROM teaching_draft t WHERE t.kind='answer' AND t.work_id=r.id)
              OR EXISTS (SELECT 1 FROM teaching_submission t WHERE t.kind='answer' AND t.work_id=r.id))
            """,Integer.class,id);
        if (used>0) db.update("UPDATE document SET status='ARCHIVED',archived_at=UTC_TIMESTAMP(6) WHERE id=?",id);
        else {
            db.update("DELETE FROM document_revision WHERE document_id=?",id);
            db.update("DELETE FROM document WHERE id=?",id);
        }
        String status=used>0?"ARCHIVED":"DELETED";
        audit.success(scope.actor(),scope.type(),scope.id(),id,"DOCUMENT_"+status);
        return Map.of("status",status);
    }
}
