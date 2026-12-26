package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.common.AuditService;
import cn.edu.nju.legal.common.Ids;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
    private static final String RECEIPT_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public record Receipt(String receiptNo, String status) {
    }

    public record AccountCreated(String accountId, String domain, String email, String status) {
    }

    private final AccountMapper accounts;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final Clock clock;

    public RegistrationService(AccountMapper accounts, PasswordEncoder passwordEncoder, AuditService audit,
                               Clock clock) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt submit(String name, String email, String unit) {
        String cleanName = AccountRules.requireText(name, "姓名", 100);
        String cleanEmail = AccountRules.requireEmail(email);
        String cleanUnit = AccountRules.requireText(unit, "单位", 200);
        if (accounts.findByEmail(SystemDomain.FORMAL.name(), cleanEmail) != null) {
            throw new ApiException(409, "INVALID_STATE", "该邮箱已有账号，请直接登录");
        }
        if (accounts.findPendingRegistration(SystemDomain.FORMAL.name(), cleanEmail) != null) {
            throw new ApiException(409, "INVALID_STATE", "该邮箱已有待审核申请");
        }
        Instant now = Instant.now(clock);
        String id = Ids.newId();
        String receiptNo = newReceiptNo();
        accounts.insertRegistration(new AccountMapper.RegistrationRow(
            id, SystemDomain.FORMAL.name(), receiptNo, cleanName, cleanEmail, cleanUnit,
            "PENDING", null, null, null, now));
        audit.success("APPLICANT", "PLATFORM", null, id, "REGISTRATION_SUBMITTED");
        return new Receipt(receiptNo, "PENDING");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AccountCreated approve(String receiptNo, String password) {
        String receipt = AccountRules.requireText(receiptNo, "受理编号", 64);
        String cleanPassword = AccountRules.requirePassword(password);
        AccountMapper.RegistrationRow request = accounts.lockRegistrationByReceipt(receipt);
        if (request == null) {
            throw ApiException.notFound("申请不存在");
        }
        if (!"PENDING".equals(request.status())) {
            throw new ApiException(409, "INVALID_STATE", "申请已处理", Map.of("status", request.status()));
        }
        if (accounts.findByEmail(request.domain(), request.email()) != null) {
            throw new ApiException(409, "INVALID_STATE", "该邮箱已有账号");
        }
        Instant now = Instant.now(clock);
        String accountId = Ids.newId();
        accounts.insertAccount(new AccountMapper.AccountRow(
            accountId, request.domain(), request.name(), request.email(), null, request.unit(),
            passwordEncoder.encode(cleanPassword), "ACTIVE", 0, null, now, now));
        accounts.updateRegistrationStatus(request.id(), "APPROVED", null, "maintenance", now);
        audit.success("maintenance", "PLATFORM", null, request.id(), "REGISTRATION_APPROVED");
        return new AccountCreated(accountId, request.domain(), request.email(), "ACTIVE");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reject(String receiptNo, String reason) {
        String receipt = AccountRules.requireText(receiptNo, "受理编号", 64);
        String cleanReason = AccountRules.requireText(reason, "拒绝原因", 500);
        AccountMapper.RegistrationRow request = accounts.lockRegistrationByReceipt(receipt);
        if (request == null) {
            throw ApiException.notFound("申请不存在");
        }
        if (!"PENDING".equals(request.status())) {
            throw new ApiException(409, "INVALID_STATE", "申请已处理", Map.of("status", request.status()));
        }
        Instant now = Instant.now(clock);
        accounts.updateRegistrationStatus(request.id(), "REJECTED", cleanReason, "maintenance", now);
        audit.success("maintenance", "PLATFORM", null, request.id(), "REGISTRATION_REJECTED");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AccountCreated createAccount(SystemDomain domain, String email, String name, String unit, String password) {
        String cleanEmail = AccountRules.requireEmail(email);
        String cleanName = AccountRules.requireText(name, "姓名", 100);
        String cleanUnit = AccountRules.optionalText(unit, "单位", 200);
        String cleanPassword = AccountRules.requirePassword(password);
        if (accounts.findByEmail(domain.name(), cleanEmail) != null) {
            throw new ApiException(409, "INVALID_STATE", "该邮箱已有账号");
        }
        Instant now = Instant.now(clock);
        String accountId = Ids.newId();
        accounts.insertAccount(new AccountMapper.AccountRow(
            accountId, domain.name(), cleanName, cleanEmail, null, cleanUnit,
            passwordEncoder.encode(cleanPassword), "ACTIVE", 0, null, now, now));
        audit.success("maintenance", "PLATFORM", null, accountId, "ACCOUNT_CREATED");
        return new AccountCreated(accountId, domain.name(), cleanEmail, "ACTIVE");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resetPassword(SystemDomain domain, String email, String password) {
        String cleanEmail = AccountRules.requireEmail(email);
        String cleanPassword = AccountRules.requirePassword(password);
        AccountMapper.AccountRow account = accounts.lockByEmail(domain.name(), cleanEmail);
        if (account == null) {
            throw ApiException.notFound("账号不存在");
        }
        Instant now = Instant.now(clock);
        accounts.setPassword(account.id(), passwordEncoder.encode(cleanPassword), now);
        audit.success("maintenance", "PLATFORM", null, account.id(), "ACCOUNT_PASSWORD_RESET");
    }

    private String newReceiptNo() {
        for (int i = 0; i < 10; i++) {
            String receiptNo = "REG-" + Ids.randomChars(RECEIPT_ALPHABET, 8);
            if (accounts.findRegistrationByReceipt(receiptNo) == null) {
                return receiptNo;
            }
        }
        throw new IllegalStateException("无法生成唯一受理编号");
    }
}
