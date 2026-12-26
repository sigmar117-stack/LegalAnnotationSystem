package cn.edu.nju.legal.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

public final class SessionCookies {
    private SessionCookies() {
    }

    public static String read(HttpServletRequest request, SystemDomain domain) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (domain.cookieName().equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    public static ResponseCookie create(SystemDomain domain, String token) {
        return ResponseCookie.from(domain.cookieName(), token)
            .httpOnly(true)
            .sameSite("Lax")
            .path("/api/" + domain.path())
            .maxAge(AuthService.SESSION_TTL)
            .build();
    }

    public static ResponseCookie clear(SystemDomain domain) {
        return ResponseCookie.from(domain.cookieName(), "")
            .httpOnly(true)
            .sameSite("Lax")
            .path("/api/" + domain.path())
            .maxAge(0)
            .build();
    }
}
