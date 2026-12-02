package eco.tp1.gateway;

import java.util.Map;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

@Component
@Order(-2)
public class GatewayErrors implements WebExceptionHandler {
    private final ObjectMapper json;

    public GatewayErrors(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
        var response = exchange.getResponse();
        if (response.isCommitted() || !(error instanceof ResponseStatusException ex)) {
            return Mono.error(error);
        }
        var status = ex.getStatusCode();
        String message = status.value() == 503 ? "Service unavailable."
                : ex.getReason() == null ? "Request failed." : ex.getReason();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        var body = json.writeValueAsBytes(Map.of("message", message, "status", status.value()));
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
}
