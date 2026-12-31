package cn.edu.nju.legal.document;

import cn.edu.nju.legal.annotation.Guide;
import cn.edu.nju.legal.annotation.GuideRegistry;
import cn.edu.nju.legal.auth.*;
import cn.edu.nju.legal.common.ApiException;
import cn.edu.nju.legal.common.ApiResponse.Success;
import cn.edu.nju.legal.document.DocumentService.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/{domain:formal|teaching}/{collection:teams|classes}/{org}")
public record DocumentController(AuthService auth,DocumentService documents,GuideRegistry guides) {
    public record Text(String text) {}

    @ModelAttribute("scope")
    public Scope scope(HttpServletRequest request,@PathVariable String domain,@PathVariable String collection,@PathVariable String org) {
        SystemDomain d=SystemDomain.fromPath(domain);
        boolean team=d==SystemDomain.FORMAL;
        if (team!=collection.equals("teams")) throw ApiException.notFound("组织类型不符");
        return new Scope(team?"TEAM":"CLASS",org,auth.authenticate(d,SessionCookies.read(request,d)).id());
    }

    @PostMapping(value="/previews",consumes="application/json")
    public Success<Extraction.Preview> text(@ModelAttribute(value="scope",binding=false) Scope s,@RequestBody Text text) {
        documents.authorize(s,true);
        return Success.of(Extraction.preview(text.text()));
    }
    @PostMapping(value="/previews",consumes="multipart/form-data")
    public Success<Extraction.Preview> file(@ModelAttribute(value="scope",binding=false) Scope s,@RequestPart("file") MultipartFile file) {
        documents.authorize(s,true);
        return Success.of(Extraction.preview(Extraction.read(file)));
    }
    @PostMapping("/documents")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public Success<Detail> create(@ModelAttribute(value="scope",binding=false) Scope s,@RequestBody Input input) {
        return Success.of(documents.save(s,null,input));
    }
    @PutMapping("/documents/{id}")
    public Success<Detail> revise(@ModelAttribute(value="scope",binding=false) Scope s,@PathVariable String id,@RequestBody Input input) {
        return Success.of(documents.save(s,id,input));
    }
    @GetMapping("/documents")
    public Success<List<Summary>> list(@ModelAttribute(value="scope",binding=false) Scope s) { return Success.of(documents.list(s)); }
    @GetMapping("/documents/{id}")
    public Success<Detail> get(@ModelAttribute(value="scope",binding=false) Scope s,@PathVariable String id) {
        return Success.of(documents.detail(s,id));
    }
    @DeleteMapping("/documents/{id}")
    public Success<Map<String,String>> remove(@ModelAttribute(value="scope",binding=false) Scope s,@PathVariable String id) {
        return Success.of(documents.remove(s,id));
    }
    @GetMapping("/guides/{version}")
    public Success<?> guide(@ModelAttribute(value="scope",binding=false) Scope s,@PathVariable String version) {
        return Success.of(guides.read("TEAM".equals(s.type()),s.id(),s.actor(),version));
    }

    @PostMapping("/guides")
    public Success<?> publish(@ModelAttribute(value="scope",binding=false) Scope s,@RequestBody Guide.Definition input) {
        if (!"TEAM".equals(s.type())) throw ApiException.notFound("班级不发布指南");
        return Success.of(guides.publish(s.id(),s.actor(),input));
    }
}
