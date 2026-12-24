package cn.edu.nju.legal.auth;

import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class AdminCli implements ApplicationRunner {
    private final ApplicationArguments args;
    private final RegistrationService registrations;
    private final TestIdentitySeeder seeder;

    public AdminCli(ApplicationArguments args, RegistrationService registrations, TestIdentitySeeder seeder) {
        this.args = args;
        this.registrations = registrations;
        this.seeder = seeder;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        List<String> command = args.getOptionValues("legal.admin.command");
        if (command == null || command.isEmpty()) {
            return;
        }
        switch (command.get(0).trim()) {
            case "approve-registration" -> {
                var created = registrations.approve(required("legal.admin.receipt"), required("legal.admin.password"));
                System.out.println("已开通账号: " + created.accountId() + " " + created.domain() + " " + created.email());
            }
            case "reject-registration" -> {
                registrations.reject(required("legal.admin.receipt"), required("legal.admin.reason"));
                System.out.println("已拒绝申请: " + required("legal.admin.receipt"));
            }
            case "create-account" -> {
                var created = registrations.createAccount(
                    SystemDomain.parse(required("legal.admin.domain")),
                    required("legal.admin.email"),
                    required("legal.admin.name"),
                    optional("legal.admin.unit"),
                    required("legal.admin.password"));
                System.out.println("已创建账号: " + created.accountId() + " " + created.domain() + " " + created.email());
            }
            case "reset-password" -> {
                registrations.resetPassword(
                    SystemDomain.parse(required("legal.admin.domain")),
                    required("legal.admin.email"),
                    required("legal.admin.password"));
                System.out.println("已重置密码: " + required("legal.admin.email"));
            }
            case "seed-test-identities" -> {
                List<String> lines = seeder.seed(required("legal.admin.password"));
                System.out.println("已建立测试身份（仅测试库使用）:");
                lines.forEach(System.out::println);
            }
            default -> throw new IllegalArgumentException("未知管理命令: " + command.get(0));
        }
    }

    private String required(String name) {
        String value = optional(name);
        if (value == null) {
            throw new IllegalArgumentException("缺少参数 --" + name);
        }
        return value;
    }

    private String optional(String name) {
        List<String> values = args.getOptionValues(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }
}
