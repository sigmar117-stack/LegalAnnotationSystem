package cn.edu.nju.legal.annotation;

import java.util.*;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;

public final class Guide {
    private Guide() {}
    public static final String VERSION = "v1.2";
    public record Label(String code, String name) {}
    public static final List<Label> TYPES = List.of(
        new Label("SF","个别事实判断"), new Label("GF","一般事实判断"), new Label("SM","个别规范判断"),
        new Label("SM-C","合同及合同解释"), new Label("GM-L","法律条文"), new Label("GM-I","法律解释"),
        new Label("GM-U","习惯与行业惯例"), new Label("GM-M","道德与价值观念"), new Label("GM-O","其他规范判断"),
        new Label("IS","争议焦点"), new Label("AS","态度声明"), new Label("SS","总结性陈述"),
        new Label("JG","判决依据"), new Label("JD","裁判结果"), new Label("Non-O","其他非论证成分"));
    public static final List<Label> RELATIONS = List.of(new Label("S","支持"), new Label("A","反对"),
        new Label("M","匹配"), new Label("J","组合"), new Label("I","同一"));

    public static boolean proposition(Element e) {
        return e.code() != null && Set.of("SF","GF","SM","GM").contains(e.code());
    }

    public record Definition(String version,List<Label> elements,Map<String,String> parents) {
        boolean validType(Element e) {
            String code=e.sub()==null?e.code():e.sub();
            if (code==null || elements.stream().noneMatch(label->label.code().equals(code))) return false;
            return e.sub()==null ? !parents.containsKey(code) : Objects.equals(e.code(),parents.get(code)) && e.code()!=null;
        }
    }

    public static final Definition DEFAULT=new Definition(VERSION,TYPES,Map.of(
        "SM-C","SM","GM-L","GM","GM-I","GM","GM-U","GM","GM-M","GM","GM-O","GM"));

    public static List<Issue> validate(Document doc, Snapshot s, Phase phase, boolean complete) {
        return validate(doc,s,phase,complete,DEFAULT);
    }

