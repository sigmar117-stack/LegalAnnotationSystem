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
    public static final String VERSION = "v1.2-iou50-f1-304030";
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
        if (elements.containsKey(id)) return cache.getOrDefault(id,span(elements.get(id)));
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
    private static Set<Integer> boundaries(Snapshot s) {
        Set<Integer> starts = new HashSet<>();
        for (int i=1; i<s.elements().size(); i++) starts.add(s.elements().get(i).start());
        return starts;
    }

    private static double cutDifference(Set<Integer> a, Set<Integer> b) {
        long common = a.stream().filter(b::contains).count();
        long union = a.size()+b.size()-common;
        return union==0 ? 0 : 100.0*(union-common)/union;
    }

    // 同一稿内的区间已按原文排序且互不重叠。若一个区间能匹配两个片段，
    // 两个交集各占它的一半，且两片段恰好平分它，均无其他候选。
    // 因此按起点先后取第一个符合 IoU >= 0.5 的配对即为最大总权重匹配。
    private static List<Pair> match(List<Element> a, List<Element> b) {
        List<Pair> pairs = new ArrayList<>();
        int i=0,j=0;
        while (i<a.size() && j<b.size()) {
            Element x=a.get(i), y=b.get(j);
            int shared=Math.min(x.end(),y.end())-Math.max(x.start(),y.start());
            int union=Math.max(x.end(),y.end())-Math.min(x.start(),y.start());
            if (2L*shared>=union) {
                pairs.add(new Pair(x,y));
                i++; j++;
            } else if (x.end()<=y.end()) i++;
            else j++;
        }
        return pairs;
    }

    private record Pair(Element a,Element b) {
        boolean sameType() {
            return Objects.equals(a.code(),b.code()) && Objects.equals(a.sub(),b.sub());
        }
    }

    public record Evaluation(BigDecimal similarity,List<String> feedback,String version) {}

    public static Evaluation evaluate(Snapshot answer,Snapshot attempt) {
        var pairs=match(answer.elements(),attempt.elements());
        int total=answer.elements().size()+attempt.elements().size();
        if (answer.elements().isEmpty() || attempt.elements().isEmpty())
            throw new IllegalArgumentException("评价需要完整标注");
        Alignment left=new Alignment(answer), right=new Alignment(attempt);
        List<String> notes=new ArrayList<>();
        for (var e:answer.elements()) left.cache.put(e.id(),"a"+span(e));
        for (var e:attempt.elements()) right.cache.put(e.id(),"b"+span(e));
        int correct=0;
        for (Pair pair:pairs) {
            Element a=pair.a(), b=pair.b();
            right.cache.put(b.id(),left.cache.get(a.id()));
            if (!span(a).equals(span(b)) && notes.size()<4)
                notes.add("核对片段范围 ["+b.start()+", "+b.end()+")，答案范围为 ["+a.start()+", "+a.end()+")。");
            if (pair.sameType()) correct++;
            else if (notes.size()<4)
                notes.add("核对片段 ["+b.start()+", "+b.end()+") 的类型，答案为 "+(a.sub()==null?a.code():a.sub())+"。");
        }
        if (pairs.size()*2!=total) notes.add("有未对齐的片段，请对照原文检查切分与遗漏。");
        double links=agreement(left.relationKeys(),right.relationKeys());
        if (links<100) notes.add("请对照两张论证图，检查关系类型、方向和嵌套端点。");
        BigDecimal value=BigDecimal.valueOf(60L*pairs.size()+80L*correct)
            .divide(BigDecimal.valueOf(total),12,RoundingMode.HALF_UP)
            .add(BigDecimal.valueOf(links).multiply(new BigDecimal("0.30")));
        return new Evaluation(value.setScale(1,RoundingMode.HALF_UP),notes,VERSION);
    }

    private Set<String> relationKeys() {
        return relations.keySet().stream().map(this::key).collect(Collectors.toSet());
    }

    public static BigDecimal similarity(Snapshot a, Snapshot b) {
        return evaluate(a,b).similarity();
    }
    public static Metric compare(Phase phase, List<Snapshot> snapshots) {
        double value = phase==Phase.CUT ? 0 : 100;
        for (int i=0; i<snapshots.size(); i++) for (int j=0; j<i; j++) {
            Snapshot a=snapshots.get(i), b=snapshots.get(j);
            if (phase==Phase.CUT) value=Math.max(value,cutDifference(boundaries(a),boundaries(b)));
            else value=Math.min(value,agreement(new Alignment(a).features(phase),new Alignment(b).features(phase)));
        }
        return new Metric(VERSION,percent(value));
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
