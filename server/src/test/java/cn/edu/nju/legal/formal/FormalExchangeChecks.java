package cn.edu.nju.legal.formal;

import cn.edu.nju.legal.exchange.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import static cn.edu.nju.legal.exchange.ExchangeData.*;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.*;
import static cn.edu.nju.legal.formal.FormalReviewServiceTest.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Stage 4: real Jackson, ZIP, XLSX, HTTP and mapper checks with synthetic task/rule dependencies. */
public final class FormalExchangeChecks {
    static final List<Element> UNICODE_CUT = List.of(new Element("e1",1,0,2,null,null),new Element("e2",2,2,3,null,null),new Element("e3",null,3,4,null,null));
    static final List<Element> UNICODE_ELEMENTS = List.of(new Element("e1",1,0,2,"SF",null),new Element("e2",2,2,3,"SM","SM-C"),new Element("e3",null,3,4,"Non-O",null));
    static final List<Relation> WITH_GROUP = List.of(NESTED.get(0),NESTED.get(1),
            new Relation("r3","J",List.of(new Ref("proposition","e1"),new Ref("proposition","e2"))));
    static final JacksonExchangeJson codec = new JacksonExchangeJson();

    public static void main(String[] args) throws Exception {
        mapper(args[0]);
        ExchangeFile sample=codec.decode(Files.readAllBytes(Path.of(args[1])));
        eq("1.0",sample.schemaVersion());eq("𠀀",sample.propositions().get(0).text());
        ReviewFixture f = new ReviewFixture();
        f.submitItem("A","I1"); f.submitItem("B","I2");
        var a = finalizeItem(f,"I1");
        ExportMemory memory = new ExportMemory(f.memory);
        FailureCodec json = new FailureCodec();
        ExchangeService service = service(f,memory,json);
        fails("INVALID_STATE",() -> service.create("G","M",new CreateInput(List.of(a.id()),List.of(Format.JSON),"premature")));
        var b = finalizeItem(f,"I2");
        eq(FormalTask.Stage.OUTPUT,f.base.db.task.stage());
        List<Format> formats = List.of(Format.JSON,Format.CSV,Format.XLSX,Format.SVG,Format.PNG,Format.JPG);
        CreateInput request = new CreateInput(List.of(a.id(),b.id()),formats,"multi");
        fails("FORBIDDEN",() -> service.create("G","U1",request));
        fails("FORBIDDEN",() -> service.create("G2","M2",request));
        var result = service.create("G","M",request);
        eq(Status.COMPLETED,result.export().status());
        eq(2,result.export().manifest().items().size());
        ObjectMapper persistenceJson=new ObjectMapper().registerModule(new JavaTimeModule());
        var stored=memory.records.get(result.export().exportId());
        eq(stored,persistenceJson.readValue(persistenceJson.writeValueAsBytes(stored),ExportRecord.class));
        eq(result.export(),service.create("G","M",request).export());
        fails("REQUEST_CONFLICT",() -> service.create("G","M",new CreateInput(List.of(a.id()),formats,"multi")));
        String id = result.export().exportId();
        Download download = service.download("G","M",id).file();
        eq(hash(download.bytes()),download.sha256());
        Map<String,byte[]> zip = unzip(download.bytes());
        eq(true,zip.containsKey("manifest.json"));
        eq(13,zip.size()); // 2 * (JSON + 3 CSV + XLSX + graph-input) + manifest
        for (ManifestItem item : result.export().manifest().items()) {
            eq(3,item.webFiles().size());
            for (FileEntry entry : item.files()) {
                eq(entry.sha256(),hash(zip.get(entry.name())));
                eq(entry.bytes(),(long)zip.get(entry.name()).length);
                if (entry.name().endsWith(".csv"))
                    eq(true,Arrays.equals(new byte[]{(byte)0xef,(byte)0xbb,(byte)0xbf},Arrays.copyOf(zip.get(entry.name()),3)));
                if (entry.name().endsWith(".xlsx")) verifyWorkbook(zip.get(entry.name()));
            }
            var graphFile = item.files().stream().filter(e -> e.name().endsWith("-graph-input.json")).findFirst().orElseThrow();
            eq(item.graphInputSha256(),hash(zip.get(graphFile.name())));
            for (var web : item.webFiles()) eq(item.graphInputSha256(),web.graphInputSha256());
            var source = item.files().stream().filter(e -> e.name().equals("final-"+item.finalId()+".json")).findFirst().orElseThrow();
            eq(item.snapshotSha256(),hash(zip.get(source.name())));
            ExchangeFile file = codec.decode(zip.get(source.name()));
            eq(item.finalId(),file.finalId()); eq("v1.2",file.guidelineVersion());
            eq(6,file.sources().size()); eq("C",file.finalizedBy()); eq(2,file.relations().size());
            FormalReview.FinalRecord finalRecord=item.finalId().equals(a.id()) ? a : b;
            eq(finalRecord.snapshot(),item.graphInput().snapshot());
            eq(finalRecord.graph(),item.graphInput().graph());
        }
        fails("FORBIDDEN",() -> service.download("G2","M2",id));
        f.base.platform.disabledActor="M";
        fails("FORBIDDEN",() -> service.download("G","M",id));
        f.base.platform.disabledActor=null;
        eq(1,service.list("G","M",Status.COMPLETED,1,50).total());
        eq(0,service.list("G","M",Status.COMPLETED,2,1).exports().size());
        eq(0,service.list("G2","M2",null,1,50).total());
        json.fail = true;
        CreateInput failure = new CreateInput(List.of(a.id()),List.of(Format.JSON),"failure");
        var failed = service.create("G","M",failure).export();
        eq(Status.FAILED,failed.status()); eq(null,service.download("G","M",failed.exportId()).file());
        json.fail = false;
        var recovered = service.create("G","M",failure).export();
        eq(failed.exportId(),recovered.exportId()); eq(Status.COMPLETED,recovered.status());
        json.fail = true;
        CreateInput cancelRequest = new CreateInput(List.of(a.id()),List.of(Format.JSON),"cancel");
        var cancel = service.create("G","M",cancelRequest).export();
        eq(Status.CANCELLED,service.cancel("G","M",cancel.exportId()).status());
        json.fail = false;
        eq(Status.CANCELLED,service.create("G","M",cancelRequest).export().status());
        fails("INVALID_STATE",() -> service.cancel("G","M",id));
        CreateInput rollbackRequest = new CreateInput(List.of(a.id()),List.of(Format.JSON),"rollback");
        f.base.platform.failAction="EXPORT_COMPLETED";
        try {
            service.create("G","M",rollbackRequest);
            throw new AssertionError("Expected export completion rollback");
        } catch(IllegalStateException expected) { eq("audit failure",expected.getMessage()); }
        ExportView pending=service.list("G","M",Status.PENDING,1,50).exports().get(0);
        eq(null,service.download("G","M",pending.exportId()).file());
        f.base.platform.failAction=null;
        eq(pending.exportId(),service.create("G","M",rollbackRequest).export().exportId());
        eq(Status.COMPLETED,service.create("G","M",rollbackRequest).export().status());
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            CreateInput concurrent=new CreateInput(List.of(a.id()),List.of(Format.JSON),"concurrent");
            var one=pool.submit(() -> service.create("G","M",concurrent));
            var two=pool.submit(() -> service.create("G","M",concurrent));
            eq(one.get().export(),two.get().export());
        } finally { pool.shutdownNow(); }
        checkHttp(service,request,id,download);

