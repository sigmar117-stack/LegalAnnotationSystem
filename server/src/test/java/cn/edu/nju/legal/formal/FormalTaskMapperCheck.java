package cn.edu.nju.legal.formal;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;

/** Parse the real mapper with MyBatis; a live database is covered by later integration tests. */
public final class FormalTaskMapperCheck {
    public static void main(String[] args) throws Exception {
        Configuration configuration = new Configuration();
        try (InputStream input = Files.newInputStream(Path.of(args[0]))) {
            new XMLMapperBuilder(input, configuration, args[0], configuration.getSqlFragments()).parse();
        }
        String namespace = FormalTaskMapper.class.getName() + ".";
        for (var method : FormalTaskMapper.class.getDeclaredMethods()) {
            if (!configuration.hasStatement(namespace + method.getName())) {
                throw new AssertionError("Missing statement: " + method.getName());
            }
        }
        var row = new FormalTaskMapper.TaskRow("T1", "G1", "demo", "v1.2", Instant.EPOCH,
                FormalTask.Stage.DRAFT, "M1", Instant.EPOCH);
        var insert = configuration.getMappedStatement(namespace + "insertTask").getBoundSql(row);
        if (insert.getParameterMappings().size() != 8) throw new AssertionError("insertTask parameters");
        var key = new FormalTaskMapper.TaskKey("G1", "T1");
        var lock = configuration.getMappedStatement(namespace + "lockTask").getBoundSql(key);
        if (!lock.getSql().contains("FOR UPDATE")) throw new AssertionError("Task lock is missing");
        var handoff = new FormalTaskStore.CuratorHandoff("H1","T1","C1","C2",java.util.List.of("I1","I2"),"M1","reason",Instant.EPOCH);
        var boundHandoff = configuration.getMappedStatement(namespace + "insertCuratorHandoff").getBoundSql(handoff);
        if (boundHandoff.getParameterMappings().size() != 9 || !boundHandoff.getSql().contains("JSON_ARRAY"))
            throw new AssertionError("Curator handoff parameters");
        System.out.println("PASS: MyBatis parsed all task mapper statements and checked bound SQL for task insert and task lock");
    }
}
