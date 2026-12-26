package cn.edu.nju.legal.formal;

import java.time.Instant;
import java.util.*;
import static cn.edu.nju.legal.formal.FormalReview.*;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalReviewService.hasText;

/** Verifies explicit source-to-target mappings, including ordered nested relation arguments. */
final class FormalReviewSources {
    private FormalReviewSources() { }
    private record Entry(Element element, Relation relation) {
        String op() { return element == null ? "relation" : "proposition"; }
    }
    private record Link(String target, String submission, String source) { }

    static boolean contains(Snapshot snapshot, String id) {
        return snapshot.elements().stream().anyMatch(e -> id.equals(e.id())) ||
                snapshot.relations().stream().anyMatch(r -> id.equals(r.relationId()));
    }

    static void validate(Snapshot snapshot, List<SourceInput> sources, List<Candidate> candidates) {
        if (sources == null) throw FormalProblem.invalid("请提供裁定来源");
        Map<String, Entry> targets = entries(snapshot);
        Map<String, Map<String, Entry>> originals = new HashMap<>();
        for (Candidate candidate : candidates) {
            Submission submission = candidate.submission();
            originals.put(submission.id(), entries(submission.snapshot()));
        }
        Set<Link> links = new HashSet<>();
        Set<String> covered = new HashSet<>();
        Set<String> manual = new HashSet<>();
        for (SourceInput source : sources) {
            if (source == null || source.decision() == null || !targets.containsKey(source.targetId()))
                throw FormalProblem.invalid("裁定来源必须定位真实目标条目并注明处理方式");
            String targetId = source.targetId();
            if (!links.add(new Link(targetId, source.sourceSubmissionId(), source.sourceEntryId())))
                throw issue(targetId, "sources", "DUPLICATE_SOURCE");
            covered.add(targetId);
            if (source.decision() == SourceDecision.MANUAL) {
                if (source.sourceSubmissionId() != null || source.sourceEntryId() != null || !hasText(source.reason()))
                    throw issue(targetId, "sources", "MANUAL_REASON_REQUIRED");
                manual.add(targetId);
                continue;
            }
            Map<String, Entry> original = originals.get(source.sourceSubmissionId());
            Entry prior = original == null ? null : original.get(source.sourceEntryId());
            if (prior == null) throw issue(targetId, "sources", "SOURCE_NOT_IN_CURRENT_CANDIDATES");
            Entry target = targets.get(targetId);
            if (!target.op().equals(prior.op())) throw issue(targetId, "sources", "SOURCE_ENTRY_KIND_MISMATCH");
            if (source.decision() == SourceDecision.REANNOTATE && !hasText(source.reason()))
                throw issue(targetId, "sources", "REANNOTATION_REASON_REQUIRED");
        }
        for (String id : targets.keySet()) {
            if (!covered.contains(id)) throw issue(id, "sources", "SOURCE_REQUIRED");
            if (manual.contains(id) && sources.stream().anyMatch(s -> id.equals(s.targetId()) && s.decision() != SourceDecision.MANUAL))
                throw issue(id, "sources", "MANUAL_SOURCE_CONFLICT");
        }
        for (SourceInput source : sources) {
            if (source.decision() != SourceDecision.ADOPT) continue;
            Entry target = targets.get(source.targetId());
            Entry prior = originals.get(source.sourceSubmissionId()).get(source.sourceEntryId());
            if (target.element() != null) {
                if (!sameElement(target.element(), prior.element()))
                    throw issue(source.targetId(), "sources", "ADOPTED_ELEMENT_CHANGED");
            } else {
                validateAdoptedRelation(source, target.relation(), prior.relation(), links);
            }
        }
    }

    private static boolean sameElement(Element target, Element original) {
        return target.start() == original.start() && target.end() == original.end() &&
                Objects.equals(target.code(), original.code()) && Objects.equals(target.sub(), original.sub());
    }

    private static void validateAdoptedRelation(SourceInput link, Relation target, Relation source, Set<Link> links) {
        if (!Objects.equals(target.kind(), source.kind()) || target.args().size() != source.args().size())
            throw issue(target.relationId(), "sources", "ADOPTED_RELATION_CHANGED");
        for (int i = 0; i < target.args().size(); i++) {
            Ref to = target.args().get(i);
            Ref from = source.args().get(i);
            if (!Objects.equals(to.op(), from.op()) ||
                    !links.contains(new Link(to.id(), link.sourceSubmissionId(), from.id())))
                throw issue(target.relationId(), "args[" + i + "]", "SOURCE_ENDPOINT_MAPPING_REQUIRED");
        }
    }

    private static Map<String, Entry> entries(Snapshot snapshot) {
        Map<String, Entry> result = new LinkedHashMap<>();
        for (Element e : snapshot.elements()) add(result, e.id(), new Entry(e, null));
        for (Relation r : snapshot.relations()) add(result, r.relationId(), new Entry(null, r));
        for (Relation r : snapshot.relations()) {
            for (int i = 0; i < r.args().size(); i++) {
                Ref ref = r.args().get(i);
                Entry target = result.get(ref.id());
                if (target == null || !target.op().equals(ref.op()))
                    throw issue(r.relationId(), "args[" + i + "]", "DANGLING_REFERENCE");
            }
        }
        return result;
    }

    private static void add(Map<String, Entry> entries, String id, Entry entry) {
        if (!hasText(id) || entries.putIfAbsent(id, entry) != null)
            throw FormalProblem.invalid("裁定要素及关系必须使用唯一稳定标识");
    }

    static List<Source> record(Snapshot snapshot, List<SourceInput> sources, ReviewDraft prior,
                               long sourceSetRev, String actor, Instant at) {
        Map<SourceInput, Source> previous = new HashMap<>();
        Map<String, Entry> current = entries(snapshot);
        if (prior != null && prior.sourceSetRev() == sourceSetRev) {
            Map<String, Entry> old = entries(prior.snapshot());
            for (Source source : prior.sources()) {
                if (Objects.equals(old.get(source.targetId()), current.get(source.targetId())))
                    previous.put(source.input(), source);
            }
        }
        return sources.stream().map(s -> previous.getOrDefault(s, new Source(s.targetId(), s.sourceSubmissionId(),
                s.sourceEntryId(), s.decision(), s.reason(), actor, at))).toList();
    }

    private static FormalProblem issue(String id, String path, String reason) {
        return new FormalProblem(422, "INVALID_ARGUMENT", "裁定来源映射无效",
                List.of(new Issue(id, path, reason)), null);
    }
}
