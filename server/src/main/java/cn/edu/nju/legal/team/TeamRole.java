package cn.edu.nju.legal.team;

import cn.edu.nju.legal.common.ApiException;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

public enum TeamRole {
    ADMIN("管理员"),
    ANNOTATOR("标注员"),
    CURATOR("裁定员");

    private final String label;

    TeamRole(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static TeamRole parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.invalid("身份代码不能为空");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "ADMIN" -> ADMIN;
            case "ANNOTATOR" -> ANNOTATOR;
            case "CURATOR" -> CURATOR;
            default -> throw ApiException.invalid("未知身份代码：" + raw);
        };
    }

    public static EnumSet<TeamRole> parseAll(Collection<String> raw) {
        EnumSet<TeamRole> roles = EnumSet.noneOf(TeamRole.class);
        if (raw == null) {
            return roles;
        }
        for (String item : raw) {
            roles.add(parse(item));
        }
        return roles;
    }

    public static Set<TeamRole> fromRows(Iterable<String> rows) {
        EnumSet<TeamRole> roles = EnumSet.noneOf(TeamRole.class);
        for (String item : rows) {
            roles.add(parse(item));
        }
        return roles;
    }
}
