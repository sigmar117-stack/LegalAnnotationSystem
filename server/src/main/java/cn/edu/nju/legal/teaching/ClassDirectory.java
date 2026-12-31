package cn.edu.nju.legal.teaching;

import cn.edu.nju.legal.auth.OrganizationDirectory;
import cn.edu.nju.legal.auth.SystemDomain;
import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.common.AuditService;
import cn.edu.nju.legal.common.Ids;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClassDirectory implements OrganizationDirectory {
    private final JdbcTemplate db;
    private final AuditService audit;

    public ClassDirectory(JdbcTemplate db, AuditService audit) {
        this.db=db;
        this.audit=audit;
    }
    public record ClassInfo(String id,String name,String classCode) {}
    public record Person(String accountId,String name,String email,List<String> roles) {}
    public SystemDomain domain() { return SystemDomain.TEACHING; }

    private static List<String> role(String code) {
        return List.of("TEACHER".equals(code) ? "老师" : "学生");
    }

    public List<Organization> organizations(String user,Instant now) {
        return db.query("""
            SELECT c.id,c.name,m.role_code FROM course_class c JOIN course_member m ON m.class_id=c.id
            WHERE m.user_id=? ORDER BY m.joined_at,c.id
            """,(r,i)->new Organization(r.getString(1),r.getString(2),role(r.getString(3))),user);
    }

    public String require(String id,String user,String wanted) {
        String current = db.query("SELECT role_code FROM course_member WHERE class_id=? AND user_id=?",
            (r,i)->r.getString(1),id,user).stream().findFirst().orElse(null);
        if (current == null || (wanted != null && !wanted.equals(current))) throw ApiException.forbidden("无权访问该班级资源");
        return current;
    }

    @Transactional
    public ClassInfo create(String user,String name) {
        if (name == null || name.isBlank() || name.length()>150) throw ApiException.invalid("请填写班级名称，最多 150 字");
        boolean authorized=Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM teaching_creator WHERE user_id=?)
                OR EXISTS(SELECT 1 FROM course_member WHERE user_id=? AND role_code='TEACHER')
            """,Boolean.class,user,user));
        if (!authorized) throw ApiException.forbidden("请先取得建班权限");
        var info = new ClassInfo(Ids.newId(),name.trim(),Ids.randomChars("ABCDEFGHJKLMNPQRSTUVWXYZ23456789",10));
        db.update("INSERT INTO course_class VALUES(?,?,?,UTC_TIMESTAMP(6))",info.id(),info.name(),info.classCode());
        db.update("INSERT INTO course_member VALUES(?,?,'TEACHER',UTC_TIMESTAMP(6))",info.id(),user);
        audit.success(user,"CLASS",info.id(),info.id(),"CLASS_CREATED");
        return info;
    }

    @Transactional
    public Organization join(String user,String code) {
        if (code == null || code.isBlank()) throw ApiException.invalid("请填写班级码");
        var info = db.query("SELECT id,name FROM course_class WHERE class_code=? FOR UPDATE",
            (r,i)->new Organization(r.getString(1),r.getString(2),role("STUDENT")),code.trim().toUpperCase(Locale.ROOT))
            .stream().findFirst().orElseThrow(() -> ApiException.invalid("班级码无效"));
        if (db.queryForObject("SELECT COUNT(*) FROM course_member WHERE class_id=? AND user_id=?",Integer.class,info.id(),user)>0)
            throw ApiException.conflict("ALREADY_MEMBER","已经加入该班级");
        db.update("INSERT INTO course_member VALUES(?,?,'STUDENT',UTC_TIMESTAMP(6))",info.id(),user);
        audit.success(user,"CLASS",info.id(),user,"CLASS_JOINED");
        return info;
    }

    public ClassInfo detail(String id,String user) {
        require(id,user,"TEACHER");
        return db.queryForObject("SELECT id,name,class_code FROM course_class WHERE id=?",
            (r,i)->new ClassInfo(r.getString(1),r.getString(2),r.getString(3)),id);
    }

    public List<Person> members(String id,String user) {
        return membersBefore(id,user,null);
    }

    List<Person> membersBefore(String id,String user,Instant cutoff) {
        require(id,user,"TEACHER");
        java.sql.Timestamp end=cutoff==null?null:java.sql.Timestamp.from(cutoff);
        return db.query("""
            SELECT a.id,a.name,a.email,m.role_code FROM course_member m JOIN account a ON a.id=m.user_id
            WHERE m.class_id=? AND (? IS NULL OR m.joined_at<?) ORDER BY m.joined_at,m.user_id
            """,(r,i)->new Person(r.getString(1),r.getString(2),r.getString(3),role(r.getString(4))),id,end,end);
    }
}
