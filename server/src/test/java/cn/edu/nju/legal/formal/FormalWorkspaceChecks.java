package cn.edu.nju.legal.formal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.*;
import java.util.Map;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceService.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

public final class FormalWorkspaceChecks {
    public static void main(String[] args) throws Exception {
        Configuration config = new Configuration();
        try (var input = Files.newInputStream(Path.of(args[0]))) {
            new XMLMapperBuilder(input, config, args[0], config.getSqlFragments()).parse();
        }
        String namespace = FormalWorkspaceMapper.class.getName() + ".";
        for (var method : FormalWorkspaceMapper.class.getDeclaredMethods())
            if (!config.hasStatement(namespace + method.getName())) throw new AssertionError(method.getName());
        if (!config.getMappedStatement(namespace + "lockRequest").getBoundSql(new ReceiptKey("G","U","SAVE","R"))
                .getSql().contains("FOR UPDATE")) throw new AssertionError("Request lock missing");
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        Fixture f = new Fixture();
        var mvc = MockMvcBuilders.standaloneSetup(new FormalWorkspaceController(f.api, () -> "U1"))
                .setControllerAdvice(new FormalTaskControllerCheck.TestCommonErrors())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
        String base = "/api/formal/teams/G";
        String workspace = base + "/workspaces/annotation/A1";
        var get = mvc.perform(get(workspace)).andReturn().getResponse();
        eq(200,get.getStatus());
        var data = json.readTree(get.getContentAsByteArray()).path("data");
        String token = data.path("phaseContext").asText();
        eq("CUT",data.path("phase").asText());
        var save = mvc.perform(put(workspace + "/draft").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(new SaveInput(0,token,"http-save",f.snapshot("A1",CUT,java.util.List.of()),Map.of()))))
                .andReturn().getResponse();
        eq(200,save.getStatus());
        eq(1L,json.readTree(save.getContentAsByteArray()).path("data").path("draftRev").asLong());
        String phase = json.writeValueAsString(new PhaseInput(Phase.CUT,1,"http-phase"));
        var first = mvc.perform(post(base + "/assignments/A1/phase-submissions").contentType(MediaType.APPLICATION_JSON).content(phase)).andReturn().getResponse();
        var replay = mvc.perform(post(base + "/assignments/A1/phase-submissions").contentType(MediaType.APPLICATION_JSON).content(phase)).andReturn().getResponse();
        eq(201,first.getStatus());eq(200,replay.getStatus());
        eq(json.readTree(first.getContentAsByteArray()),json.readTree(replay.getContentAsByteArray()));
        eq(403,mvc.perform(get(base + "/workspaces/annotation/A2")).andReturn().getResponse().getStatus());
        Draft draft = f.db.draft("A1").orElseThrow();
        eq(draft,json.readValue(json.writeValueAsString(draft),Draft.class));
        Round round = f.db.latestRound("I1",Phase.CUT).orElseThrow();
        eq(round,json.readValue(json.writeValueAsString(round),Round.class));
        System.out.println("PASS: workspace MyBatis statements, JSON round-trip, Spring MVC save, phase submit, replay and authorization");
    }
}