        // Use actual frozen Unicode data to test a full export -> staged import round trip.
        ReviewFixture unicode = unicodeFixture();
        submitUnicode(unicode);
        var candidates = unicode.api.candidates("G","C","I1");
        var target = new Snapshot("I1","DI1","v1.2",UNICODE_ELEMENTS,WITH_GROUP);
        String originalId = candidates.candidates().get(0).submission().id();
        List<FormalReview.SourceInput> sources = List.of(adopt("e1",originalId,"e1"),adopt("e2",originalId,"e2"),adopt("e3",originalId,"e3"),
                adopt("r1",originalId,"r1"),adopt("r2",originalId,"r2"),adopt("r3",originalId,"r3"));
        unicode.save("C","I1",0,candidates.sourceSetRev(),target,sources,"unicode-review");
        String unicodeId=unicode.api.finalizeItem("G","C","I1",new FormalReviewService.FinalInput(1,candidates.sourceSetRev(),"unicode-final")).receipt().objectId();
        var unicodeService=service(unicode,new ExportMemory(unicode.memory),codec);
        var unicodeExport=unicodeService.create("G","M",new CreateInput(List.of(unicodeId),List.of(Format.JSON),"unicode-export")).export();
        byte[] fileBytes=unzip(unicodeService.download("G","M",unicodeExport.exportId()).file().bytes()).get("final-"+unicodeId+".json");
        ExchangeFile file=codec.decode(fileBytes);
        eq(3,file.text().codePointCount(0,file.text().length()));
        eq(4,file.text().length()); eq(1,file.propositions().get(0).end()); eq("𠀀",file.propositions().get(0).text());
        eq("SM-C",file.propositions().get(1).level1()); eq(1,file.groups().size());
        eq(null,file.propositions().get(2).seq());eq("Non-O",file.propositions().get(2).level1());

