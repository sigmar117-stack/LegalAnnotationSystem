package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.Ids;
import java.time.Clock;
import java.time.Instant;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 登录凭据校验与失败计数必须独立提交事务，不能因随后抛出的 401 被回滚。 */
@Service
public class LoginAttempts {
    public record Attempt(boolean success, String token, AccountMapper.AccountRow account, String errorMessage) {
        static Attempt failure(String message) {
            return new Attempt(false, null, null, message);
        }

        static Attempt success(String token, AccountMapper.AccountRow account) {
            return new Attempt(true, token, account, null);
        }
    }

    private final AccountMapper accounts;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public LoginAttempts(AccountMapper accounts, PasswordEncoder passwordEncoder, Clock clock) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Attempt attempt(SystemDomain domain, String normalizedEmail, String password) {
        Instant now = Instant.now(clock);
        AccountMapper.AccountRow account = accounts.lockByEmail(domain.name(), normalizedEmail);
        if (account == null || !"ACTIVE".equals(account.status())) {
            return Attempt.failure("邮箱或密码错误");
        }
        if (account.lockedUntil() != null && account.lockedUntil().isAfter(now)) {
            return Attempt.failure("登录失败次数过多，请稍后再试");
        }
        int previousFailures = account.lockedUntil() != null ? 0 : account.failedLoginCount();
        boolean matches = account.passwordHash() != null && passwordEncoder.matches(password, account.passwordHash());
        if (!matches) {
            int failures = previousFailures + 1;
            Instant lockedUntil = failures >= AuthService.MAX_FAILURES ? now.plus(AuthService.LOCK_DURATION) : null;
            accounts.updateLoginFailure(account.id(), failures, lockedUntil, now);
            return Attempt.failure("邮箱或密码错误");
        }
        accounts.updateLoginSuccess(account.id(), now);
        String token = Ids.randomToken();
        accounts.insertSession(new AccountMapper.SessionRow(
            Ids.sha256Hex(token), account.id(), domain.name(), now, now.plus(AuthService.SESSION_TTL)));
        return Attempt.success(token, account);
    }
}
