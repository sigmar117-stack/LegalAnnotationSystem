package cn.edu.nju.legal.formal;

import cn.edu.nju.legal.exchange.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.zip.ZipInputStream;
import static cn.edu.nju.legal.formal.FormalTask.*;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.eq;
import static cn.edu.nju.legal.formal.FormalWorkspaceServiceTest.fails;
import static cn.edu.nju.legal.exchange.ExchangeData.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Actual MySQL / MyBatis-Spring checks, using only synthetic platform and rule data. */
public final class FormalMysqlIntegrationCheck {
    private static final Instant NOW = Instant.parse("2026-10-20T02:00:00Z");
    private static final Instant DEADLINE = NOW.plusSeconds(60);
    private static final String TEAM = "G";
    private static final String GUIDE = "v1.2";
    private static final List<Element> CUT = List.of(new Element("e1",1,0,2,null,null),
            new Element("e2",2,2,3,null,null),new Element("e3",null,3,4,null,null));
    private static final List<Element> ELEMENTS = List.of(new Element("e1",1,0,2,"SF",null),
            new Element("e2",2,2,3,"SM","SM-C"),new Element("e3",null,3,4,"Non-O",null));
    private static final List<Relation> RELATIONS = List.of(
            new Relation("r1","S",List.of(new Ref("proposition","e1"),new Ref("proposition","e2"))),
            new Relation("r2","A",List.of(new Ref("proposition","e2"),new Ref("relation","r1"))),
            new Relation("r3","J",List.of(new Ref("proposition","e1"),new Ref("proposition","e2"))));

