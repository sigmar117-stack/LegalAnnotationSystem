package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.common.Ids;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    static final Duration SESSION_TTL = Duration.ofDays(7);
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    static final int MAX_FAILURES = 5;

    public record SessionView(String accountId, String name, List<OrganizationDirectory.Organization> organizations) {
    }

    public record LoginResult(String token, SessionView view) {
    }

    private final AccountMapper accounts;
    private final LoginAttempts attempts;
    private final Clock clock;
    private final Map<String, OrganizationDirectory> directories = new HashMap<>();

    public AuthService(AccountMapper accounts, LoginAttempts attempts, Clock clock,
                       List<OrganizationDirectory> directories) {
        this.accounts = accounts;
        this.attempts = attempts;
        this.clock = clock;
        for (OrganizationDirectory directory : directories) {
            this.directories.put(directory.domain().name(), directory);
        }
    }

    public LoginResult login(SystemDomain domain, String email, String password) {
        String normalized = AccountRules.normalizeEmail(email);
        if (normalized.isEmpty() || password == null || password.isEmpty()) {
            throw ApiException.unauthenticated("邮箱或密码错误");
        }
        LoginAttempts.Attempt attempt = attempts.attempt(domain, normalized, password);
        if (!attempt.success()) {
            throw ApiException.unauthenticated(attempt.errorMessage());
        }
        return new LoginResult(attempt.token(), viewOf(attempt.account()));
    }

    @Transactional(readOnly = true)
    public AccountMapper.AccountRow authenticate(SystemDomain domain, String token) {
        if (token == null || token.isBlank()) {
            throw ApiException.unauthenticated("请先登录");
        }
        AccountMapper.SessionRow session = accounts.findSession(Ids.sha256Hex(token));
        if (session == null || !domain.name().equals(session.domain())
            || !session.expiresAt().isAfter(Instant.now(clock))) {
            throw ApiException.unauthenticated("请先登录");
        }
        AccountMapper.AccountRow account = accounts.findById(session.accountId());
        if (account == null || !domain.name().equals(account.domain()) || !"ACTIVE".equals(account.status())) {
            throw ApiException.unauthenticated("请先登录");
        }
        return account;
    }

    @Transactional(readOnly = true)
    public SessionView current(SystemDomain domain, String token) {
        return viewOf(authenticate(domain, token));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void logout(SystemDomain domain, String token) {
        if (token != null && !token.isBlank()) {
            accounts.deleteSession(domain.name(), Ids.sha256Hex(token));
        }
    }

    private SessionView viewOf(AccountMapper.AccountRow account) {
        OrganizationDirectory directory = directories.get(account.domain());
        List<OrganizationDirectory.Organization> organizations = directory == null
            ? List.of()
            : directory.organizations(account.id(), Instant.now(clock));
        return new SessionView(account.id(), account.name(), organizations);
    }
}
