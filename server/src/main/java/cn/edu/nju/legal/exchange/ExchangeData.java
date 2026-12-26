package cn.edu.nju.legal.exchange;

import cn.edu.nju.legal.formal.FormalReview;
import cn.edu.nju.legal.formal.FormalWorkspace.*;
import java.time.Instant;
import java.util.*;
import static cn.edu.nju.legal.formal.FormalWorkspace.frozenMap;

/** Exchange file schema, archived export and browser rendering manifest. */
public final class ExchangeData {
    private ExchangeData() { }
    public static final String SCHEMA_VERSION = "1.0";
    public enum Format { JSON, CSV, XLSX, SVG, PNG, JPG }
    public enum Status { PENDING, GENERATING, COMPLETED, FAILED, CANCELLED }
    public record Span(Integer start, Integer end) { }
    public record Proposition(String id, Integer seq, Integer start, Integer end, String text,
                              String level1, String code, String sub) { }
    public record ExchangeFile(String schemaVersion, String documentId, String revisionId, String guidelineVersion,
                               String title, String text, Span reasonRange, List<Proposition> propositions,
                               List<Relation> relations, List<Group> groups, String finalId, Long reviewRev,
                               Long sourceSetRev, List<FormalReview.Source> sources, List<String> candidateSubmissionIds,
                               List<FormalReview.Dispute> disputes, String finalizedBy, Instant finalizedAt) {
        public ExchangeFile {
            propositions = List.copyOf(propositions); relations = List.copyOf(relations); groups = List.copyOf(groups);
            sources = List.copyOf(sources); candidateSubmissionIds = List.copyOf(candidateSubmissionIds);
            disputes = List.copyOf(disputes);
        }
    }
    public record GraphInput(String finalId, String revisionId, String guideVersion, Snapshot snapshot, Document document, Map<String, Object> graph,
                             Map<String, Object> layout) {
        public GraphInput { graph = frozenMap(graph); layout = frozenMap(layout); }
    }
    public record FrozenItem(ExchangeFile file, GraphInput graphInput) { }
    public record FileEntry(String name, Format format, String sha256, long bytes) { }
    public record WebFile(String name, Format format, String graphInputSha256) { }
    public record ManifestItem(String finalId, String documentId, String revisionId, String guideVersion,
                               String snapshotSha256, GraphInput graphInput, String graphInputSha256,
                               List<FileEntry> files, List<WebFile> webFiles) {
        public ManifestItem { files = List.copyOf(files); webFiles = List.copyOf(webFiles); }
    }
    public record Manifest(String exportId, Instant createdAt, List<Format> formats, List<ManifestItem> items) {
        public Manifest { formats = List.copyOf(formats); items = List.copyOf(items); }
    }
    public record ExportRecord(String id, String teamId, String actorId, String requestId, String fingerprint,
                               Instant createdAt, Instant updatedAt, Status status, List<Format> formats,
                               List<FrozenItem> frozenItems, Manifest manifest, String archiveSha256, String failureReason) {
        public ExportRecord { formats = List.copyOf(formats); frozenItems = List.copyOf(frozenItems); }
        public ExportRecord change(Status next, Instant at, Manifest manifest, String checksum, String failure) {
            return new ExportRecord(id, teamId, actorId, requestId, fingerprint, createdAt, at, next,
                    formats, frozenItems, manifest, checksum, failure);
        }
    }
    public record ExportView(String exportId, Status status, List<Format> formats, List<String> finalIds,
                             Manifest manifest, String archiveSha256, String failureReason, Instant createdAt, Instant updatedAt) {
        public static ExportView from(ExportRecord record) {
            return new ExportView(record.id(), record.status(), record.formats(),
                    record.frozenItems().stream().map(item -> item.file().finalId()).toList(),
                    record.manifest(), record.archiveSha256(), record.failureReason(), record.createdAt(), record.updatedAt());
        }
    }
    public record CreateInput(List<String> finalIds, List<Format> formats, String requestId) { }
    public record Result(ExportView export, boolean replayed) { }
    public record ExportPage(List<ExportView> exports, int total) { }
    public record Download(String name, String sha256, byte[] bytes) {
        public Download { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }
    public record ImportReport(String schemaVersion, String revisionId, String guideVersion, Phase phase,
                               int elementCount, int relationCount, int importedRelationCount, String fileSha256) { }
    public record ImportResult(long draftRev, ImportReport importReport) { }
}