    private final JdbcTemplate jdbc;
    private final MyBatisFormalTaskStore tasks;
    private final MyBatisFormalWorkspaceStore workspaceStore;
    private final MyBatisFormalReviewStore reviewStore;
    private final FixturePlatform platform;
    private final FormalWorkspaceServiceTest.Rules rules = new FormalWorkspaceServiceTest.Rules();
    private final FormalTaskService taskService;
    private final FormalWorkspaceService workspace;
    private final FormalReviewService review;
    private final ExchangeService exchange;
    private final AtomicReference<String> actor = new AtomicReference<>("M");
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private int requests;

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Expected loopback port, temporary MySQL datadir and repository root");
        int port = Integer.parseInt(args[0]);
        Path expectedData = Path.of(args[1]).toRealPath();
        String base = "jdbc:mysql://127.0.0.1:" + port + "/";
        var server = dataSource(base + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        var connect = new JdbcTemplate(server);
        Path actualData = Path.of(Objects.requireNonNull(connect.queryForObject("SELECT @@datadir",String.class))).toRealPath();
        if (!expectedData.equals(actualData)) throw new IllegalStateException("MySQL data directory is not the isolated test directory");
        String version = connect.queryForObject("SELECT VERSION()",String.class);
        connect.execute("CREATE DATABASE formal_integration CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
        var data = dataSource(base + "formal_integration?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        long started = System.nanoTime();
        new FormalMysqlIntegrationCheck(data,Path.of(args[2])).run();
        System.out.printf(Locale.ROOT,"INFO: synthetic workflow including mapper initialization: %.2f s%n",(System.nanoTime()-started)/1e9);
        System.out.println("PASS: MySQL " + version + " isolated schema, Spring REQUIRED/READ_COMMITTED, real mapper round trips and full workflow");
    }

    private static DriverManagerDataSource dataSource(String url) {
        var source = new DriverManagerDataSource();
        source.setDriverClassName("com.mysql.cj.jdbc.Driver");
        source.setUrl(url);
        source.setUsername("root");
        source.setPassword("");
        return source;
    }

    private FormalMysqlIntegrationCheck(DriverManagerDataSource data, Path repo) throws Exception {
        jdbc = new JdbcTemplate(data);
        var sql = new ResourceDatabasePopulator(new FileSystemResource(repo.resolve("server/sql/03-formal.sql")));
        sql.execute(data);
        eq(16,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()",Integer.class));
        platform = new FixturePlatform(jdbc);
        platform.seed();
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setMapperLocations(
                new FileSystemResource(repo.resolve("server/src/main/resources/mapper/formal/FormalTaskMapper.xml")),
                new FileSystemResource(repo.resolve("server/src/main/resources/mapper/formal/FormalWorkspaceMapper.xml")),
                new FileSystemResource(repo.resolve("server/src/main/resources/mapper/formal/FormalReviewMapper.xml")),
                new FileSystemResource(repo.resolve("server/src/main/resources/mapper/exchange/ExchangeMapper.xml")));
        SqlSessionFactory sf = Objects.requireNonNull(factory.getObject());
        var mapper = new SqlSessionTemplate(sf);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        MyBatisFormalTaskStore.TransactionRunner runner = new MyBatisFormalTaskStore.TransactionRunner() {
            @Override public <T> T execute(Supplier<T> work) { return tx.execute(status -> work.get()); }
        };
        var codec = new MyBatisFormalWorkspaceStore.JsonCodec() {
            @Override public String encode(Object value) {
                try { return json.writeValueAsString(value); }
                catch (Exception e) { throw new IllegalStateException("Test JSON encode",e); }
            }
            @Override public <T> T decode(String value,Class<T> type) {
                try { return json.readValue(value,type); }
                catch (Exception e) { throw new IllegalStateException("Test JSON decode",e); }
            }
        };
        tasks = new MyBatisFormalTaskStore(mapper.getMapper(FormalTaskMapper.class),runner,new MyBatisFormalTaskStore.ReceiptCodec() {
            public String encode(FormalTask task) { return codec.encode(task); }
            public FormalTask decode(String value) { return codec.decode(value,FormalTask.class); }
        });
        workspaceStore = new MyBatisFormalWorkspaceStore(mapper.getMapper(FormalWorkspaceMapper.class),codec);
        reviewStore = new MyBatisFormalReviewStore(mapper.getMapper(FormalReviewMapper.class),codec);
        var exchangeStore = new MyBatisExchangeStore(mapper.getMapper(ExchangeMapper.class),codec);
        for (String id : List.of("D1","D2")) rules.documents.put(id,new Document(id,"𠀀甲。",new Range(0,4)));
        Clock clock = Clock.fixed(NOW,ZoneOffset.UTC);
        taskService = new FormalTaskService(tasks,platform,clock);
        workspace = new FormalWorkspaceService(tasks,workspaceStore,platform,rules,clock);
        review = new FormalReviewService(tasks,workspaceStore,reviewStore,platform,rules,clock);
        exchange = new ExchangeService(tasks,reviewStore,workspace,platform,rules,exchangeStore,new JacksonExchangeJson(),clock);
    }

    private void run() throws Exception {
        eq("READ-COMMITTED",tasks.transaction(() -> jdbc.queryForObject("SELECT @@transaction_isolation",String.class)));
        var create = new FormalTaskService.CreateInput("Unicode integration",GUIDE,DEADLINE,"C",List.of("C"),
                List.of(new FormalTaskService.ItemInput("D1",null,null,List.of("U1","U2")),
                        new FormalTaskService.ItemInput("D2",null,null,List.of("U1","U2"))),"create");
        FormalTask task = taskService.create(TEAM,"M",create).task();
        FormalTask replay = taskService.create(TEAM,"M",create).task();
        eq(task,replay);
        eq(1,count("SELECT COUNT(*) FROM formal_task"));
        eq(DEADLINE,taskService.tasks(TEAM,"M",null).get(0).deadline());
        task = taskService.start(TEAM,"M",task.id(),"start").task();
        Item a = task.items().get(0), b = task.items().get(1);
        // Real UUID ordering of rows is irrelevant; names identify the frozen document.
        if (!a.revisionId().equals("D1")) { Item temp=a; a=b; b=temp; }
        String taskId=task.id(), itemA=a.id(), itemB=b.id();
        final Item first=a,second=b;
        fails("FORBIDDEN",() -> workspace.workspace("G2","M2",aId(first,"U1")));
        for (Item item : List.of(first,second)) {
            phase(item,Phase.CUT,CUT,true);
            phase(item,Phase.ELEMENT,ELEMENTS,false);
        }
        System.out.println("PASS: 16 real tables, UTC task receipt roundtrip, scoped assignments, CUT/ELEMENT rounds and hiding partial candidates");

        String a1=aId(first,"U1"), a2=aId(first,"U2"), b1=aId(second,"U1"),b2=aId(second,"U2");
        long ar1=save(first,"U1",ELEMENTS,RELATIONS),ar2=save(first,"U2",ELEMENTS,RELATIONS);
        long br1=save(second,"U1",ELEMENTS,RELATIONS),br2=save(second,"U2",ELEMENTS,RELATIONS);
        var firstSubmit = new FormalWorkspaceService.SubmitInput(ar1,"submit-a1");
        platform.failAction="FORMAL_SUBMIT";
        expectFailure(() -> workspace.submit(TEAM,"U1",a1,firstSubmit),"test audit failure");
        eq(0,count("SELECT COUNT(*) FROM formal_submission"));
        eq(0,count("SELECT COUNT(*) FROM formal_workspace_request WHERE request_id='submit-a1'"));
        eq(Progress.IN_PROGRESS,taskService.assignments(TEAM,"U1",null).stream().filter(v->v.assignmentId().equals(a1)).findFirst().orElseThrow().progress());
        eq(0,count("SELECT COUNT(*) FROM it_audit WHERE action='FORMAL_SUBMIT'"));
        platform.failAction=null;
        var independent = Executors.newFixedThreadPool(2);
        try {
            var one = independent.submit(() -> workspace.submit(TEAM,"U1",a1,firstSubmit));
            var two = independent.submit(() -> workspace.submit(TEAM,"U2",a2,new FormalWorkspaceService.SubmitInput(ar2,"submit-a2")));
            eq(Stage.ANNOTATING,one.get(10,TimeUnit.SECONDS).receipt().stage());
            eq(Stage.ANNOTATING,two.get(10,TimeUnit.SECONDS).receipt().stage());
            eq(2,count("SELECT COUNT(*) FROM formal_submission"));
        } finally { independent.shutdownNow(); }
        eq(true,workspace.submit(TEAM,"U1",a1,firstSubmit).replayed());
        fails("INVALID_STATE",() -> review.candidates(TEAM,"C",itemA));

        // Hold a real shared membership lock and task transaction while an exclusive removal tries to proceed.
        platform.blockAction="FORMAL_SUBMIT";
        var executor=Executors.newFixedThreadPool(2);
        try {
            Future<FormalWorkspaceService.Result> last1=executor.submit(() -> workspace.submit(TEAM,"U1",b1,new FormalWorkspaceService.SubmitInput(br1,"submit-b1")));
            platform.entered.await(10,TimeUnit.SECONDS);
            eq(0L,platform.entered.getCount());
            CountDownLatch waiting=new CountDownLatch(1);
            Future<?> removal=executor.submit(() -> {
                waiting.countDown();
                fails("INVALID_STATE",() -> tasks.transaction(() -> {
                    taskService.requireMemberHandoffComplete(TEAM,"M","U1",Set.of(FormalPlatformAccess.Role.ANNOTATOR));
                    jdbc.update("DELETE FROM it_role WHERE team_id=? AND user_id=? AND role_name=?",TEAM,"U1","ANNOTATOR");
                    return null;
                }));
            });
            eq(true,waiting.await(5,TimeUnit.SECONDS));
            try { removal.get(250,TimeUnit.MILLISECONDS); throw new AssertionError("Exclusive membership operation did not wait"); }
            catch (TimeoutException expected) { }
            platform.blockAction=null;
            platform.release.countDown();
            eq(Stage.ANNOTATING,last1.get(10,TimeUnit.SECONDS).receipt().stage());
            removal.get(10,TimeUnit.SECONDS);
            eq(Set.of(FormalPlatformAccess.Role.ANNOTATOR),platform.roles(TEAM,"U1"));
        } finally { platform.release.countDown(); executor.shutdownNow(); }
        // Race two independent connections for the remaining submission. Both obtain one immutable receipt.
        var pool=Executors.newFixedThreadPool(2);
        var last=new FormalWorkspaceService.SubmitInput(br2,"submit-b2");
        try {
            var one=pool.submit(() -> workspace.submit(TEAM,"U2",b2,last));
            var two=pool.submit(() -> workspace.submit(TEAM,"U2",b2,last));
            var r1=one.get(10,TimeUnit.SECONDS); var r2=two.get(10,TimeUnit.SECONDS);
            eq(r1.receipt(),r2.receipt()); eq(true,r1.replayed()!=r2.replayed()); eq(Stage.REVIEWING,r1.receipt().stage());
        } finally { pool.shutdownNow(); }
        eq(4,count("SELECT COUNT(*) FROM formal_submission"));
        System.out.println("PASS: actual audit rollback and receipt uniqueness; two connections serialize member removal and formal submission");

        long aReview=saveReview(first,"C"), bReview=saveReview(second,"C");
        long aSource=review.candidates(TEAM,"C",itemA).sourceSetRev(),bSource=review.candidates(TEAM,"C",itemB).sourceSetRev();
        var general=review.dispute(TEAM,"C",itemA,new FormalReviewService.DisputeInput(aSource,"e1",FormalReview.DisputeKind.GENERAL,
                List.of(new FormalReview.Opinion("U1","synthetic dispute")),"dispute"));
        fails("INVALID_STATE",() -> review.finalizeItem(TEAM,"C",itemA,new FormalReviewService.FinalInput(aReview,aSource,"final-a")));
        review.resolve(TEAM,"C",itemA,general.receipt().objectId(),new FormalReviewService.ResolutionInput(aSource,"accept",null,"resolved","resolve"));
        var finalA=review.finalizeItem(TEAM,"C",itemA,new FormalReviewService.FinalInput(aReview,aSource,"final-a")).receipt().objectId();
        eq(false,review.finalView(TEAM,"M",finalA).summary().exportable());
        var transfer=new FormalTaskService.CuratorHandoffInput("C","OTHER","synthetic handoff","transfer");
        platform.failAction="CURATOR_HANDOFF";
        expectFailure(() -> taskService.handoffCurator(TEAM,"M",taskId,transfer),"test audit failure");
        eq(0,count("SELECT COUNT(*) FROM formal_curator_handoff"));
        platform.failAction=null;
        taskService.handoffCurator(TEAM,"M",taskId,transfer);
        eq(1,count("SELECT COUNT(*) FROM formal_curator_handoff"));
        eq(itemB,jdbc.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(affected_items_json,'$[0]')) FROM formal_curator_handoff",String.class));
        fails("FORBIDDEN",() -> review.finalizeItem(TEAM,"C",itemB,new FormalReviewService.FinalInput(bReview,bSource,"final-b")));
        tasks.transaction(() -> {
            taskService.requireMemberHandoffComplete(TEAM,"M","C",Set.of(FormalPlatformAccess.Role.CURATOR));
            jdbc.update("DELETE FROM it_role WHERE team_id=? AND user_id=? AND role_name=?",TEAM,"C","CURATOR");
            return null;
        });
        var finalB=review.finalizeItem(TEAM,"OTHER",itemB,new FormalReviewService.FinalInput(bReview,bSource,"final-b")).receipt().objectId();
        eq(2,count("SELECT COUNT(*) FROM formal_final"));
        eq(2,review.finals(TEAM,"M",taskId,1,20).total());
        eq(true,review.finalView(TEAM,"M",finalA).summary().exportable());
        System.out.println("PASS: real review draft/source/final mapping, dispute closure, atomic curator transfer and frozen finalized item");

        var request=new CreateInput(List.of(finalA,finalB),List.of(Format.JSON,Format.CSV,Format.XLSX,Format.SVG),"export");
        var exported=exchange.create(TEAM,"M",request).export();
        eq(Status.COMPLETED,exported.status());
        eq(exported,exchange.create(TEAM,"M",request).export());
        eq(1,exchange.list(TEAM,"M",Status.COMPLETED,1,1).total());
        eq(0,exchange.list(TEAM,"M",Status.COMPLETED,2,1).exports().size());
        var download=exchange.download(TEAM,"M",exported.exportId()).file();
        System.out.println("INFO: two-final synthetic ZIP size: " + download.bytes().length + " bytes");
        fails("FORBIDDEN",() -> exchange.download("G2","M2",exported.exportId()));
        Map<String,byte[]> files=new HashMap<>();
        try (var zip=new ZipInputStream(new ByteArrayInputStream(download.bytes()))) {
            for (var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) files.put(entry.getName(),zip.readAllBytes());
        }
        byte[] imported=files.get("final-"+finalA+".json");
        var file=new JacksonExchangeJson().decode(imported);
        eq("𠀀甲。",file.text()); eq(1,file.propositions().get(0).end());
        try (var book=WorkbookFactory.create(new ByteArrayInputStream(files.get("final-"+finalA+".xlsx")))) {
            eq(3,book.getNumberOfSheets());
            eq("documents",book.getSheetAt(0).getSheetName());
            eq("elements",book.getSheetAt(1).getSheetName());
            eq("relation-members",book.getSheetAt(2).getSheetName());
        }
        var mvc=MockMvcBuilders.standaloneSetup(new FormalTaskController(taskService,actor::get),
                        new FormalReviewController(review,actor::get),new ExchangeController(exchange,actor::get))
                .setControllerAdvice(new FormalTaskControllerCheck.TestCommonErrors())
                .setMessageConverters(new ByteArrayHttpMessageConverter(),new MappingJackson2HttpMessageConverter(json)).build();
        eq(200,mvc.perform(get("/api/formal/teams/G/finals")).andReturn().getResponse().getStatus());
        var binary=mvc.perform(get("/api/formal/teams/G/exports/"+exported.exportId()+"/file")).andReturn().getResponse();
        eq(200,binary.getStatus());eq(true,Arrays.equals(download.bytes(),binary.getContentAsByteArray()));
        actor.set("M2");
        eq(403,mvc.perform(get("/api/formal/teams/G2/exports/"+exported.exportId()+"/file")).andReturn().getResponse().getStatus());
        var secondTask=taskService.create(TEAM,"M",new FormalTaskService.CreateInput("Import",GUIDE,DEADLINE,"OTHER",List.of("OTHER"),
                List.of(new FormalTaskService.ItemInput("D1",null,null,List.of("U1","U2"))),"create-import")).task();
        secondTask=taskService.start(TEAM,"M",secondTask.id(),"start-import").task();
        Item importItem=secondTask.items().get(0);
        String importAssignment=aId(importItem,"U1");
        var view=workspace.workspace(TEAM,"U1",importAssignment);
        var importedDraft=exchange.importDraft(TEAM,"U1",importAssignment,view.draftRev(),view.phaseContext(),"import",imported);
        eq(1L,importedDraft.draftRev());
        eq(2,workspace.workspace(TEAM,"U1",importAssignment).snapshot().elements().get(0).end());
        eq(0,count("SELECT COUNT(*) FROM formal_submission WHERE assignment_id=?",importAssignment));
        var cutoff=new FormalWorkspaceService(tasks,workspaceStore,platform,rules,Clock.fixed(DEADLINE,ZoneOffset.UTC));
        var target=workspace.workspace(TEAM,"U2",aId(importItem,"U2"));
        fails("EXPIRED",() -> cutoff.save(TEAM,"U2",target.assignmentId(),new FormalWorkspaceService.SaveInput(0,target.phaseContext(),"expired",
                snapshot(importItem,target.assignmentId(),CUT,List.of()),Map.of())));
        System.out.println("PASS: database archive and pagination, HTTP binary response, independent POI XLSX opening, Unicode roundtrip and exact UTC cutoff");
    }

    private void phase(Item item,Phase phase,List<Element> elements,boolean returnOnce) {
        List<String> users=List.of("U1","U2");
        rules.percent=phase==Phase.CUT ? BigDecimal.TEN : BigDecimal.valueOf(81);
        for (String user : users) {
            long rev=save(item,user,elements,List.of());
            workspace.submitPhase(TEAM,user,aId(item,user),new FormalWorkspaceService.PhaseInput(phase,rev,next("phase")));
            if (user.equals("U1")) eq(0,workspace.review(TEAM,"C",item.id(),phase).candidates().size());
        }
        if (returnOnce) {
            var r=workspace.review(TEAM,"C",item.id(),phase).round();
            workspace.decide(TEAM,"C",item.id(),new FormalWorkspaceService.DecisionInput(phase,r.roundNo(),r.phaseSourceRev(),
                    Decision.RETURN,"retest",null,next("return")));
            for (String user : users) {
                eq("retest",workspace.workspace(TEAM,user,aId(item,user)).returnReason());
                long rev=save(item,user,elements,List.of());
                workspace.submitPhase(TEAM,user,aId(item,user),new FormalWorkspaceService.PhaseInput(phase,rev,next("phase")));
            }
        }
        var r=workspace.review(TEAM,"C",item.id(),phase).round();
        workspace.decide(TEAM,"C",item.id(),new FormalWorkspaceService.DecisionInput(phase,r.roundNo(),r.phaseSourceRev(),
                Decision.PASS,"confirmed",snapshot(item,item.id(),elements,List.of()),next("pass")));
    }

    private long save(Item item,String user,List<Element> elements,List<Relation> relations) {
        String assignment=aId(item,user);
        var v=workspace.workspace(TEAM,user,assignment);
        return workspace.save(TEAM,user,assignment,new FormalWorkspaceService.SaveInput(v.draftRev(),v.phaseContext(),next("save"),
                snapshot(item,assignment,elements,relations),Map.of("x",1))).receipt().draftRev();
    }

    private long saveReview(Item item,String curator) {
        var candidate=review.candidates(TEAM,curator,item.id());
        var first=candidate.candidates().get(0).submission();
        List<FormalReview.SourceInput> links=new ArrayList<>();
        for (Element e : ELEMENTS) links.add(new FormalReview.SourceInput(e.id(),first.id(),e.id(),FormalReview.SourceDecision.ADOPT,null));
        for (Relation r : RELATIONS) links.add(new FormalReview.SourceInput(r.relationId(),first.id(),r.relationId(),FormalReview.SourceDecision.ADOPT,null));
        return review.save(TEAM,curator,item.id(),new FormalReviewService.SaveInput(0,candidate.sourceSetRev(),next("review"),
                snapshot(item,item.id(),ELEMENTS,RELATIONS),links,Map.of())).receipt().reviewRev();
    }

    private String next(String name) { return name+"-"+(++requests); }
    private static String aId(Item item,String user) {
        return item.assignments().stream().filter(a->a.userId().equals(user)).findFirst().orElseThrow().id();
    }
    private static Snapshot snapshot(Item item,String scope,List<Element> elements,List<Relation> relations) {
        return new Snapshot(scope,item.revisionId(),GUIDE,elements,relations);
    }
    private int count(String sql,Object... args) { return jdbc.queryForObject(sql,Integer.class,args); }
    private static void expectFailure(Runnable task,String expected) {
        try { task.run(); throw new AssertionError("Expected failure"); }
        catch (IllegalStateException e) { eq(expected,e.getMessage()); }
    }

    /** Test-only team, role and audit tables use the same real transaction as the formal stores. */
    private static final class FixturePlatform implements FormalPlatformAccess {
        private final JdbcTemplate jdbc;
        volatile String failAction,blockAction;
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        FixturePlatform(JdbcTemplate jdbc) { this.jdbc=jdbc; }
        void seed() {
            jdbc.execute("CREATE TABLE it_team (id VARCHAR(128) PRIMARY KEY) ENGINE=InnoDB");
            jdbc.execute("CREATE TABLE it_role (team_id VARCHAR(128),user_id VARCHAR(128),role_name VARCHAR(32), PRIMARY KEY(team_id,user_id,role_name)) ENGINE=InnoDB");
            jdbc.execute("CREATE TABLE it_audit (id BIGINT AUTO_INCREMENT PRIMARY KEY, actor VARCHAR(128),team_id VARCHAR(128),object_id VARCHAR(128),action VARCHAR(64),at_time DATETIME(6)) ENGINE=InnoDB");
            for (String team : List.of("G","G2")) jdbc.update("INSERT INTO it_team VALUES(?)",team);
            for (String user : List.of("U1","U2")) jdbc.update("INSERT INTO it_role VALUES(?,?,?)","G",user,"ANNOTATOR");
            for (String user : List.of("C","OTHER")) jdbc.update("INSERT INTO it_role VALUES(?,?,?)","G",user,"CURATOR");
            jdbc.update("INSERT INTO it_role VALUES(?,?,?)","G","M","ADMIN");
            jdbc.update("INSERT INTO it_role VALUES(?,?,?)","G2","M2","ADMIN");
        }
        public void lockMembershipScope(String team,MembershipLock mode) {
            String suffix=mode==MembershipLock.SHARED?" FOR SHARE":" FOR UPDATE";
            if (jdbc.queryForList("SELECT id FROM it_team WHERE id=?"+suffix,String.class,team).isEmpty()) throw FormalProblem.forbidden();
        }
        public Set<Role> roles(String team,String actor) {
            return new HashSet<>(jdbc.query("SELECT role_name FROM it_role WHERE team_id=? AND user_id=?",
                    (r,n)->Role.valueOf(r.getString(1)),team,actor));
        }
        public Optional<Revision> revision(String team,String id) {
            return "G".equals(team)&&Set.of("D1","D2").contains(id)?Optional.of(new Revision(id,id,true,false,"doc-"+id)):Optional.empty();
        }
        public boolean guideAvailable(String team,String version) { return "G".equals(team)&&GUIDE.equals(version); }
        public void audit(String actor,String team,String object,String action,Instant at) {
            jdbc.update("INSERT INTO it_audit(actor,team_id,object_id,action,at_time) VALUES(?,?,?,?,?)",actor,team,object,action,java.sql.Timestamp.from(at));
            if (action.equals(failAction)) throw new IllegalStateException("test audit failure");
            if (action.equals(blockAction)) {
                entered.countDown();
                try { if(!release.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("test lock timeout"); }
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
            }
        }
    }
}
