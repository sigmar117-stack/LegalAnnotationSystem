package cn.edu.nju.legal.annotation;

import cn.edu.nju.legal.document.DocumentService;
import cn.edu.nju.legal.formal.FormalAnnotationAccess;
import cn.edu.nju.legal.formal.FormalReview.DifferenceReport;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public record AnnotationService(DocumentService documents,GuideRegistry guides) implements FormalAnnotationAccess {
    @Override public Optional<Document> document(String team,String revision) {
        return documents.findConfirmedFormalRevision(team, revision)
            .map(value -> new Document(value.revisionId(), value.text(), new Range(value.reasonStart(), value.reasonEnd())));
    }

    @Override public List<Issue> validate(Document document,Snapshot snapshot,Phase phase,boolean complete) {
        return Guide.validate(document,snapshot,phase,complete,guides.forRevision(document.revisionId(),snapshot.guideVersion()));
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
        return Map.of("roles",roles,"relations",graphRelations,"version",snapshot.guideVersion());
    }

    @Override public List<Group> exchangeGroups(Document document,Snapshot snapshot,Map<String,Object> graph) {
        return snapshot.relations().stream().filter(r -> Set.of("I","J").contains(r.kind()))
            .map(r -> new Group(r.relationId(),r.kind(),r.args())).toList();
    }
}
