package cn.edu.nju.legal.integration;

import cn.edu.nju.legal.common.GlobalExceptionHandler;
import cn.edu.nju.legal.formal.FormalProblem;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class FormalProblemAdvice {
    @ExceptionHandler(FormalProblem.class)
    public ResponseEntity<Map<String, Object>> handle(FormalProblem problem) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (!problem.issues().isEmpty()) details.put("issues", problem.issues());
        if (problem.currentRev() != null) details.put("currentRev", problem.currentRev());
        if (problem.sourceSetRev() != null) details.put("sourceSetRev", problem.sourceSetRev());
        return GlobalExceptionHandler.failure(problem.status(), problem.code(), problem.getMessage(), details);
    }
}
