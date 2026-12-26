package cn.edu.nju.legal.exchange;

import cn.edu.nju.legal.formal.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.exchange.ExchangeData.*;

/** Translates UTF-16 workspace offsets to code-point exchange offsets and back. */
final class ExchangeTransform {
    private final FormalAnnotationAccess rules;
    private final Supplier<String> ids;

    ExchangeTransform(FormalAnnotationAccess rules, Supplier<String> ids) {
        this.rules = rules;
        this.ids = ids;
    }

    FrozenItem freeze(FormalReview.FinalRecord record, FormalPlatformAccess.Revision revision, Document document) {
        requireDocument(revision, document);
        Snapshot snapshot = record.snapshot();
        List<Proposition> propositions = snapshot.elements().stream().map(e -> new Proposition(e.id(), e.seq(),
                codePointOffset(document.text(), e.start()), codePointOffset(document.text(), e.end()),
                document.text().substring(e.start(), e.end()), level1(e.code(), e.sub()), e.code(), e.sub())).toList();
        List<Group> groups = rules.exchangeGroups(document, snapshot, record.graph());
        validateReferences(snapshot, groups);
        ExchangeFile file = new ExchangeFile(SCHEMA_VERSION, revision.documentId(), revision.id(), record.guideVersion(),
                revision.title(), document.text(), new Span(codePointOffset(document.text(), document.reasonRange().start()),
                codePointOffset(document.text(), document.reasonRange().end())), propositions, snapshot.relations(), groups,
                record.id(), record.reviewRev(), record.sourceSetRev(), record.sources(), record.candidateSubmissionIds(),
                record.disputes(), record.finalizedBy(), record.finalizedAt());
        return new FrozenItem(file, new GraphInput(record.id(), record.revisionId(), record.guideVersion(),
                record.snapshot(), document, record.graph(), record.layout()));
    }

    Snapshot project(ExchangeFile file, FormalPlatformAccess.Revision revision, Document doc,
                     String guide, Phase phase, Snapshot seed) {
        requireDocument(revision, doc);
        if (!SCHEMA_VERSION.equals(file.schemaVersion()) || !revision.documentId().equals(file.documentId()) ||
                !revision.id().equals(file.revisionId()) || !guide.equals(file.guidelineVersion()) ||
                !doc.text().equals(file.text()) || file.reasonRange() == null)
            throw FormalProblem.invalid("交换文件版本、正文修订或指南不匹配");
        Span span = file.reasonRange();
        if (utf16Offset(file.text(), span.start()) != doc.reasonRange().start() ||
                utf16Offset(file.text(), span.end()) != doc.reasonRange().end())
            throw FormalProblem.invalid("交换文件说理范围与冻结文书不符");
        List<Element> elements = new ArrayList<>();
        for (Proposition p : file.propositions()) {
            int start = utf16Offset(file.text(), p.start()), end = utf16Offset(file.text(), p.end());
            if (start < doc.reasonRange().start() || end > doc.reasonRange().end() || start >= end ||
                    !Objects.equals(p.text(), file.text().substring(start, end)) ||
                    !hasText(p.code()) || !Objects.equals(p.level1(), level1(p.code(), p.sub())))
                throw FormalProblem.invalid("交换要素文本、范围或类型不匹配");
            elements.add(new Element(p.id(), p.seq(), start, end, p.code(), p.sub()));
        }
        Snapshot incoming = new Snapshot(seed.scopeId(), revision.id(), guide, elements, file.relations());
        validateReferences(incoming, file.groups());
        List<Issue> issues = rules.validate(doc, incoming, Phase.RELATION, true);
        if (!issues.isEmpty()) throw new FormalProblem(422, "INVALID_ARGUMENT", "交换文件未通过完整标注校验", issues, null);
        Map<String, Object> graph = rules.compile(doc, incoming);
        if (graph == null) throw new IllegalStateException("Annotation graph compiler returned null");
        List<Group> derived = rules.exchangeGroups(doc, incoming, graph);
        if (derived == null || !groupSignatures(file.groups()).equals(groupSignatures(derived)))
            throw FormalProblem.invalid("交换文件分组与标注关系不一致");
        return projectValidated(incoming, phase, seed);
    }

