package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.annotation.GuideRegistry;
import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.teaching.*;
import cn.edu.nju.legal.teaching.TeachingService.*;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@EnabledIfEnvironmentVariable(named="LEGAL_FORMAL_TEST_DB_URL",matches=".+")
class TeachingIntegrationTests extends FormalPlatformTestSupport {
    @Autowired TeachingService service;
    @Autowired ClassDirectory classes;
    @Autowired PublicationJob job;
    @Autowired GuideRegistry guides;
    @Autowired Clock clock;

    @Test void guidesAreScopedAndImmutable() {
        String path=teamPath()+"/guides";
        var input=Map.of("version","v2","elements",List.of(Map.of("code","SM-X","name","测试子类")),
            "parents",Map.of("SM-X","SM"));
        assertStatus(403,perform(request(post(path).cookie(annotatorCookie),input)));
        assertStatus(200,perform(request(post(path).cookie(ownerCookie),input)));
        assertStatus(409,perform(request(post(path).cookie(ownerCookie),input)));
        assertStatus(200,perform(get(path+"/v2").cookie(annotatorCookie)));
        assertStatus(200,perform(get(path+"/v1.2").cookie(annotatorCookie)));
        assertStatus(404,perform(get("/api/formal/teams/team-b/guides/v2").cookie(ownerCookie)));
        assertTrue(guides.available(team,"v2"));
        assertFalse(guides.available("team-b","v2"));
    }

    String doc(String group,String title) {
        String rev=insertDocument(title,"甲。");
        jdbc.update("""
            UPDATE document d JOIN document_revision r ON d.id=r.document_id
            SET d.org_type='CLASS',d.org_id=? WHERE r.id=?
            """,group,rev);
        return rev;
    }

    void saveDraft(Context c,String kind,String work,String rev,long number,String label) {
        var snapshot=new Snapshot(work,rev,"v1.2",List.of(new Element("e",1,0,2,label,null)),List.of());
        service.save(c,kind,work,new Save(number,snapshot,Map.of(),id()));
    }

    Cookie studentCookie() {
        var login=perform(request(post("/api/teaching/sessions"),Map.of("email","stu1@test.local","password",PASSWORD)));
        assertStatus(200,login);
        return login.getResponse().getCookie("teaching_session");
    }

    JsonNode fetch(Cookie cookie,String path) {
        var result=perform(get(path).cookie(cookie));
        assertStatus(200,result);
        return body(result).required("data");
    }

    @Test void partialPublicationRetryAndRoster() {
        assertThrows(ApiException.class,()->classes.create("s-stu1","学生不应自行建班"));
        var group=classes.create("t-teacher","联调班");
        classes.join("s-stu1",group.classCode());
        Context teacher=new Context(group.id(),"t-teacher"), student=new Context(group.id(),"s-stu1");
        String a=doc(group.id(),"A"), b=doc(group.id(),"B");
        var e=(Exercise)service.configure(teacher,null,new Configuration("两篇",clock.instant().plusSeconds(600),
            true,List.of(new ItemInput(a),new ItemInput(b)),null,id()));
        String first=e.items().get(0).exerciseItemId(), second=e.items().get(1).exerciseItemId();
        var cookie=studentCookie();
        String root="/api/teaching/classes/"+group.id();
        String endpoint=root+"/exercise-items/"+first+"/feedback";
        assertEquals(json.valueToTree(Map.of("submitted",false,"published",false)),fetch(cookie,endpoint));
        saveDraft(teacher,"answer",a,a,0,"SF");
        service.submit(teacher,"answer",a,new Submit(1,id()));
        saveDraft(student,"exercise",first,a,0,"SF");
        Submit request=new Submit(1,id());
        var receipt=service.submit(student,"exercise",first,request);
        assertEquals(json.valueToTree(Map.of("submitted",true,"published",false)),fetch(cookie,endpoint));
        assertEquals(3,fetch(cookie,root+"/exercises/"+e.exerciseId()+"/results/me").get(0).size());
        service.command(teacher,e.exerciseId(),new Command(id()),false);
        assertFalse(fetch(cookie,endpoint).get("published").asBoolean());
        assertEquals(((Map<?,?>)receipt).get("submissionId"),
            ((Map<?,?>)service.submit(student,"exercise",first,request)).get("submissionId"));
        assertThrows(ApiException.class,()->service.submit(student,"exercise",first,new Submit(1,id())));
        classes.join("s-stu2",group.classCode());
        assertEquals(1,service.statistics(teacher,e.exerciseId()).get("totalCount"));
        // Use the scheduler's clock and set an already expired deadline before scanning.
        Timestamp elapsedDeadline = Timestamp.from(clock.instant().minusSeconds(5));
        assertEquals(1, jdbc.update("UPDATE exercise SET deadline=? WHERE id=?", elapsedDeadline, e.exerciseId()));
        job.scan();
        JsonNode firstFeedback = fetch(cookie, endpoint);
        assertTrue(firstFeedback.path("published").asBoolean(), "到期后应自动公布已准备好的答案");
        assertEquals(100, firstFeedback.required("similarity").intValue());
        assertFalse(fetch(cookie,root+"/exercise-items/"+second+"/feedback").get("published").asBoolean());
        saveDraft(teacher,"answer",a,a,1,"SM");
        service.submit(teacher,"answer",a,new Submit(2,id()));
        saveDraft(teacher,"answer",b,b,0,"SF");
        service.submit(teacher,"answer",b,new Submit(1,id()));
        service.publication(teacher,second,new Command(id()));
        job.scan();
        assertEquals(100,fetch(cookie,endpoint).required("similarity").intValue());
        assertEquals(json.valueToTree(Map.of("submitted",false,"published",true)),
            fetch(cookie,root+"/exercise-items/"+second+"/feedback"));
        assertTrue(service.exercises(teacher).get(0).published());
        assertThrows(ApiException.class,()->service.statistics(student,e.exerciseId()));
    }

