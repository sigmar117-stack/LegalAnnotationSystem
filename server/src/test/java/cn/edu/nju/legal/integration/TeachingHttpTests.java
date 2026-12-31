package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.LegalApplication;
import cn.edu.nju.legal.auth.TestIdentitySeeder;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes=LegalApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties={"server.address=127.0.0.1","legal.publication.delay-ms=500"})
@EnabledIfEnvironmentVariable(named="LEGAL_HTTP_TEST_DB_URL",matches=".+")
@EnabledIfEnvironmentVariable(named="LEGAL_TEST_HTTP",matches="true")
class TeachingHttpTests {
    @LocalServerPort int port;
    @Autowired TestIdentitySeeder identities;

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",()->System.getenv("LEGAL_HTTP_TEST_DB_URL"));
        registry.add("spring.datasource.username",()->System.getenv("LEGAL_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password",()->System.getenv().getOrDefault("LEGAL_TEST_DB_PASSWORD",""));
    }

    @Test void realHttp() throws Exception {
        identities.seed(FormalPlatformTestSupport.PASSWORD);
        run("test-system.mjs");
        if ("true".equals(System.getenv("LEGAL_TEST_BROWSER"))) run("test-browser.mjs");
    }

    private void run(String script) throws Exception {
        var log=Path.of("target",script+".log");
        var builder=new ProcessBuilder("node","scripts/"+script).directory(Path.of("../web").toFile())
            .redirectErrorStream(true).redirectOutput(log.toAbsolutePath().toFile());
        var env=builder.environment();
        env.put("LEGAL_SERVER_PORT",Integer.toString(port));
        env.put("WEB_PORT",Integer.toString(port));
        env.put("LEGAL_TEST_PASSWORD",FormalPlatformTestSupport.PASSWORD);
        var process=builder.start();
        try {
            assertTrue(process.waitFor(180,TimeUnit.SECONDS),script);
            System.out.println(java.nio.file.Files.readString(log));
            assertEquals(0,process.exitValue(),script);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
