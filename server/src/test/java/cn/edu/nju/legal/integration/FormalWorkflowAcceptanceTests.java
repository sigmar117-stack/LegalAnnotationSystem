package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.LegalApplication;
import cn.edu.nju.legal.document.DocumentService;
import cn.edu.nju.legal.exchange.ExchangeData;
import cn.edu.nju.legal.exchange.JacksonExchangeJson;
import cn.edu.nju.legal.formal.FormalReview;
import cn.edu.nju.legal.formal.FormalReviewService;
import cn.edu.nju.legal.formal.FormalTaskService;
import cn.edu.nju.legal.formal.FormalWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.HttpMethod.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = LegalApplication.class,
    properties = "server.address=127.0.0.1")
@EnabledIfEnvironmentVariable(named = "LEGAL_FORMAL_TEST_DB_URL", matches = ".+")
class FormalWorkflowAcceptanceTests extends FormalPlatformTestSupport {
    @LocalServerPort int port;

    record Sample(String documentId, String revision, String title, String text) {
        int split() { return text.indexOf('。') + 1; }
    }

    record Item(String id, Sample document, List<String> assignments) {
        String path() { return "/task-items/" + id; }
    }

    record Reply(int status, HttpHeaders headers, byte[] bytes) { }

    private RestClient http;
    private String manager;
    private String curator;
    private List<String> annotators;

    @Test
    void twoDocumentsReachExportAndReimportThroughRealHttp() throws Exception {
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(20));
        http = RestClient.builder().baseUrl("http://127.0.0.1:" + port).requestFactory(factory).build();
        manager = session("admin@test.local");
        curator = session("cur1@test.local");
        annotators = List.of(session("ann1@test.local"), session("ann2@test.local"));
        String outsider = session("owner-b@test.local");
        Sample first = importDocument("合成交货争议", "𠀀已交货。乙应付款。", true);
        Sample second = importDocument("合成还款争议", "丙已还款。丁确认收讫。", false);
        JsonNode task = createAndStart(List.of(first, second));
        Item a = item(task, first);
        Item b = item(task, second);
        String taskId = task.path("taskId").asText();
        String revisedText = "甲已交货。乙已经付款。";
        var revisionInput = new DocumentService.Input(first.revision(), null, first.title(), "判决书",
            revisedText, 0, revisedText.length(), Map.of());
        JsonNode revised = ok(PUT, scope("/documents/" + first.documentId()), manager, revisionInput, 200);
        assertNotEquals(first.revision(), revised.path("revisionId").asText());
        assertEquals(revisedText, revised.path("text").asText());

        reject(GET, scope(a.path() + "/candidates"), curator, null, 409, "INVALID_STATE");
        reject(GET, scope(workspacePath(a.assignments().get(0))), annotators.get(1), null, 403, "FORBIDDEN");
        reject(GET, "/api/formal/teams/team-b" + workspacePath(a.assignments().get(0)),
            manager, null, 403, "FORBIDDEN");

        for (Item item : List.of(a, b)) {
            collect(item, Phase.CUT, item == a);
            if (item == a) {
                JsonNode returned = decide(item, Phase.CUT, Decision.RETURN);
                assertEquals(1, returned.path("roundNo").asInt());
                JsonNode newRound = ok(GET, scope(workspacePath(item.assignments().get(0))), annotators.get(0), null, 200);
                assertEquals("请复核切分", newRound.path("returnReason").asText());
                collect(item, Phase.CUT, false);
            }
            decide(item, Phase.CUT, Decision.PASS);
            if (item == a) rejectInvalidLabel(item);
            collect(item, Phase.ELEMENT, false);
            decide(item, Phase.ELEMENT, Decision.PASS);
            for (int i = 0; i < annotators.size(); i++) {
                String assignment = item.assignments().get(i);
                long draft = save(item, i, Phase.RELATION, false);
                var submit = new FormalWorkspaceService.SubmitInput(draft, id());
                JsonNode receipt = ok(POST, scope("/assignments/" + assignment + "/submissions"), annotators.get(i), submit, 201);
                assertEquals(item == b && i == 1 ? "REVIEWING" : "ANNOTATING", receipt.path("stage").asText());
                assertEquals(receipt, ok(POST, scope("/assignments/" + assignment + "/submissions"), annotators.get(i), submit, 200));
            }
            if (item == a) {
                long sourceRev = jdbc.queryForObject("SELECT source_set_rev FROM formal_task_item WHERE id=?",
                    Long.class, a.id());
                assertFormalReviewBlocked(a, sourceRev);
                assertEquals(0, ok(GET, scope(b.path() + "/phase-review?phase=CUT"), curator, null, 200)
                    .path("submittedCount").asInt(-1));

                // A stale task stage must not expose even the first item's complete submissions.
                assertEquals(1, jdbc.update("UPDATE formal_task SET stage='REVIEWING' WHERE id=?", taskId));
                try {
                    assertFormalReviewBlocked(a, sourceRev);
                } finally {
                    jdbc.update("UPDATE formal_task SET stage='ANNOTATING' WHERE id=?", taskId);
                }
            }
        }
        System.out.println("ACCEPTANCE two documents: import, frozen revision, v1.2 validation, CUT return/retry, ELEMENT pass and formal submission replay");

