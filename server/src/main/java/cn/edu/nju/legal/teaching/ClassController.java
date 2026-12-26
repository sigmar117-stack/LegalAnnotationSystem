package cn.edu.nju.legal.teaching;

import cn.edu.nju.legal.auth.*;
import cn.edu.nju.legal.common.ApiResponse.Success;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/teaching")
public record ClassController(AuthService auth, ClassDirectory classes) {
    public record Create(String name) {}
    public record Join(String classCode) {}
    private String actor(String token) { return auth.authenticate(SystemDomain.TEACHING,token).id(); }
    @PostMapping("/classes")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Success<ClassDirectory.ClassInfo> create(@CookieValue(name="teaching_session",required=false) String token,@RequestBody Create input) {
        return Success.of(classes.create(actor(token),input.name()));
    }
    @PostMapping("/memberships")
    public Success<OrganizationDirectory.Organization> join(@CookieValue(name="teaching_session",required=false) String token,@RequestBody Join input) {
        return Success.of(classes.join(actor(token),input.classCode()));
    }
    @GetMapping("/classes/{id}")
    public Success<ClassDirectory.ClassInfo> detail(@CookieValue(name="teaching_session",required=false) String token,@PathVariable String id) {
        return Success.of(classes.detail(id,actor(token)));
    }
    @GetMapping("/classes/{id}/members")
    public Success<List<ClassDirectory.Person>> members(@CookieValue(name="teaching_session",required=false) String token,@PathVariable String id) {
        return Success.of(classes.members(id,actor(token)));
    }
}