    public static List<Issue> validate(Document doc, Snapshot s, Phase phase, boolean complete,Definition definition) {
        List<Issue> issues = new ArrayList<>();
        Map<String,Element> props = new HashMap<>();
        Map<String,Relation> relations = new HashMap<>();
        Set<String> ids = new HashSet<>();
        int end = doc.reasonRange().start(), seq = 0;
        if (!definition.version().equals(s.guideVersion())) issues.add(new Issue(null,"guideVersion","INVALID_GUIDE"));
        if (!doc.revisionId().equals(s.revisionId())) issues.add(new Issue(null,"revisionId","VERSION_MISMATCH"));
        for (Element e : s.elements()) {
            if (e.id() == null || e.id().isBlank() || !ids.add(e.id())) issues.add(new Issue(e.id(),"id","DUPLICATE_ID"));
            if (e.start() < end || e.start() >= e.end() || e.end() > doc.reasonRange().end()
                    || split(doc.text(),e.start()) || split(doc.text(),e.end()) || doc.text().substring(e.start(),e.end()).isBlank()) {
                issues.add(new Issue(e.id(),"start","INVALID_RANGE"));
            } else {
                if (complete && !doc.text().substring(end,e.start()).isBlank()) issues.add(new Issue(e.id(),"start","MISSING_TEXT"));
                end = e.end();
            }
            if (phase == Phase.CUT && (e.code() != null || e.sub() != null))
                issues.add(new Issue(e.id(),"code","CUT_ONLY"));
            if ((e.code() != null || e.sub() != null || (complete && phase != Phase.CUT)) && !definition.validType(e))
                issues.add(new Issue(e.id(),"code","INVALID_LABEL"));
            Integer expected = null;
            if (proposition(e)) {
                props.put(e.id(),e);
                expected = ++seq;
            }
            if (!Objects.equals(e.seq(),expected)) issues.add(new Issue(e.id(),"seq","INVALID_SEQUENCE"));
        }
        if (complete && (s.elements().isEmpty() || !doc.text().substring(end,doc.reasonRange().end()).isBlank()))
            issues.add(new Issue(null,"elements","MISSING_TEXT"));
        if (phase != Phase.RELATION && !s.relations().isEmpty()) issues.add(new Issue(null,"relations","PHASE_MISMATCH"));
        for (Relation r : s.relations()) {
            String id = r.relationId();
            if (id == null || id.isBlank() || !ids.add(id)) issues.add(new Issue(id,"relationId","DUPLICATE_ID"));
            else relations.put(id,r);
        }
        Set<String> active = new HashSet<>(), done = new HashSet<>(), signatures = new HashSet<>();
        for (Relation r : s.relations()) {
            String id = r.relationId();
            if (r.kind() == null || !Set.of("S","A","J","M","I").contains(r.kind())) {
                issues.add(new Issue(id,"kind","INVALID_KIND"));
                continue;
            }
            boolean group = "J".equals(r.kind()) || "I".equals(r.kind());
            if (r.args().size() < 2 || (!group && r.args().size() != 2))
                issues.add(new Issue(id,"args","INVALID_ARITY"));
            if (new HashSet<>(r.args()).size() != r.args().size()) issues.add(new Issue(id,"args","DUPLICATE_ENDPOINT"));
            List<String> keys = r.args().stream().map(a -> a.op() + ":" + a.id()).toList();
            if (!signatures.add(r.kind() + (group ? keys.stream().sorted().toList() : keys)))
                issues.add(new Issue(id,"args","DUPLICATE_RELATION"));
            if (cyclic(r,relations,active,done)) issues.add(new Issue(id,"args","CYCLE"));
            for (int i=0; i<r.args().size(); i++) {
                Ref a = r.args().get(i);
                String path = "args[" + i + "]";
                if ("proposition".equals(a.op())) {
                    Element p = props.get(a.id());
                    if (p == null) issues.add(new Issue(id,path,"UNKNOWN_PROP"));
                    else if (complete && r.kind().equals("M") && p.code().startsWith("G") != (i == 1))
                        issues.add(new Issue(id,path,i == 1 ? "EXPECTED_GENERAL" : "EXPECTED_SPECIFIC"));
                } else if ("relation".equals(a.op()) && relations.containsKey(a.id())) {
                    Relation child = relations.get(a.id());
                    if (complete && !nested(r.kind(),i,child.kind())) issues.add(new Issue(id,path,"INVALID_NESTING"));
                    if (complete && "M".equals(r.kind()) && i == 0) {
                        for (Ref member : child.args()) {
                            Element p = props.get(member.id());
                            if (p == null || !p.code().startsWith("S")) issues.add(new Issue(id,path,"EXPECTED_SPECIFIC"));
                        }
                    }
                } else issues.add(new Issue(id,path,"UNKNOWN_RELATION"));
            }
            if (complete && "J".equals(r.kind()) && r.args().stream().map(Ref::op).distinct().count() > 1)
                issues.add(new Issue(id,"args","INVALID_NESTING"));
        }
        return issues;
    }

    private static boolean split(String text,int i) {
        return i < text.length() && Character.isLowSurrogate(text.charAt(i));
    }

    // 指南 §5.3 的嵌套方向。序列化先检查引用和环，送审时再检查语义。
    private static boolean nested(String kind, int index, String child) {
        return switch (kind) {
            case "M" -> index == 0 && "J".equals(child);
            case "J" -> "M".equals(child);
            case "S" -> index == 0 && ("M".equals(child) || "J".equals(child));
            case "A" -> index == 1 && "S".equals(child);
            default -> false;
        };
    }

    private static boolean cyclic(Relation r, Map<String,Relation> index, Set<String> active, Set<String> done) {
        if (done.contains(r.relationId())) return false;
        if (!active.add(r.relationId())) return true;
        boolean cycle = false;
        for (Ref a : r.args()) {
            Relation next = index.get(a.id());
            if ("relation".equals(a.op()) && next != null && cyclic(next,index,active,done)) cycle = true;
        }
        active.remove(r.relationId());
        done.add(r.relationId());
        return cycle;
    }
}
