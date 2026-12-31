package cn.edu.nju.legal.annotation;

import java.util.List;
import org.junit.jupiter.api.Test;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static org.junit.jupiter.api.Assertions.*;

class GuideTest {
    final Document document = new Document("v", "甲。乙。丙。丁。",new Range(0,8));
    Ref p(String id) { return new Ref("proposition",id); }
    Ref r(String id) { return new Ref("relation",id); }
    Snapshot example(String prefix) {
        return new Snapshot("a","v","v1.2",List.of(
            new Element(prefix+"1",1,0,2,"SF",null),
            new Element(prefix+"2",2,2,4,"SM",null),
            new Element(prefix+"3",3,4,6,"GM","GM-L"),
            new Element(prefix+"4",4,6,8,"SM",null)),
            List.of(new Relation(prefix+"s","S",List.of(r(prefix+"m"),p(prefix+"4"))),
                new Relation(prefix+"m","M",List.of(r(prefix+"j"),p(prefix+"3"))),
                new Relation(prefix+"j","J",List.of(p(prefix+"1"),p(prefix+"2")))));
    }

    @Test void referencesSurviveRenumberingAndInputOrder() {
        var a=example("a");
        assertEquals(List.of(),Guide.validate(document,a,Phase.RELATION,true));
        assertEquals(100,Alignment.similarity(a,example("b")).intValue());
        assertEquals(0,Alignment.compare(Phase.CUT,List.of(a,example("b"))).percent().intValue());
    }

    @Test void cutDifferenceUsesInternalBoundariesOnly() {
        var a=example("a");
        var b=new Snapshot("a","v","v1.2",List.of(
            new Element("x",1,0,4,"SF",null),a.elements().get(2),a.elements().get(3)),List.of());
        assertEquals("33.33",Alignment.compare(Phase.CUT,List.of(a,b)).percent().toPlainString());
        assertEquals("40.0",Alignment.similarity(new Snapshot("a","v","v1.2",a.elements(),List.of()),b).toPlainString());
    }

    @Test void exactIntervalsAndDirection() {
        var e=List.of(new Element("p",1,0,4,"SF",null),new Element("q",2,4,8,"SM",null));
        var f=List.of(new Element("x",1,0,5,"SF",null),new Element("y",2,5,8,"SM",null));
        var a=new Snapshot("a","v","v1.2",e,List.of(new Relation("s","S",List.of(p("p"),p("q")))));
        var b=new Snapshot("b","v","v1.2",f,List.of(new Relation("t","S",List.of(p("x"),p("y")))));
        assertEquals("0.0",Alignment.similarity(a,b).toPlainString());
        assertFalse(Alignment.evaluate(a,b).feedback().isEmpty());
        var reversed=new Snapshot("b","v","v1.2",e,List.of(new Relation("t","S",List.of(p("q"),p("p")))));
        assertEquals("66.7",Alignment.similarity(a,reversed).toPlainString());
        var wrong=new Snapshot("b","v","v1.2",List.of(e.get(0),new Element("q",2,4,8,"SF",null)),List.of());
        assertEquals("44.4",Alignment.similarity(a,wrong).toPlainString());
    }

    @Test void skipEmptyDimensions() {
        var empty=new Snapshot("a","v","v1.2",List.of(),List.of());
        assertNull(Alignment.similarity(empty,empty));
        var non=new Snapshot("a","v","v1.2",List.of(new Element("z",null,0,2,"IS",null)),List.of());
        assertEquals("100.0",Alignment.similarity(non,non).toPlainString());
        assertEquals("0.0",Alignment.similarity(non,empty).toPlainString());
    }

    @Test void compiledGraphCanBeFrozenForSubmission() {
        var graph = new AnnotationService(null,null).compile(document,example("a"));
        assertEquals(graph,cn.edu.nju.legal.formal.FormalWorkspace.frozenMap(graph));
    }

    @Test void draftMayContainPendingMatchButCannotSubmitIt() {
        var a=example("");
        var bad=new Snapshot("a","v","v1.2",a.elements(),List.of(new Relation("m","M",List.of(p("1"),p("2")))));
        assertTrue(Guide.validate(document,bad,Phase.RELATION,false).isEmpty());
        assertEquals(List.of(new Issue("m","args[1]","EXPECTED_GENERAL")),Guide.validate(document,bad,Phase.RELATION,true));
        assertTrue(Alignment.similarity(a,bad).intValue()<100);
    }

    @Test void missingIntervalsAndCyclesAreLocated() {
        var a=example("");
        var bad=new Snapshot("a","v","v1.2",a.elements().subList(0,3),
            List.of(new Relation("r","A",List.of(p("1"),r("r")))));
        var issues=Guide.validate(document,bad,Phase.RELATION,true);
        assertTrue(issues.stream().anyMatch(i -> "MISSING_TEXT".equals(i.reason())));
        assertTrue(issues.stream().anyMatch(i -> "CYCLE".equals(i.reason())));
    }
}
