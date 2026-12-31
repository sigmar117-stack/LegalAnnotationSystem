package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/{system:formal|teaching}")
public class SessionController {
    private final AuthService auth;

    public SessionController(AuthService auth) {
        this.auth = auth;
    }

    public record LoginInput(String email, String password) {
    }

    @PostMapping("/sessions")
    public ResponseEntity<ApiResponse.Success<AuthService.SessionView>> login(
        @PathVariable String system, @RequestBody LoginInput input, HttpServletRequest request) {
        SystemDomain domain = SystemDomain.fromPath(system);
        AuthService.LoginResult result = auth.login(domain, input == null ? null : input.email(),
            input == null ? null : input.password());
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, SessionCookies.create(domain, result.token()).toString())
            .body(ApiResponse.Success.of(result.view()));
    }

    @GetMapping("/sessions/current")
    public ApiResponse.Success<AuthService.SessionView> current(@PathVariable String system,
                                                                HttpServletRequest request) {
        SystemDomain domain = SystemDomain.fromPath(system);
        return ApiResponse.Success.of(auth.current(domain, SessionCookies.read(request, domain)));
    }

    @DeleteMapping("/sessions/current")
    public ResponseEntity<Void> logout(@PathVariable String system, HttpServletRequest request) {
        SystemDomain domain = SystemDomain.fromPath(system);
        auth.logout(domain, SessionCookies.read(request, domain));
        return ResponseEntity.noContent()
            .header(HttpHeaders.SET_COOKIE, SessionCookies.clear(domain).toString())
            .build();
    }
}
