package cn.edu.nju.legal.annotation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import cn.edu.nju.legal.common.Ids;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalReview.*;
import static cn.edu.nju.legal.formal.FormalReview.DifferenceKind.*;

// 用全文区间对齐，命题显示序号和各稿本地 ID 均不参加比较。
public final class Alignment {
    public static final String VERSION = "v1.2-span-f1-1";
    private final Map<String,Element> elements;
    private final Map<String,Relation> relations;
    private final Map<String,String> cache = new HashMap<>();

    public Alignment(Snapshot snapshot) {
        elements = snapshot.elements().stream().collect(Collectors.toMap(Element::id,Function.identity()));
        relations = snapshot.relations().stream().collect(Collectors.toMap(Relation::relationId,Function.identity()));
    }

    private static String span(Element e) { return e.start() + ":" + e.end(); }
    private static String label(Element e) { return span(e) + "=" + e.code() + "/" + e.sub(); }
    private String key(String id) {
        if (elements.containsKey(id)) return span(elements.get(id));
        if (!cache.containsKey(id)) {
            Relation r = relations.get(id);
            List<String> args = r.args().stream().map(a -> key(a.id())).toList();
            if (r.kind().equals("I") || r.kind().equals("J")) args = args.stream().sorted().toList();
            cache.put(id,r.kind() + args);
        }
        return cache.get(id);
    }

    private Set<String> features(Phase phase) {
        Set<String> result = new HashSet<>();
        for (Element e : elements.values()) {
            if (phase != Phase.ELEMENT) result.add(span(e));
            if (phase != Phase.CUT) result.add(label(e));
        }
        if (phase == Phase.RELATION) relations.keySet().forEach(id -> result.add(key(id)));
        return result;
    }
    private static double agreement(Set<String> a, Set<String> b) {
        if (a.isEmpty() && b.isEmpty()) return 100;
        return 200.0 * a.stream().filter(b::contains).count() / (a.size()+b.size());
    }
    public static BigDecimal similarity(Snapshot a, Snapshot b) {
        return percent(agreement(new Alignment(a).features(Phase.RELATION),new Alignment(b).features(Phase.RELATION)));
    }
    public static Metric compare(Phase phase, List<Snapshot> snapshots) {
        List<Set<String>> sets = snapshots.stream().map(s -> new Alignment(s).features(phase)).toList();
        double lowest = 100;
        for (int i=0; i<sets.size(); i++)
            for (int j=0; j<i; j++) lowest = Math.min(lowest,agreement(sets.get(i),sets.get(j)));
        return new Metric(VERSION,percent(phase == Phase.CUT ? 100-lowest : lowest));
    }
    private static BigDecimal percent(double value) {
        return BigDecimal.valueOf(value).setScale(2,RoundingMode.HALF_UP);
    }

    public static DifferenceReport differences(List<Submission> submissions) {
        var sorted = submissions.stream().sorted(Comparator.comparing(Submission::id)).toList();
        Map<String,Difference> result = new TreeMap<>();
        for (int i=0; i<sorted.size(); i++) for (int j=0; j<i; j++) {
            Submission a = sorted.get(i), b = sorted.get(j);
            var left = new Alignment(a.snapshot());
            var right = new Alignment(b.snapshot());
            left.compareTo(a.id(),right,b.id(),result);
            right.compareTo(b.id(),left,a.id(),result);
        }
        return new DifferenceReport(VERSION,List.copyOf(result.values()));
    }
    private void compareTo(String id, Alignment other, String peer, Map<String,Difference> differences) {
        for (Element e : elements.values()) {
            Element match = other.elements.values().stream().filter(x -> x.start()<e.end() && e.start()<x.end())
                .min(Comparator.comparingInt(Element::start)).orElse(null);
            if (match != null && label(e).equals(label(match))) continue;
            boolean boundary = match == null || !span(match).equals(span(e));
            add(differences,boundary ? BOUNDARY : LABEL, new Range(e.start(), e.end()),
                id,e.id(),peer,match == null ? null : match.id(),(boundary ? "切分边界" : "要素类型") + " · " + span(e));
        }
        Set<String> otherKeys = other.features(Phase.RELATION);
        for (Relation r : relations.values()) {
            String k = key(r.relationId());
            if (otherKeys.contains(k)) continue;
            DifferenceKind kind = RELATION_TARGET;
            String found = null;
            for (Relation t : other.relations.values().stream().sorted(Comparator.comparing(Relation::relationId)).toList()) {
                String candidate = other.key(t.relationId());
                if (candidate.substring(1).equals(k.substring(1))) {
                    kind = RELATION_KIND; found = t.relationId(); break;
                }
                if (r.args().size() == 2 && candidate.equals(r.kind() + List.of(key(r.args().get(1).id()),key(r.args().get(0).id())))) {
                    kind = RELATION_DIRECTION; found = t.relationId(); break;
                }
            }
            String text = kind == RELATION_KIND ? "关系类型" : kind == RELATION_DIRECTION ? "关系方向" : "关系端点或缺失";
            add(differences,kind,null,id,r.relationId(),peer,found,text + " · " + k);
        }
    }

    private static void add(Map<String,Difference> out, DifferenceKind kind, Range range, String a,
            String x, String b, String y, String text) {
        var refs = new ArrayList<CandidateRef>();
        refs.add(new CandidateRef(a,x));
        if (y != null) refs.add(new CandidateRef(b,y));
        refs.sort(Comparator.comparing(CandidateRef::submissionId));
        String id = Ids.sha256Hex(VERSION + kind + refs + (y == null ? b : ""));
        out.putIfAbsent(id,new Difference(id,kind,range,refs,text));
    }
}
