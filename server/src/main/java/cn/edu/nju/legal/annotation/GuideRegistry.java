package cn.edu.nju.legal.annotation;

import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.team.TeamAccess;
import cn.edu.nju.legal.team.TeamRole;
import cn.edu.nju.legal.teaching.ClassDirectory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GuideRegistry {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TeamAccess teams;
    private final ClassDirectory classes;

    public GuideRegistry(JdbcTemplate db,ObjectMapper json,TeamAccess teams,ClassDirectory classes) {
        this.db=db;
        this.json=json;
        this.teams=teams;
        this.classes=classes;
    }

    private Guide.Definition decode(String value) {
        try { return json.readValue(value,Guide.Definition.class); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    public boolean available(String team,String version) {
        return Guide.VERSION.equals(version) || Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM annotation_guide WHERE team_id=? AND version=?)",Boolean.class,team,version));
    }

    Guide.Definition forRevision(String revision,String version) {
        if (Guide.VERSION.equals(version)) return Guide.DEFAULT;
        return db.query("""
            SELECT g.definition FROM document_revision r JOIN document d ON d.id=r.document_id
            JOIN annotation_guide g ON g.team_id=d.org_id AND d.org_type='TEAM'
            WHERE r.id=? AND g.version=?
            """,(r,i)->decode(r.getString(1)),revision,version).stream().findFirst()
            .orElseThrow(()->ApiException.invalid("该正文不可使用指定指南"));
    }

    public Map<String,Object> read(boolean team,String id,String actor,String version) {
        if (team) {
            if (!teams.activeMember(id,actor)) throw ApiException.forbidden("仅本团成员可读");
        } else classes.require(id,actor,null);
        Guide.Definition definition=Guide.DEFAULT;
        if (!Guide.VERSION.equals(version)) {
            if (!team) throw ApiException.notFound("班级未启用该指南");
            definition=db.query("SELECT definition FROM annotation_guide WHERE team_id=? AND version=?",
                (r,i)->decode(r.getString(1)),id,version).stream().findFirst()
                .orElseThrow(()->ApiException.notFound("本团未发布该指南"));
        }
        return Map.of("version",version,"elements",definition.elements(),"parents",definition.parents(),"relations",Guide.RELATIONS);
    }

    @Transactional
    public Guide.Definition publish(String team,String actor,Guide.Definition input) {
        teams.lockMembershipScope(team,true);
        if (!teams.effectiveRoles(team,actor).contains(TeamRole.ADMIN)) throw ApiException.forbidden("仅管理员可发布");
        String version=input.version();
        if (version==null || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}") || Guide.VERSION.equals(version)
                || input.elements()==null || input.elements().isEmpty() || input.parents()==null)
            throw ApiException.invalid("请提供新版本、标签和父子关系");
        Set<String> seen=new HashSet<>();
        for (Guide.Label label:input.elements()) {
            if (label==null || label.code()==null || label.name()==null || label.name().isBlank() || !seen.add(label.code()))
                throw ApiException.invalid("标签缺失或重复");
            String parent=input.parents().get(label.code());
            if (input.parents().containsKey(label.code())) {
                if (parent==null || !Set.of("SF","GF","SM","GM").contains(parent)
                        || !label.code().matches(parent+"-[A-Za-z0-9_-]+")
                        || Guide.TYPES.stream().anyMatch(l->l.code().equals(label.code()) && !Guide.DEFAULT.parents().containsKey(l.code())))
                    throw ApiException.invalid("子类或父类型不合法");
            } else if (Guide.TYPES.stream().noneMatch(l->l.code().equals(label.code())) || Guide.DEFAULT.parents().containsKey(label.code()))
                throw ApiException.invalid("未知主类型或缺少父类型");
        }
        if (!seen.containsAll(input.parents().keySet())) throw ApiException.invalid("父子关系含未定义的标签");
        try {
            db.update("INSERT INTO annotation_guide VALUES(?,?,?,?,UTC_TIMESTAMP(6))",
                team,version,json.writeValueAsString(input),actor);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("VERSION_CONFLICT","该指南版本已发布");
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        return input;
    }
}
