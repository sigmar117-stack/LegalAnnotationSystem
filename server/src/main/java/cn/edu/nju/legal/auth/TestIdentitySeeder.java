package cn.edu.nju.legal.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 仅用于测试库初始化：建立统一的测试账号、团体与身份，可重复执行。 */
@Service
public class TestIdentitySeeder {
    public static final String TEST_PASSWORD_HINT = "测试口令由调用方传入，至少 8 位";

    private final AccountMapper accounts;
    private final TeamSeeder teamSeeder;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public TestIdentitySeeder(AccountMapper accounts, TeamSeeder teamSeeder, PasswordEncoder passwordEncoder,
                              Clock clock) {
        this.accounts = accounts;
        this.teamSeeder = teamSeeder;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    public interface TeamSeeder {
        String ensureTeam(String id, String name, String inviteCode, String ownerId, Instant now);

        void ensureMember(String teamId, String accountId, String role, String grantedBy, Instant now);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<String> seed(String password) {
        String cleanPassword = AccountRules.requirePassword(password);
        Instant now = Instant.now(clock);
        String hash = passwordEncoder.encode(cleanPassword);

        String admin = ensureAccount("u-admin", SystemDomain.FORMAL, "甲团管理员", "admin@test.local", "测试单位", hash, now);
        String ann1 = ensureAccount("u-ann1", SystemDomain.FORMAL, "标注员甲", "ann1@test.local", "测试单位", hash, now);
        String ann2 = ensureAccount("u-ann2", SystemDomain.FORMAL, "标注员乙", "ann2@test.local", "测试单位", hash, now);
        String cur1 = ensureAccount("u-cur1", SystemDomain.FORMAL, "裁定员甲", "cur1@test.local", "测试单位", hash, now);
        String ownerB = ensureAccount("u-owner-b", SystemDomain.FORMAL, "乙团负责人", "owner-b@test.local", "测试单位", hash, now);
        String teacher = ensureAccount("t-teacher", SystemDomain.TEACHING, "测试教师", "teacher@test.local", "测试班级", hash, now);
        accounts.grantTestTeacher(teacher);
        String stu1 = ensureAccount("s-stu1", SystemDomain.TEACHING, "测试学生一", "stu1@test.local", "测试班级", hash, now);
        String stu2 = ensureAccount("s-stu2", SystemDomain.TEACHING, "测试学生二", "stu2@test.local", "测试班级", hash, now);

        String teamA = teamSeeder.ensureTeam("team-a", "甲团", "ALPHA-1001", admin, now);
        String teamB = teamSeeder.ensureTeam("team-b", "乙团", "BRAVO-2002", ownerB, now);

        teamSeeder.ensureMember(teamA, admin, null, admin, now);
        teamSeeder.ensureMember(teamA, ann1, "ANNOTATOR", admin, now);
        teamSeeder.ensureMember(teamA, ann2, "ANNOTATOR", admin, now);
        teamSeeder.ensureMember(teamA, cur1, "CURATOR", admin, now);
        teamSeeder.ensureMember(teamB, ownerB, null, ownerB, now);
        teamSeeder.ensureMember(teamB, admin, "ANNOTATOR", ownerB, now);

        List<String> lines = new ArrayList<>();
        lines.add("u-admin admin@test.local 甲团:最高管理 乙团:标注员");
        lines.add("u-ann1 ann1@test.local 甲团:标注员");
        lines.add("u-ann2 ann2@test.local 甲团:标注员");
        lines.add("u-cur1 cur1@test.local 甲团:裁定员");
        lines.add("u-owner-b owner-b@test.local 乙团:最高管理");
        lines.add("t-teacher teacher@test.local 教学账号(老师)");
        lines.add("s-stu1 stu1@test.local 教学账号(学生)");
        lines.add("s-stu2 stu2@test.local 教学账号(学生)");
        return lines;
    }

    private String ensureAccount(String id, SystemDomain domain, String name, String email, String unit,
                                 String passwordHash, Instant now) {
        AccountMapper.AccountRow existing = accounts.findByEmail(domain.name(), email);
        if (existing != null) {
            accounts.setPassword(existing.id(), passwordHash, now);
            return existing.id();
        }
        accounts.insertAccount(new AccountMapper.AccountRow(
            id, domain.name(), name, email, null, unit, passwordHash, "ACTIVE", 0, null, now, now));
        return id;
    }
}