        ReviewFixture destination=unicodeFixture();
        var dest=service(destination,new ExportMemory(destination.memory),codec);
        var initial=destination.base.api.workspace("G","U1","A1");
        byte[] damaged=modifyJson(fileBytes,node -> node.put("schema_version","2.0"));
        fails("INVALID_ARGUMENT",() -> dest.importDraft("G","U1","A1",0,initial.phaseContext(),"bad-version",damaged));
        byte[] foreign=modifyJson(fileBytes,node -> node.put("document_id","another-document"));
        fails("INVALID_ARGUMENT",() -> dest.importDraft("G","U1","A1",0,initial.phaseContext(),"wrong-document",foreign));
        fails("INVALID_ARGUMENT",() -> dest.importDraft("G","U1","A1",0,initial.phaseContext(),"bad-utf8",new byte[]{(byte)0xff,(byte)0xfe}));
        byte[] invalidRef=modifyJson(fileBytes,node -> ((com.fasterxml.jackson.databind.node.ObjectNode)node.path("relations").get(0).path("args").get(0)).put("id","missing"));
        fails("INVALID_ARGUMENT",() -> dest.importDraft("G","U1","A1",0,initial.phaseContext(),"bad-ref",invalidRef));
        byte[] invalidRange=modifyJson(fileBytes,node -> ((com.fasterxml.jackson.databind.node.ObjectNode)node.path("propositions").get(0)).put("end",4));
        fails("INVALID_ARGUMENT",() -> dest.importDraft("G","U1","A1",0,initial.phaseContext(),"bad-range",invalidRange));
        byte[] invalidGroup=modifyJson(fileBytes,node -> ((com.fasterxml.jackson.databind.node.ArrayNode)node.path("groups")).removeAll());
        fails("INVALID_ARGUMENT",() -> dest.importDraft("G","U1","A1",0,initial.phaseContext(),"bad-group",invalidGroup));
        eq(Optional.empty(),destination.base.db.draft("A1"));
        fails("FORBIDDEN",() -> dest.importDraft("G","U2","A1",0,initial.phaseContext(),"unauthorized",fileBytes));
        ImportResult cut=stageImport(destination,dest,"A1",fileBytes,"cut-a1");
        eq(Phase.CUT,cut.importReport().phase());eq(0,cut.importReport().importedRelationCount());
        var draft=destination.base.db.draft("A1").orElseThrow();
        eq(2,draft.snapshot().elements().get(0).end()); eq(null,draft.snapshot().elements().get(0).code());
        eq(false,draft.snapshot().elements().get(0).id().equals("e1"));
        eq(cut,dest.importDraft("G","U1","A1",0,initial.phaseContext(),"cut-a1",fileBytes));
        byte[] sameDataDifferentBytes=(new String(fileBytes,StandardCharsets.UTF_8)+" ").getBytes(StandardCharsets.UTF_8);
        fails("REQUEST_CONFLICT",() -> dest.importDraft("G","U1","A1",0,initial.phaseContext(),"cut-a1",sameDataDifferentBytes));
        ImportResult cut2=stageImport(destination,dest,"A2",fileBytes,"cut-a2");
        destination.base.api.submitPhase("G","U1","A1",new FormalWorkspaceService.PhaseInput(Phase.CUT,cut.draftRev(),"submit-cut-1"));
        destination.base.api.submitPhase("G","U2","A2",new FormalWorkspaceService.PhaseInput(Phase.CUT,cut2.draftRev(),"submit-cut-2"));
        destination.base.decide("I1",Phase.CUT,Decision.PASS,UNICODE_CUT,"approve-cut");
        fails("DRAFT_CHANGED",() -> dest.importDraft("G","U1","A1",cut.draftRev(),initial.phaseContext(),"old-phase",fileBytes));
        ImportResult e1=stageImport(destination,dest,"A1",fileBytes,"element-1");
        ImportResult e2=stageImport(destination,dest,"A2",fileBytes,"element-2");
        eq(Phase.ELEMENT,e1.importReport().phase());
        destination.base.api.submitPhase("G","U1","A1",new FormalWorkspaceService.PhaseInput(Phase.ELEMENT,e1.draftRev(),"submit-element-1"));
        destination.base.api.submitPhase("G","U2","A2",new FormalWorkspaceService.PhaseInput(Phase.ELEMENT,e2.draftRev(),"submit-element-2"));
        destination.base.rules.percent=java.math.BigDecimal.valueOf(81);
        destination.base.decide("I1",Phase.ELEMENT,Decision.PASS,UNICODE_ELEMENTS,"approve-elements");
        ImportResult relation=stageImport(destination,dest,"A1",fileBytes,"relation-1");
        eq(3,relation.importReport().importedRelationCount());
        Snapshot imported=destination.base.db.draft("A1").orElseThrow().snapshot();
        eq(UNICODE_ELEMENTS,imported.elements());
        eq(false,imported.relations().get(0).relationId().equals("r1"));
        eq(imported.relations().get(0).relationId(),imported.relations().get(1).args().get(0).id());
        eq("e2",imported.relations().get(1).args().get(1).id());
        eq(Optional.empty(),destination.base.db.submission("A1"));
        eq(Optional.empty(),destination.memory.finalRecord("I1"));
        checkImportHttp(destination,dest,fileBytes);
        destination.base.api.submit("G","U1","A1",new FormalWorkspaceService.SubmitInput(relation.draftRev(),"normal-submit"));
        fails("INVALID_STATE",() -> stageImport(destination,dest,"A1",fileBytes,"after-submit"));
        System.out.println("PASS: multi-final JSON/CSV/XLSX/manifest, archived checksums, permission, retry/cancel, concurrent replay, Unicode and phase-safe reimport, HTTP and MyBatis");
    }

    static ReviewFixture unicodeFixture() {
        ReviewFixture f=new ReviewFixture();
        FormalTask t=f.base.db.task;
        f.base.db.task=new FormalTask(t.id(),t.teamId(),t.name(),t.guideVersion(),t.deadline(),t.stage(),t.createdBy(),t.createdAt(),t.curatorIds(),List.of(t.items().get(0)));
        f.base.rules.documents.put("DI1",new Document("DI1","𠀀甲。",new Range(0,4)));
        return f;
    }
    static void submitUnicode(ReviewFixture f) {
        f.base.phase("A1",Phase.CUT,UNICODE_CUT);f.base.phase("A2",Phase.CUT,UNICODE_CUT);
        f.base.decide("I1",Phase.CUT,Decision.PASS,UNICODE_CUT,"uc");
        f.base.rules.percent=java.math.BigDecimal.valueOf(81);
        f.base.phase("A1",Phase.ELEMENT,UNICODE_ELEMENTS);f.base.phase("A2",Phase.ELEMENT,UNICODE_ELEMENTS);
        f.base.decide("I1",Phase.ELEMENT,Decision.PASS,UNICODE_ELEMENTS,"ue");
        for (String assignment : List.of("A1","A2")) {
            long rev=f.base.save(assignment,UNICODE_ELEMENTS,WITH_GROUP);
            f.base.api.submit("G",f.base.user(assignment),assignment,new FormalWorkspaceService.SubmitInput(rev,"us-"+assignment));
        }
    }
    static FormalReview.FinalRecord finalizeItem(ReviewFixture f,String item) {
        var view=f.api.candidates("G","C",item);
        f.save("C",item,0,view.sourceSetRev(),f.target(item),f.sources(view),"review-"+item);
        f.api.finalizeItem("G","C",item,new FormalReviewService.FinalInput(1,view.sourceSetRev(),"final-"+item));
        return f.memory.finalRecord(item).orElseThrow();
    }
    static ExchangeService service(ReviewFixture f,ExportMemory memory,ExchangeJson json) {
        return new ExchangeService(memory,f.memory,f.base.api,f.base.platform,f.base.rules,memory,json,Clock.fixed(NOW,ZoneOffset.UTC));
    }
    static ImportResult stageImport(ReviewFixture f,ExchangeService service,String assignment,byte[] bytes,String request) {
        var v=f.base.api.workspace("G",f.base.user(assignment),assignment);
        return service.importDraft("G",f.base.user(assignment),assignment,v.draftRev(),v.phaseContext(),request,bytes);
    }
    static byte[] modifyJson(byte[] bytes,java.util.function.Consumer<com.fasterxml.jackson.databind.node.ObjectNode> change) throws Exception {
        ObjectMapper json=new ObjectMapper();
        var root=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(bytes);
        change.accept(root);return json.writeValueAsBytes(root);
    }
    static void mapper(String path) throws Exception {
        Configuration configuration=new Configuration();
        try(var stream=Files.newInputStream(Path.of(path))) {
            new XMLMapperBuilder(stream,configuration,path,configuration.getSqlFragments()).parse();
        }
        String prefix=ExchangeMapper.class.getName()+".";
        for(var method:ExchangeMapper.class.getDeclaredMethods())
            if(!configuration.hasStatement(prefix+method.getName()))throw new AssertionError(method.getName());
        eq(true,configuration.getMappedStatement(prefix+"lockRequest").getBoundSql(new ExchangeMapper.RequestKey("G","M","r")).getSql().contains("FOR UPDATE"));
    }
    static void verifyWorkbook(byte[] bytes) throws Exception {
        Map<String,byte[]> entries=unzip(bytes);
        var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        var workbook=factory.newDocumentBuilder().parse(new ByteArrayInputStream(entries.get("xl/workbook.xml")));
        eq(3,workbook.getElementsByTagNameNS("*","sheet").getLength());
        for(int i=1;i<=3;i++) {
            var sheet=factory.newDocumentBuilder().parse(new ByteArrayInputStream(entries.get("xl/worksheets/sheet"+i+".xml")));
            eq(true,sheet.getElementsByTagNameNS("*","row").getLength()>1);
        }
    }
    static Map<String,byte[]> unzip(byte[] bytes) throws IOException {
        Map<String,byte[]> entries=new LinkedHashMap<>();
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes),StandardCharsets.UTF_8)) {
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry())eq(null,entries.put(entry.getName(),zip.readAllBytes()));
        }
        return entries;
    }
    static String hash(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    static void checkHttp(ExchangeService service,CreateInput request,String id,Download download) throws Exception {
        ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var actor=new java.util.concurrent.atomic.AtomicReference<>("M");
        var mvc=MockMvcBuilders.standaloneSetup(new ExchangeController(service,actor::get))
                .setControllerAdvice(new FormalTaskControllerCheck.TestCommonErrors())
                .setMessageConverters(new org.springframework.http.converter.ByteArrayHttpMessageConverter(),
                        new MappingJackson2HttpMessageConverter(json)).build();
        String base="/api/formal/teams/G/exports";
        var post=mvc.perform(post(base).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request))).andReturn().getResponse();
        eq(200,post.getStatus());eq(id,json.readTree(post.getContentAsByteArray()).path("data").path("exportId").asText());
        eq(200,mvc.perform(get(base).param("status","COMPLETED")).andReturn().getResponse().getStatus());
        var file=mvc.perform(get(base+"/"+id+"/file")).andReturn().getResponse();
        eq(200,file.getStatus());eq("application/zip",file.getContentType());eq(download.sha256(),file.getHeader("X-Archive-SHA256"));
        eq(true,Arrays.equals(download.bytes(),file.getContentAsByteArray()));
        eq(409,mvc.perform(post(base+"/"+id+"/cancel")).andReturn().getResponse().getStatus());
        actor.set("U1");
        eq(403,mvc.perform(get(base+"/"+id+"/file")).andReturn().getResponse().getStatus());
    }
    static void checkImportHttp(ReviewFixture f,ExchangeService service,byte[] bytes) throws Exception {
        ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule());
        var mvc=MockMvcBuilders.standaloneSetup(new ExchangeController(service,()->"U2"))
                .setControllerAdvice(new FormalTaskControllerCheck.TestCommonErrors())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
        var view=f.base.api.workspace("G","U2","A2");
        MvcResult result=mvc.perform(multipart("/api/formal/teams/G/workspaces/annotation/A2/imports")
                .file(new MockMultipartFile("file","exchange.json","application/json",bytes))
                .param("expectedRev",Long.toString(view.draftRev())).param("phaseContext",view.phaseContext())
                .param("requestId","multipart")).andReturn();
        eq(200,result.getResponse().getStatus());eq(3,json.readTree(result.getResponse().getContentAsByteArray()).path("data").path("importReport").path("importedRelationCount").asInt());
    }
    static final class FailureCodec implements ExchangeJson {
        boolean fail;
        public byte[] encode(Object value) { if(fail && value instanceof ExchangeFile)throw new IllegalStateException("test failure");return codec.encode(value); }
        public ExchangeFile decode(byte[] bytes) { return codec.decode(bytes); }
    }
    static final class ExportMemory implements ExchangeStore,FormalTaskStore {
        final ReviewMemory db;
        Map<String,Request> requests=new HashMap<>();
        Map<String,ExportRecord> records=new HashMap<>();
        Map<String,byte[]> archives=new HashMap<>();
        ExportMemory(ReviewMemory db){this.db=db;}
        public <T>T transaction(Supplier<T> action){
            return db.transaction(()->{var r=new HashMap<>(requests);var e=new HashMap<>(records);var a=new HashMap<>(archives);
                try{return action.get();}catch(RuntimeException ex){requests=r;records=e;archives=a;throw ex;}});
        }
        public Optional<ExportRecord> lockRequest(Request r){
            String key=r.teamId()+"/"+r.actorId()+"/"+r.requestId();
            Request previous=requests.putIfAbsent(key,r);
            if(previous!=null && !previous.fingerprint().equals(r.fingerprint()))throw new FormalProblem(409,"REQUEST_CONFLICT","conflict");
            return previous==null?Optional.empty():Optional.ofNullable(records.get(previous.exportId()));
        }
        public void initialize(ExportRecord r){eq(null,records.put(r.id(),r));}
        public Optional<ExportRecord> lockExport(String t,String id){return Optional.ofNullable(records.get(id)).filter(r->r.teamId().equals(t));}
        public List<ExportRecord> list(String t,Status status,long offset,int size){
            return records.values().stream().filter(r->r.teamId().equals(t)&&(status==null||r.status()==status))
                    .sorted(Comparator.comparing(ExportRecord::createdAt).reversed().thenComparing(ExportRecord::id))
                    .skip(offset).limit(size).toList();
        }
        public int count(String t,Status status){return (int)records.values().stream().filter(r->r.teamId().equals(t)&&(status==null||r.status()==status)).count();}
        public void update(ExportRecord before,ExportRecord after,byte[] bytes){eq(before,records.put(after.id(),after));if(bytes==null)archives.remove(after.id());else archives.put(after.id(),bytes.clone());}
        public Optional<byte[]> archive(String t,String id){return lockExport(t,id).map(r->archives.get(id));}
        public List<FormalTask> findByTeam(String t){return db.findByTeam(t);}
        public List<String> findHandoffTaskIds(HandoffScope scope){return db.findHandoffTaskIds(scope);}
        public Optional<String> findTaskIdByItem(String t,String i){return db.findTaskIdByItem(t,i);}
        public Optional<String> findTaskIdByAssignment(String t,String a){return db.findTaskIdByAssignment(t,a);}
        public Optional<FormalTask> lockTask(String t,String id){return db.lockTask(t,id);}
        public void insert(FormalTask t){db.insert(t);}
        public void update(FormalTask before,FormalTask after){db.update(before,after);}
        public void recordCuratorHandoff(CuratorHandoff handoff){db.recordCuratorHandoff(handoff);}
        public Optional<FormalTaskStore.Receipt> lockRequest(RequestKey key,String f){return db.lockRequest(key,f);}
        public void completeRequest(RequestKey key,String f,FormalTask response){db.completeRequest(key,f,response);}
    }
}
