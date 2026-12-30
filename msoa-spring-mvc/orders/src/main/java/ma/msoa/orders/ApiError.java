package ma.msoa.orders;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

final class ApiError extends RuntimeException {
    final int status;
    ApiError(int status, String message) {
        super(message);
        this.status = status;
    }
}

@RestControllerAdvice
class OrderErrors {
    @ExceptionHandler(ApiError.class)
    ResponseEntity<?> business(ApiError error) {
        return response(error.status, error.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<?> validation(MethodArgumentNotValidException error) {
        var fields = error.getBindingResult().getFieldErrors();
        String message = fields.stream().anyMatch(field -> field.getField().startsWith("customer"))
                ? "customer.name, customer.address and customer.city are required."
                : "Invalid order request.";
        return response(400, message);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> malformed() {
        return response(400, "Invalid JSON request.");
    }

    private ResponseEntity<?> response(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message, "status", status));
    }
}
