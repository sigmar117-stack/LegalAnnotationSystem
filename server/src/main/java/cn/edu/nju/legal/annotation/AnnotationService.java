package cn.edu.nju.legal.annotation;

import cn.edu.nju.legal.formal.FormalAnnotationAccess;
import cn.edu.nju.legal.formal.FormalReview.DifferenceReport;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public record AnnotationService(JdbcTemplate db) implements FormalAnnotationAccess {
    @Override public Optional<Document> document(String team,String revision) {
        return db.query("""
            SELECT r.text,r.reason_start,r.reason_end
            FROM document_revision r JOIN document d ON r.document_id=d.id
            WHERE r.id=? AND d.org_id=? AND d.org_type='TEAM' AND r.confirmed=1
            """, (rs,i) -> new Document(revision,rs.getString(1),new Range(rs.getInt(2),rs.getInt(3))),
            revision,team).stream().findFirst();
    }

    @Override public List<Issue> validate(Document document,Snapshot snapshot,Phase phase,boolean complete) {
        return Guide.validate(document,snapshot,phase,complete);
    }
    @Override public Metric compare(Document document,Phase phase,String guide,List<Snapshot> candidates) {
        return Alignment.compare(phase,candidates);
    }
    @Override public DifferenceReport differences(Document document,List<Submission> submissions) {
        return Alignment.differences(submissions);
    }

    @Override public Map<String,Object> compile(Document document,Snapshot snapshot) {
        Set<String> inputs = new HashSet<>(), outputs = new HashSet<>();
        for (Relation r : snapshot.relations()) {
            if ("S".equals(r.kind()) || "A".equals(r.kind())) outputs.add(r.args().get(1).id());
            if (!"I".equals(r.kind())) inputs.add(r.args().get(0).id());
            if ("M".equals(r.kind()) || "J".equals(r.kind())) r.args().forEach(a -> inputs.add(a.id()));
        }
        Map<String,String> roles = new LinkedHashMap<>();
        for (Element e : snapshot.elements()) if (Guide.proposition(e)) {
            boolean from = inputs.contains(e.id()), to = outputs.contains(e.id());
            roles.put(e.id(), to ? (from ? "子结论" : "结论") : (from ? "前提" : "未连接"));
        }
        var graphRelations = snapshot.relations().stream().map(r -> Map.of(
            "relationId",r.relationId(),"kind",r.kind(),"args",r.args().stream()
                .map(a -> Map.of("op",a.op(),"id",a.id())).toList())).toList();
        return Map.of("roles",roles,"relations",graphRelations,"version",Guide.VERSION);
    }

    @Override public List<Group> exchangeGroups(Document document,Snapshot snapshot,Map<String,Object> graph) {
        return snapshot.relations().stream().filter(r -> Set.of("I","J").contains(r.kind()))
            .map(r -> new Group(r.relationId(),r.kind(),r.args())).toList();
    }
}
