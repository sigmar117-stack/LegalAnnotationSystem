package cn.edu.nju.legal.auth;

import java.time.Instant;
import java.util.List;

/** 每个系统域提供所属组织与角色，供登录/恢复会话返回 organizations。 */
public interface OrganizationDirectory {
    SystemDomain domain();

    List<Organization> organizations(String accountId, Instant now);

    record Organization(String id, String name, List<String> roles) {
    }
}
