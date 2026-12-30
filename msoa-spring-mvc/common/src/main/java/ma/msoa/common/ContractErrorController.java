package ma.msoa.common;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ContractErrorController implements ErrorController {
    @RequestMapping("/error")
    public ResponseEntity<Map<String, Object>> error(HttpServletRequest request) {
        Object original = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = original instanceof Integer code ? code : 404;
        HttpStatus reason = HttpStatus.resolve(status);
        String message = reason == null ? "Request failed." : reason.getReasonPhrase();
        return ResponseEntity.status(status).body(Map.of("message", message, "status", status));
    }
}
