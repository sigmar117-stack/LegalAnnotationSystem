package cn.edu.nju.legal.formal;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.*;
import static cn.edu.nju.legal.formal.FormalReviewServiceTest.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

public final class FormalIntegrationHttpCheck {
    public static void main(String[] args) throws Exception {
        ReviewFixture f = new ReviewFixture();
        var tasks = new FormalTaskService(f.memory, f.base.platform, Clock.fixed(NOW, ZoneOffset.UTC));
        var actor = new AtomicReference<>("M");
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var mvc = MockMvcBuilders.standaloneSetup(new FormalTaskController(tasks, actor::get),
                        new FormalWorkspaceController(f.base.api, actor::get), new FormalReviewController(f.api, actor::get))
                .setControllerAdvice(new FormalTaskControllerCheck.TestCommonErrors())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
        String base = "/api/formal/teams/G";
        var handoff = response(json, mvc.perform(get(base + "/members/C/formal-handoff")).andReturn(), 200);
        eq(2, handoff.path("data").path("curatorResponsibilities").get(0).path("finalItemIds").size());
        actor.set("U1");
        response(json, mvc.perform(get(base + "/members/C/formal-handoff")).andReturn(), 403);
        actor.set("C");
        f.base.phase("A1", Phase.CUT, CUT);
        var progress = response(json, mvc.perform(get(base + "/task-items/I1/phase-review").param("phase","CUT")).andReturn(), 200);
        eq(0, progress.path("data").path("candidates").size());
        eq(1, progress.path("data").path("submittedCount").asInt());
        response(json, mvc.perform(get(base + "/task-items/I1/phase-review/history").param("phase","CUT")).andReturn(), 200);

        // Use a fresh fixture to run the final-query and handoff path without bypassing stage transitions.
        ReviewFixture finals = new ReviewFixture();
        FormalTaskService finalTasks = new FormalTaskService(finals.memory, finals.base.platform, Clock.fixed(NOW, ZoneOffset.UTC));
        var finalMvc = MockMvcBuilders.standaloneSetup(new FormalTaskController(finalTasks,actor::get),
                        new FormalReviewController(finals.api,actor::get))
                .setControllerAdvice(new FormalTaskControllerCheck.TestCommonErrors())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
        finals.submitItem("A","I1"); finals.submitItem("B","I2");
        var a = finals.api.candidates("G","C","I1");
        finals.save("C","I1",0,a.sourceSetRev(),finals.target("I1"),finals.sources(a),"save");
        var record = finals.api.finalizeItem("G","C","I1",new FormalReviewService.FinalInput(1,a.sourceSetRev(),"final")).receipt();
        actor.set("M");
        var list = response(json, finalMvc.perform(get(base+"/finals")).andReturn(),200);
        eq(record.objectId(),list.path("data").path("finals").get(0).path("finalId").asText());
        eq(false,list.path("data").path("finals").get(0).path("exportable").asBoolean());
        response(json,finalMvc.perform(get(base+"/finals/"+record.objectId())).andReturn(),200);
        response(json,finalMvc.perform(get(base+"/workspaces/review/I1")).andReturn(),403);
        actor.set("U2");
        response(json,finalMvc.perform(get(base+"/finals/"+record.objectId())).andReturn(),200);
        actor.set("U4");
        response(json,finalMvc.perform(get(base+"/finals/"+record.objectId())).andReturn(),403);
        actor.set("M");
        var change = new FormalTaskService.CuratorHandoffInput("C","OTHER","职责交接","transfer");
        var transferred = response(json,finalMvc.perform(patch(base+"/tasks/T/curators").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(change))).andReturn(),200);
        eq("OTHER",transferred.path("data").path("items").get(1).path("finalCuratorId").asText());
        eq("C",transferred.path("data").path("items").get(0).path("finalCuratorId").asText());
        actor.set("C");
        response(json,finalMvc.perform(get(base+"/task-items/I2/candidates")).andReturn(),403);
        actor.set("OTHER");
        response(json,finalMvc.perform(get(base+"/task-items/I2/candidates")).andReturn(),200);
        response(json,finalMvc.perform(get(base+"/task-items/I2/submission-history")).andReturn(),200);
        response(json,finalMvc.perform(get(base+"/workspaces/review/I1/history")).andReturn(),200);
        System.out.println("PASS: new handoff, final list/detail, phase/review/submission history HTTP routes and authorization");
    }

    private static JsonNode response(ObjectMapper json, MvcResult result, int status) throws Exception {
        eq(status,result.getResponse().getStatus());
        JsonNode node = json.readTree(result.getResponse().getContentAsByteArray());
        eq(status < 400,node.path("ok").asBoolean());
        return node;
    }
}
