package cn.edu.nju.legal.common;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
    @GetMapping("/api/health")
    public ApiResponse.Success<Map<String, String>> health() {
        return ApiResponse.Success.of(Map.of("status", "UP"));
    }
}
