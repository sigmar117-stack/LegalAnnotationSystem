package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

public final class AccountRules {
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private AccountRules() {
    }

    public static String requireText(String value, String label, int maxLength) {
        if (value == null || value.isBlank()) {
            throw ApiException.invalid("请填写" + label);
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw ApiException.invalid(label + "不能超过" + maxLength + "个字符");
        }
        return trimmed;
    }

    public static String optionalText(String value, String label, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return requireText(value, label, maxLength);
    }

    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    public static String requireEmail(String email) {
        String normalized = normalizeEmail(email);
        if (normalized.isEmpty() || normalized.length() > 254 || !EMAIL.matcher(normalized).matches()) {
            throw ApiException.invalid("邮箱格式不正确");
        }
        return normalized;
    }

    public static String requirePassword(String password) {
        if (password == null || password.length() < 8) {
            throw ApiException.invalid("密码至少 8 位");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw ApiException.invalid("密码过长");
        }
        return password;
    }
}
