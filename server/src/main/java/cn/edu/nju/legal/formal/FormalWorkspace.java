package cn.edu.nju.legal.formal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Frozen, stage-specific records owned by the formal annotation module. */
public final class FormalWorkspace {
    private FormalWorkspace() { }

    public enum Phase { CUT, ELEMENT, RELATION }
    public enum ReviewStatus { OPEN, PASSED, RETURNED }
    public enum Decision { PASS, RETURN }
    public record Range(int start, int end) { }
    public record Document(String revisionId, String text, Range reasonRange) { }
    public record Element(String id, Integer seq, int start, int end, String code, String sub) { }
    public record Ref(String op, String id) { }
    public record Group(String id, String kind, List<Ref> members) {
        public Group { members = List.copyOf(members); }
    }
    public record Relation(String relationId, String kind, List<Ref> args) {
        public Relation { args = List.copyOf(args); }
    }
    public record Snapshot(String scopeId, String revisionId, String guideVersion,
                           List<Element> elements, List<Relation> relations) {
        public Snapshot {
            elements = List.copyOf(elements);
            relations = List.copyOf(relations);
        }
    }
    public record Draft(String assignmentId, long rev, String phaseContext, Snapshot snapshot,
                        Map<String, Object> layout, Instant updatedAt) {
        public Draft { layout = frozenMap(layout); }
    }
    public record Round(String id, String taskItemId, Phase phase, int roundNo,
                        List<String> participants, long phaseSourceRev, ReviewStatus status,
                        Snapshot confirmedSnapshot, Metric metric, String reviewerId,
                        String reason, Instant decidedAt) {
        public Round { participants = List.copyOf(participants); }
        public Round collect() {
            return new Round(id, taskItemId, phase, roundNo, participants, phaseSourceRev + 1,
                    status, null, null, null, null, null);
        }
        public Round decide(Decision decision, Snapshot snapshot, Metric result, String reviewer,
                            String reason, Instant at) {
            return new Round(id, taskItemId, phase, roundNo, participants, phaseSourceRev,
                    decision == Decision.PASS ? ReviewStatus.PASSED : ReviewStatus.RETURNED,
                    snapshot, result, reviewer, reason, at);
        }
    }
    public record PhaseSubmission(String id, String roundId, String assignmentId, long draftRev,
                                  String requestId, Snapshot snapshot, Instant submittedAt) { }
    public record Metric(String version, BigDecimal percent) { }
    public record Issue(String id, String path, String reason) { }
    public record Submission(String id, String assignmentId, String requestId, long draftRev,
                             String revisionId, String guideVersion, String elementRev, Snapshot snapshot,
                             Map<String, Object> graph, Map<String, Object> layout, Instant submittedAt,
                             FormalTask.Stage stageAtSubmit) {
        public Submission { graph = frozenMap(graph); layout = frozenMap(layout); }
    }
    public record Receipt(String objectId, String assignmentId, Long draftRev, Phase phase,
                          Integer roundNo, Long phaseSourceRev, FormalTask.Stage stage, Instant at) { }
    public record ReceiptKey(String teamId, String actorId, String operation, String requestId) { }
    public record StoredReceipt(String fingerprint, Receipt response) { }

    static void validateElementRanges(Document doc, Snapshot snapshot) {
        Set<String> ids = new HashSet<>();
        for (Element e : snapshot.elements()) {
            if (e.id() == null || e.id().isBlank() || !ids.add(e.id()) ||
                    e.start() < doc.reasonRange().start() || e.end() > doc.reasonRange().end() || e.start() >= e.end() ||
                    splitsSurrogate(doc.text(), e.start()) || splitsSurrogate(doc.text(), e.end()))
                throw FormalProblem.invalid("要素标识或文本范围无效");
        }
    }

    private static boolean splitsSurrogate(String text, int index) {
        return index > 0 && index < text.length() && Character.isHighSurrogate(text.charAt(index - 1))
                && Character.isLowSurrogate(text.charAt(index));
    }

    /** Layout and graph are opaque JSON trees, copied at recording time. */
    public static Map<String, Object> frozenMap(Map<String, Object> input) {
        if (input == null) return Map.of();
        Map<String, Object> copy = new LinkedHashMap<>();
        input.forEach((key, value) -> copy.put(key, freeze(value)));
        return Collections.unmodifiableMap(copy);
    }

    private static Object freeze(Object value) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof List<?> list) return list.stream().map(FormalWorkspace::freeze).toList();
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entry) -> {
                if (!(key instanceof String text)) throw FormalProblem.invalid("布局或图示包含非文本键");
                copy.put(text, freeze(entry));
            });
            return Collections.unmodifiableMap(copy);
        }
        throw FormalProblem.invalid("布局或图示包含非JSON数据");
    }
}
