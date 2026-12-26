package cn.edu.nju.legal.formal;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;

/** Shared document and annotation capabilities. Production adapters must use real platform data and rules. */
public interface FormalAnnotationAccess {
    Optional<Document> document(String teamId, String revisionId);

    /** For draft edits, allow incomplete labels; for phase/final submissions require the phase's full validation. */
    List<Issue> validate(Document document, Snapshot snapshot, Phase phase, boolean complete);

    /** CUT percent is boundary difference; ELEMENT percent is label agreement. Algorithm belongs to annotation. */
    Metric compare(Document document, Phase phase, String guideVersion, List<Snapshot> candidates);

    /** Align independent submissions using the shared guideline's difference rules. */
    FormalReview.DifferenceReport differences(Document document, List<Submission> candidates);

    /** Builds graph from the same validated immutable snapshot that will be submitted. */
    Map<String, Object> compile(Document document, Snapshot snapshot);

    /** Exchange groups reference stable element/relation IDs in the snapshot and use the frozen graph. */
    List<Group> exchangeGroups(Document document, Snapshot snapshot, Map<String, Object> graph);
}