        String finalA = adjudicate(a, true, "REVIEWING");
        JsonNode firstFinal = ok(GET, scope("/finals?taskId=" + taskId), manager, null, 200);
        assertEquals(1, firstFinal.path("total").asInt());
        assertEquals(finalA, firstFinal.at("/finals/0/finalId").asText());
        assertFalse(firstFinal.at("/finals/0/exportable").asBoolean(true));
        reject(POST, scope("/exports"), manager,
            new ExchangeData.CreateInput(List.of(finalA), List.of(ExchangeData.Format.JSON), id()), 409, "INVALID_STATE");
        String finalB = adjudicate(b, false, "OUTPUT");
        JsonNode finals = ok(GET, scope("/finals?taskId=" + taskId), manager, null, 200);
        assertEquals(2, finals.path("total").asInt());
        assertEquals(first.text(), ok(GET, scope("/finals/" + finalA), manager, null, 200).at("/document/text").asText());

        var export = new ExchangeData.CreateInput(List.of(finalA, finalB), List.of(ExchangeData.Format.JSON,
            ExchangeData.Format.CSV, ExchangeData.Format.XLSX, ExchangeData.Format.SVG,
            ExchangeData.Format.PNG, ExchangeData.Format.JPG), id());
        JsonNode exported = ok(POST, scope("/exports"), manager, export, 201);
        assertEquals("COMPLETED", exported.path("status").asText());
        assertEquals(exported, ok(POST, scope("/exports"), manager, export, 200));
        String archivePath = "/exports/" + exported.path("exportId").asText() + "/file";
        reject(GET, "/api/formal/teams/team-b" + archivePath, outsider, null, 403, "FORBIDDEN");
        Reply archive = send(GET, scope(archivePath), manager, null);
        assertStatus(200, archive);
        assertEquals(MediaType.parseMediaType("application/zip"), archive.headers().getContentType());
        assertEquals(exported.path("archiveSha256").asText(), archive.headers().getFirst("X-Archive-SHA256"));
        assertEquals(archive.headers().getFirst("X-Archive-SHA256"), sha256(archive.bytes()));
        Map<String, byte[]> entries = unpack(archive.bytes());
        assertEquals(13, entries.size());
        var manifest = json.treeToValue(exported.path("manifest"), ExchangeData.Manifest.class);
        assertEquals(2, manifest.items().size());
        for (var entry : manifest.items()) {
            assertEquals(6, entry.files().size());
            assertEquals(3, entry.webFiles().size());
            for (var file : entry.files()) {
                byte[] content = entries.get(file.name());
                assertNotNull(content, file.name());
                assertEquals(file.bytes(), content.length);
                assertEquals(file.sha256(), sha256(content));
            }
        }
        assertEquals(2, json.readTree(entries.get("manifest.json")).path("items").size());
        byte[] transfer = entries.get("final-" + finalA + ".json");
        var exchanged = new JacksonExchangeJson().decode(transfer);
        assertEquals(first.text(), exchanged.text());
        assertEquals(first.split() - 1, exchanged.propositions().get(0).end());

