package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.ApiException;
import java.util.Locale;

public enum SystemDomain {
    FORMAL("formal", "formal_session"),
    TEACHING("teaching", "teaching_session");

    private final String path;
    private final String cookieName;

    SystemDomain(String path, String cookieName) {
        this.path = path;
        this.cookieName = cookieName;
    }

    public String path() {
        return path;
    }

    public String cookieName() {
        return cookieName;
    }

    public static SystemDomain fromPath(String path) {
        for (SystemDomain domain : values()) {
            if (domain.path.equals(path)) {
                return domain;
            }
        }
        throw ApiException.notFound("资源不存在");
    }

    public static SystemDomain parse(String value) {
        if (value == null) {
            throw ApiException.invalid("请指定系统域");
        }
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "FORMAL" -> FORMAL;
            case "TEACHING" -> TEACHING;
            default -> throw ApiException.invalid("未知系统域");
        };
    }
}
