package cn.edu.nju.legal.formal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Standalone MVC verification with the same synthetic platform/store as the service tests. */
public final class FormalTaskControllerCheck {
    private static final String G1 = "/api/formal/teams/G1";
    private static final String G2 = "/api/formal/teams/G2";

    public static void main(String[] args) throws Exception {
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        AtomicReference<String> actor = new AtomicReference<>("M1");
        FormalTaskController controller = new FormalTaskController(FormalTaskServiceTest.fixture(), actor::get);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new TestCommonErrors())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();

        String input = """
                {"name":"示例任务","guideVersion":"v1.2","deadline":"2026-10-20T10:00:00+08:00",
                 "defaultCuratorId":"CUR1","curatorIds":["CUR1"],"items":[
                 {"revisionId":"D1V1","annotatorIds":["U1","U2"]},
                 {"revisionId":"D2V1","annotatorIds":["U1","U3"]}],"requestId":"create-1"}
                """;
        JsonNode created = response(json, mvc.perform(post(G1 + "/tasks").contentType(MediaType.APPLICATION_JSON).content(input)).andReturn(), 201);
        String task = created.path("data").path("taskId").asText();
        if (task.isEmpty() || created.path("data").path("items").size() != 2) throw new AssertionError("task response");
        JsonNode replayed = response(json, mvc.perform(post(G1 + "/tasks").contentType(MediaType.APPLICATION_JSON).content(input)).andReturn(), 200);
        equal(created, replayed);
        response(json, mvc.perform(post(G1 + "/tasks/" + task + "/start").contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"start-1\"}")).andReturn(), 200);

        actor.set("U1");
        JsonNode own = response(json, mvc.perform(get(G1 + "/assignments").param("page", "1").param("size", "1")).andReturn(), 200);
        equal(2, own.path("data").path("total").asInt());
        equal(1, own.path("data").path("assignments").size());
        JsonNode visible = response(json, mvc.perform(get(G1 + "/tasks")).andReturn(), 200);
        for (JsonNode item : visible.path("data").path("tasks").get(0).path("items")) {
            equal(1, item.path("assignments").size());
            equal("U1", item.path("assignments").get(0).path("userId").asText());
        }
        response(json, mvc.perform(get(G1 + "/assignments").param("page", "0")).andReturn(), 422);
        actor.set("M2");
        response(json, mvc.perform(post(G2 + "/tasks/" + task + "/start").contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"cross\"}")).andReturn(), 403);
        actor.set("M1");
        JsonNode item = created.path("data").path("items").get(1);
        String itemId = item.path("taskItemId").asText();
        String oldAssignment = item.path("assignments").get(1).path("assignmentId").asText();
        String change = "{\"add\":[{\"userId\":\"U4\",\"deadline\":null}],\"removeAssignmentIds\":[\"" + oldAssignment + "\"],\"deadlineUpdates\":[],\"requestId\":\"replace\"}";
        JsonNode adjusted = response(json, mvc.perform(patch(G1 + "/task-items/" + itemId + "/assignments").contentType(MediaType.APPLICATION_JSON).content(change)).andReturn(), 200);
        equal(3, adjusted.path("data").path("assignments").size());
        equal(1L, adjusted.path("data").path("sourceSetRev").asLong());
        JsonNode old = adjusted.path("data").path("assignments").get(1);
        equal(false, old.path("active").asBoolean());
        System.out.println("PASS: standalone Spring MVC create, replay, start, filtered queries, pagination, authorization and adjustment");
    }

    private static JsonNode response(ObjectMapper json, MvcResult result, int status) throws Exception {
        equal(status, result.getResponse().getStatus());
        JsonNode body = json.readTree(result.getResponse().getContentAsByteArray());
        equal(status < 400, body.path("ok").asBoolean());
        return body;
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    /** Test substitute for the platform's common exception handler. */
    @RestControllerAdvice
    public static final class TestCommonErrors {
        @ExceptionHandler(FormalProblem.class)
        public ResponseEntity<Map<String, Object>> handle(FormalProblem failure) {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("ok", false);
            body.put("code", failure.code());
            body.put("message", failure.getMessage());
            if (failure.currentRev() != null) body.put("currentRev", failure.currentRev());
            if (failure.sourceSetRev() != null) body.put("sourceSetRev", failure.sourceSetRev());
            if (!failure.issues().isEmpty()) body.put("issues", failure.issues());
            return ResponseEntity.status(failure.status()).body(body);
        }
    }
}