        JsonNode importTask = createAndStart(List.of(first, second));
        Item firstTarget = item(importTask, first);
        Item secondTarget = item(importTask, second);
        importJson(secondTarget, transfer, 422, "INVALID_ARGUMENT");
        JsonNode imported = importJson(firstTarget, transfer, 200, null);
        assertEquals("CUT", imported.at("/importReport/phase").asText());
        assertEquals(0, imported.at("/importReport/importedRelationCount").asInt(-1));
        String assignment = firstTarget.assignments().get(0);
        JsonNode importedDraft = ok(GET, scope(workspacePath(assignment)), annotators.get(0), null, 200);
        assertEquals(first.split(), importedDraft.at("/snapshot/elements/0/end").asInt());
        assertEquals(0, importedDraft.at("/snapshot/relations").size());
        assertTrue(importedDraft.path("submission").isNull());
        collect(firstTarget, Phase.CUT, false);
        decide(firstTarget, Phase.CUT, Decision.PASS);
        collect(firstTarget, Phase.ELEMENT, false);
        decide(firstTarget, Phase.ELEMENT, Decision.PASS);
        JsonNode importedRelation = importJson(firstTarget, transfer, 200, null);
        assertEquals("RELATION", importedRelation.at("/importReport/phase").asText());
        assertEquals(1, importedRelation.at("/importReport/importedRelationCount").asInt(-1));
        JsonNode relationDraft = ok(GET, scope(workspacePath(assignment)), annotators.get(0), null, 200);
        assertEquals("S", relationDraft.at("/snapshot/relations/0/kind").asText());
        assertEquals("e1", relationDraft.at("/snapshot/relations/0/args/0/id").asText());
        assertEquals("e2", relationDraft.at("/snapshot/relations/0/args/1/id").asText());
        assertTrue(relationDraft.path("submission").isNull());
        JsonNode archived = ok(DELETE, scope("/documents/" + first.documentId()), manager, null, 200);
        assertEquals("ARCHIVED", archived.path("status").asText());
        JsonNode afterArchive = ok(GET, scope(workspacePath(assignment)), annotators.get(0), null, 200);
        assertEquals(first.revision(), afterArchive.at("/document/revisionId").asText());
        assertEquals(first.text(), afterArchive.at("/document/text").asText());
        assertEquals(2, ok(GET, scope("/finals?taskId=" + taskId), manager, null, 200).path("total").asInt());
        System.out.println("ACCEPTANCE two documents: adjudication, disputes, per-item finals, archive checksums and revision-safe multipart reimport");
    }

    private void assertFormalReviewBlocked(Item item, long sourceRev) {
        String workspace = scope("/workspaces/review/" + item.id());
        reject(GET, scope(item.path() + "/candidates"), curator, null, 409, "INVALID_STATE");
        reject(GET, workspace, curator, null, 409, "INVALID_STATE");
        reject(GET, workspace + "/history", curator, null, 409, "INVALID_STATE");
        reject(GET, scope(item.path() + "/submission-history"), curator, null, 409, "INVALID_STATE");
        reject(POST, scope(item.path() + "/final"), curator, new FormalReviewService.FinalInput(1, sourceRev, id()),
            409, "INVALID_STATE");
    }

    private Sample importDocument(String title, String text, boolean upload) {
        Object source = Map.of("text", text);
        if (upload) {
            var fields = new LinkedMultiValueMap<String, Object>();
            fields.add("file", new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8)) {
                @Override public String getFilename() { return "synthetic-judgment.txt"; }
            });
            source = fields;
        }
        JsonNode preview = ok(POST, scope("/previews"), manager, source, 200);
        assertEquals(text, preview.path("text").asText());
        var input = new DocumentService.Input(null, preview.path("previewId").asText(), title, "判决书", text,
            preview.path("reasonStart").asInt(), preview.path("reasonEnd").asInt(), Map.of());
        JsonNode document = ok(POST, scope("/documents"), manager, input, 201);
        assertEquals(text, document.path("text").asText());
        return new Sample(document.path("documentId").asText(), document.path("revisionId").asText(), title, text);
    }

    private void rejectInvalidLabel(Item item) {
        String assignment = item.assignments().get(0);
        String path = scope(workspacePath(assignment));
        String annotator = annotators.get(0);
        JsonNode state = ok(GET, path, annotator, null, 200);
        var invalid = new Snapshot(assignment, item.document().revision(), GUIDE, List.of(
            new Element("e1", null, 0, item.document().split(), "INVALID", null),
            new Element("e2", 1, item.document().split(), item.document().text().length(), "SM", "SM-C")), List.of());
        JsonNode rejected = reject(PUT, path + "/draft", annotator, new FormalWorkspaceService.SaveInput(
            state.path("draftRev").asLong(), state.path("phaseContext").asText(), id(), invalid, Map.of()), 422, "INVALID_ARGUMENT");
        assertTrue(rejected.path("issues").findValuesAsText("reason").contains("INVALID_LABEL"));
    }

    private JsonNode createAndStart(List<Sample> documents) {
        var items = documents.stream().map(doc ->
            new FormalTaskService.ItemInput(doc.revision(), null, null, List.of(FIRST, SECOND))).toList();
        var create = new FormalTaskService.CreateInput("双篇联合验收", GUIDE, Instant.now().plusSeconds(1200),
            CURATOR, List.of(CURATOR), items, id());
        JsonNode created = ok(POST, scope("/tasks"), manager, create, 201);
        assertEquals("DRAFT", created.path("stage").asText());
        JsonNode task = ok(POST, scope("/tasks/" + created.path("taskId").asText() + "/start"), manager,
            Map.of("requestId", id()), 200);
        assertEquals("ANNOTATING", task.path("stage").asText());
        return task;
    }

    private Item item(JsonNode task, Sample sample) {
        for (JsonNode item : task.path("items")) {
            if (sample.revision().equals(item.path("revisionId").asText())) {
                Map<String, String> assignments = new LinkedHashMap<>();
                for (JsonNode assignment : item.path("assignments"))
                    assignments.put(assignment.path("userId").asText(), assignment.path("assignmentId").asText());
                return new Item(item.path("taskItemId").asText(), sample, List.of(assignments.get(FIRST), assignments.get(SECOND)));
            }
        }
        throw new AssertionError("Unknown synthetic revision " + sample.revision());
    }

    private void collect(Item item, Phase phase, boolean staleCheck) {
        for (int i = 0; i < annotators.size(); i++) {
            long version = save(item, i, phase, staleCheck && i == 0);
            ok(POST, scope("/assignments/" + item.assignments().get(i) + "/phase-submissions"), annotators.get(i),
                new FormalWorkspaceService.PhaseInput(phase, version, id()), 201);
            JsonNode review = phaseReview(item, phase);
            assertEquals(i == 1, review.path("ready").asBoolean());
            assertEquals(i == 0 ? 0 : 2, review.path("candidates").size());
        }
    }

    private long save(Item item, int index, Phase phase, boolean staleCheck) {
        String actor = annotators.get(index);
        String assignment = item.assignments().get(index);
        String path = scope(workspacePath(assignment));
        JsonNode state = ok(GET, path, actor, null, 200);
        assertEquals(phase.name(), state.path("phase").asText());
        assertEquals(item.document().text(), state.at("/document/text").asText());
        long previous = state.path("draftRev").asLong();
        String context = state.path("phaseContext").asText();
        Snapshot snapshot = snapshot(item, assignment, phase);
        JsonNode saved = ok(PUT, path + "/draft", actor,
            new FormalWorkspaceService.SaveInput(previous, context, id(), snapshot, Map.of()), 200);
        long version = saved.path("draftRev").asLong();
        assertEquals(previous + 1, version);
        if (staleCheck) {
            JsonNode stale = reject(PUT, path + "/draft", actor,
                new FormalWorkspaceService.SaveInput(previous, context, id(), snapshot, Map.of()), 409, "VERSION_CONFLICT");
            assertEquals(version, stale.path("currentRev").asLong());
        }
        return version;
    }

    private JsonNode phaseReview(Item item, Phase phase) {
        return ok(GET, scope(item.path() + "/phase-review?phase=" + phase), curator, null, 200);
    }

    private JsonNode decide(Item item, Phase phase, Decision decision) {
        JsonNode round = phaseReview(item, phase).path("round");
        var input = new FormalWorkspaceService.DecisionInput(phase, round.path("roundNo").asInt(),
            round.path("phaseSourceRev").asLong(), decision, decision == Decision.RETURN ? "请复核切分" : null,
            decision == Decision.PASS ? snapshot(item, item.id(), phase) : null, id());
        return ok(POST, scope(item.path() + "/phase-review/decisions"), curator, input, 200);
    }

    private String adjudicate(Item item, boolean withDispute, String expectedStage) {
        JsonNode candidates = ok(GET, scope(item.path() + "/candidates"), curator, null, 200);
        assertEquals(2, candidates.path("candidates").size());
        long sourceVersion = candidates.path("sourceSetRev").asLong();
        String adopted = candidates.at("/candidates/0/submission/id").asText();
        List<FormalReview.SourceInput> sources = List.of("e1", "e2", "r1").stream().map(entry ->
            new FormalReview.SourceInput(entry, adopted, entry, FormalReview.SourceDecision.ADOPT, null)).toList();
        String reviewPath = scope("/workspaces/review/" + item.id());
        long previous = ok(GET, reviewPath, curator, null, 200).path("draftRev").asLong();
        var draft = new FormalReviewService.SaveInput(previous, sourceVersion, id(),
            snapshot(item, item.id(), Phase.RELATION), sources, Map.of());
        long reviewVersion = ok(PUT, reviewPath + "/draft", curator, draft, 200).path("reviewRev").asLong();
        if (withDispute) {
            var dispute = new FormalReviewService.DisputeInput(sourceVersion, "e1", FormalReview.DisputeKind.GENERAL,
                List.of(new FormalReview.Opinion(FIRST, "请复核理由")), id());
            String disputePath = scope(item.path() + "/disputes");
            String disputeId = ok(POST, disputePath, curator, dispute, 201).path("disputeId").asText();
            reject(POST, scope(item.path() + "/final"), curator,
                new FormalReviewService.FinalInput(reviewVersion, sourceVersion, id()), 409, "INVALID_STATE");
            var resolution = new FormalReviewService.ResolutionInput(sourceVersion, "采纳", null, "已核对", id());
            assertEquals("RESOLVED", ok(POST, disputePath + "/" + disputeId + "/resolution",
                curator, resolution, 200).path("status").asText());
        }
        JsonNode result = ok(POST, scope(item.path() + "/final"), curator,
            new FormalReviewService.FinalInput(reviewVersion, sourceVersion, id()), 201);
        assertEquals(expectedStage, result.path("stage").asText());
        return result.path("finalId").asText();
    }

    private JsonNode importJson(Item item, byte[] bytes, int status, String code) {
        String actor = annotators.get(0);
        String path = scope(workspacePath(item.assignments().get(0)));
        JsonNode state = ok(GET, path, actor, null, 200);
        var fields = new LinkedMultiValueMap<String, Object>();
        fields.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return "frozen-final.json"; }
        });
        fields.add("expectedRev", state.path("draftRev").asText());
        fields.add("phaseContext", state.path("phaseContext").asText());
        fields.add("requestId", id());
        if (code != null) return reject(POST, path + "/imports", actor, fields, status, code);
        return ok(POST, path + "/imports", actor, fields, status);
    }

    private Snapshot snapshot(Item item, String scope, Phase phase) {
        int split = item.document().split();
        var elements = List.of(new Element("e1", phase == Phase.CUT ? null : 1, 0, split, phase == Phase.CUT ? null : "SF", null),
            new Element("e2", phase == Phase.CUT ? null : 2, split, item.document().text().length(), phase == Phase.CUT ? null : "SM",
                phase == Phase.CUT ? null : "SM-C"));
        List<Relation> relations = phase == Phase.RELATION ? List.of(new Relation("r1", "S",
            List.of(new Ref("proposition", "e1"), new Ref("proposition", "e2")))) : List.of();
        return new Snapshot(scope, item.document().revision(), GUIDE, elements, relations);
    }

    private String session(String email) {
        Reply reply = send(POST, "/api/formal/sessions", null, Map.of("email", email, "password", PASSWORD));
        assertStatus(200, reply);
        String cookie = reply.headers().getFirst(HttpHeaders.SET_COOKIE);
        assertNotNull(cookie);
        assertTrue(cookie.startsWith("formal_session="));
        return cookie.split(";", 2)[0];
    }

    private String scope(String path) { return teamPath() + path; }
    private static String workspacePath(String assignment) { return "/workspaces/annotation/" + assignment; }

    private JsonNode ok(HttpMethod method, String path, String cookie, Object payload, int status) {
        Reply reply = send(method, path, cookie, payload);
        assertStatus(status, reply);
        JsonNode body = assertDoesNotThrow(() -> json.readTree(reply.bytes()));
        assertTrue(body.path("ok").asBoolean(), path);
        return body.path("data");
    }

    private JsonNode reject(HttpMethod method, String path, String cookie, Object payload, int status, String code) {
        Reply reply = send(method, path, cookie, payload);
        assertStatus(status, reply);
        JsonNode body = assertDoesNotThrow(() -> json.readTree(reply.bytes()));
        assertEquals(code, body.path("code").asText(), path);
        return body;
    }

    private Reply send(HttpMethod method, String path, String cookie, Object payload) {
        var request = http.method(method).uri(path);
        if (cookie != null) request.header(HttpHeaders.COOKIE, cookie);
        if (payload != null) request.contentType(payload instanceof MultiValueMap<?, ?> ?
            MediaType.MULTIPART_FORM_DATA : MediaType.APPLICATION_JSON).body(payload);
        return request.exchange((req, response) ->
            new Reply(response.getStatusCode().value(), response.getHeaders(), response.getBody().readAllBytes()));
    }

    private static void assertStatus(int expected, Reply reply) {
        assertEquals(expected, reply.status(), () -> new String(reply.bytes(), StandardCharsets.UTF_8));
    }

    private static Map<String, byte[]> unpack(byte[] archive) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                assertNull(entries.put(entry.getName(), zip.readAllBytes()), entry.getName());
            }
        }
        return entries;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