    private void scoreDraft(Context c,String id,String rev,int matches,boolean extraRelation,long draft) {
        String kind=id.equals(rev)?"answer":"exercise";
        var elements=new ArrayList<Element>();
        for (int n=0;n<36;n++) elements.add(new Element("p"+n,n+1,n,n+1,n<matches?"SF":"GF",null));
        List<Relation> relations=extraRelation?List.of(new Relation("s","S",
            List.of(new Ref("proposition","p0"),new Ref("proposition","p1")))):List.of();
        service.save(c,kind,id,new Save(draft,new Snapshot(id,rev,"v1.2",elements,relations),Map.of(),id()));
        service.submit(c,kind,id,new Submit(draft+1,id()));
    }

    @Test void latestAttemptAndCompleteStudentsOnly() {
        var group=classes.create("t-teacher","两人两篇");
        classes.join("s-stu1",group.classCode());
        classes.join("s-stu2",group.classCode());
        var teacher=new Context(group.id(),"t-teacher");
        var zhou=new Context(group.id(),"s-stu1");
        var lin=new Context(group.id(),"s-stu2");
        String a=doc(group.id(),"A"), b=doc(group.id(),"B");
        for (String rev:List.of(a,b)) {
            jdbc.update("UPDATE document_revision SET text=?,reason_end=36 WHERE id=?","甲".repeat(36),rev);
            scoreDraft(teacher,rev,rev,36,false,0);
        }
        for (boolean complete:List.of(false,true)) {
            verifyScores(teacher,zhou,lin,a,b,complete);
        }
    }

    private void verifyScores(Context teacher,Context zhou,Context lin,String a,String b,boolean complete) {
        var e=(Exercise)service.configure(teacher,null,new Configuration("成绩",Instant.now().plusSeconds(600),
            false,List.of(new ItemInput(a),new ItemInput(b)),null,id()));
        String first=e.items().get(0).exerciseItemId(), second=e.items().get(1).exerciseItemId();
        scoreDraft(zhou,first,a,12,true,0);
        scoreDraft(zhou,first,a,27,false,1);
        scoreDraft(lin,first,a,32,false,0);
        scoreDraft(lin,second,b,32,false,0);
        assertNull(service.statistics(teacher,e.exerciseId()).get("average"));
        if (complete) scoreDraft(zhou,second,b,12,false,0);
        service.command(teacher,e.exerciseId(),new Command(id()),true);
        var stats=service.statistics(teacher,e.exerciseId());
        if (!complete) {
            assertEquals(1,stats.get("completedCount"));
            assertEquals(2,stats.get("totalCount"));
            assertEquals("90.0",stats.get("average").toString());
            assertEquals(1,((List<?>)stats.get("ranking")).size());
            return;
        }
        assertEquals(2,stats.get("completedCount"));
        assertEquals("80.0",stats.get("average").toString());
        var ranking=(List<?>)stats.get("ranking");
        assertEquals("90.0",((Map<?,?>)ranking.get(0)).get("similarity").toString());
        assertEquals("70.0",((Map<?,?>)ranking.get(1)).get("similarity").toString());
        assertEquals(2,service.feedback(zhou,first).get("attemptNo"));
    }

    @Test void fortyConcurrentSubmissions() throws Exception {
        var group=classes.create("t-teacher","并发班");
        var teacher=new Context(group.id(),"t-teacher");
        String rev=doc(group.id(),"A");
        var e=(Exercise)service.configure(teacher,null,new Configuration("并发练习",Instant.now().plusSeconds(600),
            false,List.of(new ItemInput(rev)),null,id()));
        String item=e.items().get(0).exerciseItemId();
        saveDraft(teacher,"answer",rev,rev,0,"SF");
        service.submit(teacher,"answer",rev,new Submit(1,id()));
        var students=new ArrayList<Context>();
        for (int n=0;n<40;n++) {
            String user=id();
            jdbc.update("""
                INSERT INTO account(id,domain,name,email,unit,status,created_at,updated_at)
                VALUES(?,'TEACHING','并发学生',?,'测试','ACTIVE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,user,user+"@test.local");
            classes.join(user,group.classCode());
            var actor=new Context(group.id(),user);
            saveDraft(actor,"exercise",item,rev,0,"SF");
            students.add(actor);
        }
        var pool=Executors.newFixedThreadPool(40);
        var start=new CountDownLatch(1);
        try {
            var futures=students.stream().map(c->pool.submit(()->{
                start.await();
                return service.submit(c,"exercise",item,new Submit(1,id()));
            })).toList();
            long begin=System.nanoTime();
            start.countDown();
            for (var f:futures) assertNotNull(f.get(300,TimeUnit.SECONDS));
            service.publication(teacher,item,new Command(id()));
            var stats=service.statistics(teacher,e.exerciseId());
            long ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin);
            System.out.println("Teaching 40 concurrent submissions through ranking: "+ms+" ms");
            assertTrue(ms<300000);
            assertEquals(40,stats.get("completedCount"));
            assertEquals("100.0",stats.get("average").toString());
            assertEquals(40,((List<?>)stats.get("ranking")).size());
        } finally { pool.shutdownNow(); }
    }
}