    private Snapshot projectValidated(Snapshot source, Phase phase, Snapshot seed) {
        if (phase == Phase.CUT) {
            List<Element> elements = source.elements().stream().map(e -> new Element(ids.get(), e.seq(), e.start(),
                    e.end(), null, null)).toList();
            return new Snapshot(seed.scopeId(), seed.revisionId(), seed.guideVersion(), elements, List.of());
        }
        Map<Range, Element> byRange = new HashMap<>();
        for (Element element : source.elements()) {
            if (byRange.put(new Range(element.start(), element.end()), element) != null)
                throw FormalProblem.invalid("交换文件存在重复切分范围");
        }
        if (byRange.size() != seed.elements().size()) throw FormalProblem.invalid("交换切分与已确认切分不一致");
        Map<String, String> mapping = new HashMap<>();
        List<Element> classified = new ArrayList<>();
        for (Element canonical : seed.elements()) {
            Element imported = byRange.get(new Range(canonical.start(), canonical.end()));
            if (imported == null) throw FormalProblem.invalid("交换切分与已确认切分不一致");
            mapping.put(imported.id(), canonical.id());
            if (phase == Phase.RELATION && (!Objects.equals(canonical.code(), imported.code()) ||
                    !Objects.equals(canonical.sub(), imported.sub())))
                throw FormalProblem.invalid("交换要素类型与已确认要素不一致");
            classified.add(new Element(canonical.id(), imported.seq(), canonical.start(), canonical.end(), imported.code(), imported.sub()));
        }
        if (phase == Phase.ELEMENT)
            return new Snapshot(seed.scopeId(), seed.revisionId(), seed.guideVersion(), classified, List.of());
        for (Relation relation : source.relations()) mapping.put(relation.relationId(), ids.get());
        List<Relation> relations = source.relations().stream().map(r -> new Relation(mapping.get(r.relationId()), r.kind(),
                r.args().stream().map(arg -> new Ref(arg.op(), mapping.get(arg.id()))).toList())).toList();
        return new Snapshot(seed.scopeId(), seed.revisionId(), seed.guideVersion(), seed.elements(), relations);
    }

    private record GroupSignature(String kind, List<Ref> members) { }
    private static Map<GroupSignature, Long> groupSignatures(List<Group> groups) {
        return groups.stream().collect(Collectors.groupingBy(g -> new GroupSignature(g.kind(), g.members()), Collectors.counting()));
    }

    private static void validateReferences(Snapshot snapshot, List<Group> groups) {
        Map<String, String> types = new HashMap<>();
        for (Element e : snapshot.elements()) register(types, e.id(), "proposition");
        for (Relation r : snapshot.relations()) {
            if (!hasText(r.kind())) throw FormalProblem.invalid("关系类型不能为空");
            register(types, r.relationId(), "relation");
        }
        for (Relation r : snapshot.relations()) for (Ref ref : r.args()) validateRef(types, ref);
        if (groups == null) throw new IllegalStateException("Annotation group list unavailable");
        Set<String> groupIds = new HashSet<>();
        for (Group g : groups) {
            if (!hasText(g.id()) || !groupIds.add(g.id()) || !hasText(g.kind()))
                throw FormalProblem.invalid("交换文件分组标识或类型无效");
            for (Ref ref : g.members()) validateRef(types, ref);
        }
    }

    private static void register(Map<String, String> entries, String id, String kind) {
        if (!hasText(id) || entries.putIfAbsent(id, kind) != null)
            throw FormalProblem.invalid("交换要素和关系标识必须唯一");
    }
    private static void validateRef(Map<String, String> entries, Ref ref) {
        if (!hasText(ref.id()) || !Objects.equals(entries.get(ref.id()), ref.op()) || !entries.containsKey(ref.id()))
            throw FormalProblem.invalid("交换文件存在断开的要素或关系引用");
    }
    private static String level1(String code, String sub) {
        if (!hasText(sub)) return code;
        return sub.startsWith(code + "-") || sub.equals(code) ? sub : code + "-" + sub;
    }
    private static boolean hasText(String value) { return value != null && !value.isBlank(); }
    private static void requireDocument(FormalPlatformAccess.Revision revision, Document doc) {
        if (revision == null || !hasText(revision.documentId()) || doc == null || !revision.id().equals(doc.revisionId()) ||
                doc.text() == null || doc.reasonRange() == null || doc.reasonRange().start() < 0 ||
                doc.reasonRange().end() > doc.text().length() || doc.reasonRange().start() >= doc.reasonRange().end())
            throw new IllegalStateException("Frozen document identity or text unavailable");
    }
    static int codePointOffset(String text, int index) {
        if (index < 0 || index > text.length() || index > 0 && index < text.length() &&
                Character.isHighSurrogate(text.charAt(index - 1)) && Character.isLowSurrogate(text.charAt(index)))
            throw FormalProblem.invalid("UTF-16 区间无效");
        return text.codePointCount(0, index);
    }
    static int utf16Offset(String text, Integer codePoint) {
        if (codePoint == null || codePoint < 0 || codePoint > text.codePointCount(0, text.length()))
            throw FormalProblem.invalid("Unicode 码点区间无效");
        return text.offsetByCodePoints(0, codePoint);
    }
}
