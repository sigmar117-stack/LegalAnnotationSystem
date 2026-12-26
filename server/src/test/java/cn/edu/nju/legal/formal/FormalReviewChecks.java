package cn.edu.nju.legal.formal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static cn.edu.nju.legal.formal.FormalReview.*;
import static cn.edu.nju.legal.formal.FormalReviewService.*;
import static cn.edu.nju.legal.formal.FormalReviewServiceTest.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

public final class FormalReviewChecks {
    public static void main(String[] args) throws Exception {
        Configuration config = new Configuration();
        try (var input = Files.newInputStream(Path.of(args[0]))) {
            new XMLMapperBuilder(input, config, args[0], config.getSqlFragments()).parse();
        }
        String ns = FormalReviewMapper.class.getName() + ".";
        for (var method : FormalReviewMapper.class.getDeclaredMethods())
            if (!config.hasStatement(ns + method.getName())) throw new AssertionError(method.getName());
        var request = new FormalWorkspace.ReceiptKey("G", "C", "FINALIZE", "r1");
        if (!config.getMappedStatement(ns + "lockRequest").getBoundSql(request).getSql().contains("FOR UPDATE"))
            throw new AssertionError("Request lock missing");
        var finalRow = new FormalReviewMapper.FinalRow("F","I1",1,2,"{}");
        eq(5, config.getMappedStatement(ns + "insertFinal").getBoundSql(finalRow).getParameterMappings().size());

        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        ReviewFixture f = new ReviewFixture();
        var mvc = MockMvcBuilders.standaloneSetup(new FormalReviewController(f.api, () -> "C"))
                .setControllerAdvice(new FormalTaskControllerCheck.TestCommonErrors())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
        String base = "/api/formal/teams/G";
        String workspace = base + "/workspaces/review/I1";
        String item = base + "/task-items/I1";
        response(json, mvc.perform(get(item + "/candidates")).andReturn(), 409);
        f.submitItem("A", "I1"); f.submitItem("B", "I2");
        JsonNode candidates = response(json, mvc.perform(get(item + "/candidates")).andReturn(), 200);
        eq(2, candidates.path("data").path("candidates").size());
        long sourceRev = candidates.path("data").path("sourceSetRev").asLong();
        CandidateView view = f.api.candidates("G", "C", "I1");
        var inputs = f.sources(view);
        JsonNode draft = response(json, mvc.perform(get(workspace)).andReturn(), 200);
        eq(0L, draft.path("data").path("draftRev").asLong());
        var missing = new SaveInput(0, sourceRev, "bad-mapping", f.target("I1"), List.of(), Map.of());
        JsonNode invalid = response(json, mvc.perform(put(workspace + "/draft").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(missing))).andReturn(), 422);
        eq("SOURCE_REQUIRED", invalid.path("issues").get(0).path("reason").asText());
        var valid = new SaveInput(0, sourceRev, "valid-save", f.target("I1"), inputs, Map.of());
        JsonNode saved = response(json, mvc.perform(put(workspace + "/draft").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(valid))).andReturn(), 200);
        eq(1L, saved.path("data").path("reviewRev").asLong());
        var wrongSource = new FinalInput(1, sourceRev - 1, "stale-source");
        var sourceConflict = response(json, mvc.perform(post(item + "/final").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(wrongSource))).andReturn(), 409);
        eq("SOURCE_CHANGED", sourceConflict.path("code").asText());
        eq(sourceRev, sourceConflict.path("sourceSetRev").asLong());
        var staleDraft = new FinalInput(0, sourceRev, "stale-draft");
        var draftConflict = response(json, mvc.perform(post(item + "/final").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(staleDraft))).andReturn(), 409);
        eq("DRAFT_CHANGED", draftConflict.path("code").asText());
        eq(1L, draftConflict.path("currentRev").asLong());
        String disputeInput = json.writeValueAsString(new DisputeInput(sourceRev, "tr1", DisputeKind.CORE,
                List.of(new Opinion("U1", "需复核")), "create-dispute"));
        JsonNode dispute = response(json, mvc.perform(post(item + "/disputes").contentType(MediaType.APPLICATION_JSON)
                .content(disputeInput)).andReturn(), 201);
        String disputeId = dispute.path("data").path("disputeId").asText();
        String resolution = json.writeValueAsString(new ResolutionInput(sourceRev, "采用", "expert-1", "说明", "resolve"));
        response(json, mvc.perform(post(item + "/disputes/" + disputeId + "/resolution").contentType(MediaType.APPLICATION_JSON)
                .content(resolution)).andReturn(), 200);
        String finalInput = json.writeValueAsString(new FinalInput(1, sourceRev, "final"));
        JsonNode first = response(json, mvc.perform(post(item + "/final").contentType(MediaType.APPLICATION_JSON)
                .content(finalInput)).andReturn(), 201);
        JsonNode replay = response(json, mvc.perform(post(item + "/final").contentType(MediaType.APPLICATION_JSON)
                .content(finalInput)).andReturn(), 200);
        eq(first, replay);
        eq("REVIEWING", first.path("data").path("stage").asText());
        var finalized = response(json, mvc.perform(get(workspace)).andReturn(), 200);
        eq("VIEW", finalized.path("data").path("allowedActions").get(0).asText());
        var record = f.memory.finalRecord("I1").orElseThrow();
        eq(record, json.readValue(json.writeValueAsString(record), FinalRecord.class));
        var storedDraft = f.memory.latestDraft("I1").orElseThrow();
        eq(storedDraft, json.readValue(json.writeValueAsString(storedDraft), ReviewDraft.class));
        System.out.println("PASS: review MyBatis statements, JSON records, six Spring MVC endpoints, version error details and final replay");
    }

    private static JsonNode response(ObjectMapper json, MvcResult result, int status) throws Exception {
        eq(status, result.getResponse().getStatus());
        JsonNode node = json.readTree(result.getResponse().getContentAsByteArray());
        eq(status < 400, node.path("ok").asBoolean());
        return node;
    }
}
