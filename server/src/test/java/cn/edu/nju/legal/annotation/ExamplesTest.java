package cn.edu.nju.legal.annotation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static cn.edu.nju.legal.formal.FormalWorkspace.*;
import static org.junit.jupiter.api.Assertions.*;

class ExamplesTest {
    record Example(String name,String text,Snapshot snapshot,List<String> save,List<String> submit) {}

    @Test void sharedExamples() throws Exception {
        var mapper=new ObjectMapper();
        var root=Path.of("../docs/examples/annotation");
        var cases=mapper.readValue(root.resolve("cases.json").toFile(),Example[].class);
        assertEquals(mapper.readValue(root.resolve("valid.json").toFile(),Snapshot.class),cases[0].snapshot);
        for (var example:cases) {
            var doc=new Document("V3",example.text,new Range(0,example.text.length()));
            for (boolean submit:List.of(false,true)) {
                var issues=Guide.validate(doc,example.snapshot,Phase.RELATION,submit).stream()
                    .map(i->i.id()+"."+i.path()+"."+i.reason()).toList();
                assertEquals(submit?example.submit:example.save,issues,example.name+" submit="+submit);
            }
        }
    }
}
