package cn.edu.nju.legal.auth;

import java.time.Instant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AccountMapper {
    record AccountRow(String id, String domain, String name, String email, String phone, String unit,
                      String passwordHash, String status, int failedLoginCount, Instant lockedUntil,
                      Instant createdAt, Instant updatedAt) {
    }

    record SessionRow(String tokenHash, String accountId, String domain, Instant createdAt, Instant expiresAt) {
    }

    record RegistrationRow(String id, String domain, String receiptNo, String name, String email, String unit,
                           String status, String rejectReason, String reviewedBy, Instant reviewedAt,
                           Instant createdAt) {
    }

    @org.apache.ibatis.annotations.Insert("INSERT INTO teaching_creator(user_id) VALUES(#{user}) ON DUPLICATE KEY UPDATE user_id=user_id")
    void grantTestTeacher(@Param("user") String user);

    AccountRow findByEmail(@Param("domain") String domain, @Param("email") String email);

    AccountRow lockByEmail(@Param("domain") String domain, @Param("email") String email);

    AccountRow findById(@Param("id") String id);

    int insertAccount(AccountRow row);

    int updateLoginFailure(@Param("id") String id, @Param("failedLoginCount") int failedLoginCount,
                           @Param("lockedUntil") Instant lockedUntil, @Param("updatedAt") Instant updatedAt);

    int updateLoginSuccess(@Param("id") String id, @Param("updatedAt") Instant updatedAt);

    int setPassword(@Param("id") String id, @Param("passwordHash") String passwordHash,
                    @Param("updatedAt") Instant updatedAt);

    int insertSession(SessionRow row);

    SessionRow findSession(@Param("tokenHash") String tokenHash);

    int deleteSession(@Param("domain") String domain, @Param("tokenHash") String tokenHash);

    int insertRegistration(RegistrationRow row);

    RegistrationRow findRegistrationByReceipt(@Param("receiptNo") String receiptNo);

    RegistrationRow lockRegistrationByReceipt(@Param("receiptNo") String receiptNo);

    RegistrationRow findPendingRegistration(@Param("domain") String domain, @Param("email") String email);

    int updateRegistrationStatus(@Param("id") String id, @Param("status") String status,
                                 @Param("rejectReason") String rejectReason, @Param("reviewedBy") String reviewedBy,
                                 @Param("reviewedAt") Instant reviewedAt);
}
