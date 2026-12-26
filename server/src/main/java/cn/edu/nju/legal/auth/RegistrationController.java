package cn.edu.nju.legal.auth;

import cn.edu.nju.legal.common.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/formal/registrations")
public class RegistrationController {
    private final RegistrationService registrations;

    public RegistrationController(RegistrationService registrations) {
        this.registrations = registrations;
    }

    public record SubmitInput(String name, String email, String unit) {
    }

    @PostMapping
    public ResponseEntity<ApiResponse.Success<RegistrationService.Receipt>> submit(@RequestBody SubmitInput input) {
        RegistrationService.Receipt receipt = registrations.submit(
            input == null ? null : input.name(),
            input == null ? null : input.email(),
            input == null ? null : input.unit());
        return ResponseEntity.status(201).body(ApiResponse.Success.of(receipt));
    }
}
