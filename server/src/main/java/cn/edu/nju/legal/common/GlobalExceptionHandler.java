package cn.edu.nju.legal.common;

import cn.edu.nju.legal.formal.FormalProblem;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(FormalProblem.class)
    public ResponseEntity<Map<String, Object>> formal(FormalProblem e) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (e.currentRev() != null) details.put("currentRev", e.currentRev());
        if (e.sourceSetRev() != null) details.put("sourceSetRev", e.sourceSetRev());
        if (!e.issues().isEmpty()) details.put("issues", e.issues());
        return failure(e.status(), e.code(), e.getMessage(), details);
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApi(ApiException e) {
        return failure(e.getStatus(), e.getCode(), e.getMessage(), e.getExtra());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(NoResourceFoundException e) {
        return failure(404, "NOT_FOUND", "资源不存在", Map.of());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception e) {
        return failure(422, "INVALID_ARGUMENT", "请求参数格式不正确", Map.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception e) {
        log.error("Unhandled exception", e);
        return failure(500, "INTERNAL_ERROR", "服务器内部错误", Map.of());
    }

    public static ResponseEntity<Map<String, Object>> failure(int status, String code, String message,
                                                              Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("code", code);
        body.put("message", message);
        if (extra != null) {
            body.putAll(extra);
        }
        return ResponseEntity.status(status).body(body);
    }
}
