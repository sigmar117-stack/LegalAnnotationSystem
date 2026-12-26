package cn.edu.nju.legal;

import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class LegalApplication {
    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(LegalApplication.class);
        if (Arrays.stream(args).anyMatch(arg -> arg.startsWith("--legal.admin.command="))) {
            app.setWebApplicationType(WebApplicationType.NONE);
        }
        app.run(args);
    }
}
