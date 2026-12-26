package cn.edu.nju.legal.exchange;

import cn.edu.nju.legal.formal.FormalTaskController;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import static cn.edu.nju.legal.exchange.ExchangeData.*;
import cn.edu.nju.legal.formal.FormalTaskController.Success;

@RestController
@Profile("formal-annotation")
@RequestMapping("/api/formal/teams/{teamId}")
public final class ExchangeController {
    private final ExchangeService service;
    private final FormalTaskController.FormalSessionActor session;

    public ExchangeController(ExchangeService service, FormalTaskController.FormalSessionActor session) {
        this.service=service; this.session=session;
    }
    @PostMapping("/exports")
    public ResponseEntity<Success<ExportView>> create(@PathVariable("teamId") String team,@RequestBody CreateInput input) {
        var result = service.create(team,session.currentActorId(),input);
        return ResponseEntity.status(result.replayed() ? 200 : 201).body(Success.of(result.export()));
    }
    @GetMapping("/exports")
    public Success<ExportPage> list(@PathVariable("teamId") String team,@RequestParam(name="status",required=false) Status status,
                                    @RequestParam(name="page",defaultValue="1") int page,@RequestParam(name="size",defaultValue="50") int size) {
        return Success.of(service.list(team,session.currentActorId(),status,page,size));
    }
    @GetMapping("/exports/{id}/file")
    public ResponseEntity<?> file(@PathVariable("teamId") String team,@PathVariable("id") String id) {
        var result = service.download(team,session.currentActorId(),id);
        if (result.file() == null) return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Success.of(result.export()));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(result.file().name()).build().toString())
                .header("X-Archive-SHA256",result.file().sha256()).body(result.file().bytes());
    }
    @PostMapping("/exports/{id}/cancel")
    public Success<ExportView> cancel(@PathVariable("teamId") String team,@PathVariable("id") String id) {
        return Success.of(service.cancel(team,session.currentActorId(),id));
    }
    @PostMapping(value="/workspaces/annotation/{id}/imports",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Success<ImportResult> importDraft(@PathVariable("teamId") String team,@PathVariable("id") String id,
                                             @RequestParam("expectedRev") long expectedRev,@RequestParam("phaseContext") String phaseContext,
                                             @RequestParam("requestId") String requestId,@RequestPart("file") MultipartFile file) throws IOException {
        return Success.of(service.importDraft(team,session.currentActorId(),id,expectedRev,phaseContext,requestId,file.getBytes()));
    }
}
