package cn.edu.nju.legal.teaching;

import cn.edu.nju.legal.auth.AuthService;
import cn.edu.nju.legal.auth.SystemDomain;
import cn.edu.nju.legal.common.ApiResponse.Success;
import cn.edu.nju.legal.teaching.TeachingService.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/teaching/classes/{group}")
public record TeachingController(AuthService auth, TeachingService service) {
    @ModelAttribute("actor")
    public Context context(@CookieValue(name="teaching_session",required=false) String token,@PathVariable String group) {
        return new Context(group,auth.authenticate(SystemDomain.TEACHING,token).id());
    }

    @GetMapping("/exercises")
    public Success<?> exercises(@ModelAttribute(value="actor",binding=false) Context c) {
        return Success.of(service.exercises(c));
    }

    @PostMapping("/exercises")
    public Success<?> create(@ModelAttribute(value="actor",binding=false) Context c,
            @RequestBody Configuration input) {
        return Success.of(service.configure(c,null,input));
    }

    @RequestMapping(value="/exercises/{id}",method={RequestMethod.PUT,RequestMethod.PATCH})
    public Success<?> update(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id,
            @RequestBody Configuration input) {
        return Success.of(service.configure(c,id,input));
    }

    @PostMapping("/exercises/{id}/close")
    public Success<?> close(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id,
            @RequestBody Command input) {
        return Success.of(service.command(c,id,input,false));
    }

    @PostMapping("/exercises/{id}/publish")
    public Success<?> publish(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id,
            @RequestBody Command input) {
        return Success.of(service.command(c,id,input,true));
    }

    @PostMapping("/exercise-items/{id}/publication")
    public Success<?> publication(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id,@RequestBody Command input) {
        return Success.of(service.publication(c,id,input));
    }

    @GetMapping("/exercises/{id}/results/me")
    public Success<?> results(@ModelAttribute(value="actor",binding=false) Context c,@PathVariable String id) {
        return Success.of(service.results(c,id));
    }

    @GetMapping("/exercises/{id}/statistics")
    public Success<?> statistics(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id) {
        return Success.of(service.statistics(c,id));
    }

    @GetMapping("/exercise-items")
    public Success<?> practice(@ModelAttribute(value="actor",binding=false) Context c) {
        return Success.of(service.practice(c));
    }

    @GetMapping("/exercise-items/{id}/feedback")
    public Success<?> feedback(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id) {
        return Success.of(service.feedback(c,id));
    }

    @GetMapping("/workspaces/{kind}/{id}")
    public Success<?> workspace(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String kind,
            @PathVariable String id) {
        return Success.of(service.workspace(c,kind,id));
    }

    @PutMapping("/workspaces/{kind}/{id}/draft")
    public Success<?> save(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String kind,
            @PathVariable String id,
            @RequestBody Save input) {
        return Success.of(service.save(c,kind,id,input));
    }

    @PostMapping("/revisions/{id}/answers")
    public Success<?> confirm(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id,
            @RequestBody Submit input) {
        return Success.of(service.submit(c,"answer",id,input));
    }

    @PostMapping("/exercise-items/{id}/retries")
    public Success<?> retry(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id, @RequestBody Submit input) {
        return Success.of(service.submit(c,"retry",id,input));
    }

    @PostMapping("/exercise-items/{id}/submissions")
    public Success<?> submit(@ModelAttribute(value="actor",binding=false) Context c,
            @PathVariable String id,
            @RequestBody Submit input) {
        return Success.of(service.submit(c,"exercise",id,input));
    }
}
